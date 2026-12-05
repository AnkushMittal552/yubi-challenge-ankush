package bondstream.stream;

import bondstream.app.Universe;
import bondstream.curve.CurvePricer;
import bondstream.curve.ZeroCurve;
import bondstream.marketdata.Tick;
import bondstream.marketdata.TickValidator;
import bondstream.pricing.PreparedBond;
import bondstream.sim.SyntheticData;
import bondstream.support.Fixtures;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class StreamingEngineTest {
    static final ZeroCurve CURVE = Fixtures.curve();
    static final Universe U = Universe.build(List.of(), Map.of(), 2500, 42, CURVE, Fixtures.CURVE_DATE, "INR");
    static final List<Tick> TICKS = SyntheticData.ticks(CURVE, U.ids(), 2500, 7, 0.05, 1_765_000_000_000L);

    static StreamingEngine engine(int threads) {
        Map<String, Double> pct = new LinkedHashMap<>();
        for (int k = 0; k < CURVE.size(); k++) pct.put(CURVE.label(k).toUpperCase(), CURVE.zero(k) * 100);
        TickValidator v = new TickValidator(pct.keySet(), new HashSet<>(U.ids()), 60_000, 100, pct);
        return new StreamingEngine(CURVE, U.bonds, U.spreadArray(), threads, v);
    }

    @Test
    void universeIsLargeEnough() {
        assertTrue(U.bonds.size() > 1000, "bonds " + U.bonds.size());
    }

    @Test
    void incrementalUpdatesEqualFullRepriceBitwise() {
        try (StreamingEngine e = engine(4)) {
            for (Tick t : TICKS) e.apply(t);
            BookSnapshot s = e.snapshot();
            double[] full = e.fullReprice(s);
            for (int i = 0; i < s.size(); i++) {
                assertEquals(Double.doubleToLongBits(full[i]), Double.doubleToLongBits(s.dirty(i)), "bond " + s.id(i));
            }
            assertTrue(e.acceptedCount() > 2000);
            assertTrue(e.rejectionCounts().values().stream().mapToLong(Long::longValue).sum() > 50);
        }
    }

    @Test
    void snapshotMatchesIndependentCurvePricer() {
        try (StreamingEngine e = engine(2)) {
            for (Tick t : TICKS.subList(0, 500)) e.apply(t);
            BookSnapshot s = e.snapshot();
            for (int i = 0; i < s.size(); i += 37) {
                PreparedBond b = e.bond(i);
                assertEquals(CurvePricer.dirty(b, s.curve(), s.zSpread(i)), s.dirty(i), 1e-9 * s.dirty(i));
            }
        }
    }

    @Test
    void resultsAreIdenticalAcrossThreadCounts() {
        double[] one, many;
        try (StreamingEngine e = engine(1)) {
            for (Tick t : TICKS) e.apply(t);
            one = dirty(e.snapshot());
        }
        try (StreamingEngine e = engine(Math.max(4, Runtime.getRuntime().availableProcessors()))) {
            for (Tick t : TICKS) e.apply(t);
            many = dirty(e.snapshot());
        }
        assertArrayEquals(one, many, 0.0);
    }

    @Test
    void concurrentReadersNeverSeeATornSnapshot() throws Exception {
        try (StreamingEngine e = engine(4)) {
            AtomicBoolean done = new AtomicBoolean();
            AtomicReference<Throwable> failure = new AtomicReference<>();
            AtomicInteger checks = new AtomicInteger();
            List<Thread> readers = new ArrayList<>();
            for (int r = 0; r < 3; r++) {
                Thread th = new Thread(() -> {
                    try {
                        long lastVersion = -1;
                        while (!done.get() || checks.get() < 5) {
                            BookSnapshot s = e.snapshot();
                            if (s.version() < lastVersion) throw new AssertionError("version went backwards");
                            lastVersion = s.version();
                            double[] full = e.fullReprice(s);
                            for (int i = 0; i < s.size(); i++) {
                                if (Double.doubleToLongBits(full[i]) != Double.doubleToLongBits(s.dirty(i))) {
                                    throw new AssertionError("torn snapshot v" + s.version() + " bond " + i);
                                }
                            }
                            checks.incrementAndGet();
                        }
                    } catch (Throwable t) {
                        failure.compareAndSet(null, t);
                    }
                });
                th.start();
                readers.add(th);
            }
            for (Tick t : TICKS) e.apply(t);
            done.set(true);
            for (Thread th : readers) th.join(60_000);
            if (failure.get() != null) throw new AssertionError(failure.get());
            assertTrue(checks.get() >= 5);
        }
    }

    @Test
    void rejectedTickChangesNothing() {
        try (StreamingEngine e = engine(1)) {
            BookSnapshot before = e.snapshot();
            StreamingEngine.TickResult r = e.apply(Tick.curve(1, 1_765_000_000_000L, "FEED", CURVE.label(2), Double.NaN));
            assertFalse(r.accepted());
            assertSame(before, e.snapshot());
        }
    }

    @Test
    void curveTickOnlyRepricesDependentBonds() {
        try (StreamingEngine e = engine(1)) {
            int k = CURVE.size() - 1;
            StreamingEngine.TickResult r = e.apply(Tick.curve(1, 1_765_000_000_000L, "FEED", CURVE.label(k), CURVE.zero(k) * 100 + 0.01));
            assertTrue(r.accepted());
            assertEquals(e.dependents(k), r.repriced());
            assertTrue(r.repriced() < e.bondCount());
        }
    }

    static double[] dirty(BookSnapshot s) {
        double[] d = new double[s.size()];
        for (int i = 0; i < d.length; i++) d[i] = s.dirty(i);
        return d;
    }
}
