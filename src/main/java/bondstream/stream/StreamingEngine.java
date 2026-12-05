package bondstream.stream;

import bondstream.curve.CurvePricer;
import bondstream.curve.ZeroCurve;
import bondstream.marketdata.Tick;
import bondstream.marketdata.TickValidator;
import bondstream.pricing.PreparedBond;
import bondstream.termsheet.InvalidInputException;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

/**
 * Event-driven pricing engine.
 *
 * Design:
 *  - SINGLE WRITER: ticks are applied one at a time under a lock, in arrival order, so the
 *    sequence of published snapshots is a deterministic function of the accepted tick sequence.
 *  - DEPENDENCY INDEX: node k -> bonds with a cash flow in the two grid segments node k feeds.
 *    A curve tick reprices only those bonds, and inside each bond only those two segments
 *    (see {@link StreamBond}). Everything else keeps its value, which is still exactly right
 *    because its inputs did not change.
 *  - PARALLEL FAN-OUT: affected bonds are split into contiguous chunks, one per worker of a fixed
 *    pool (the calling thread runs chunk 0). Each chunk writes only its own slots of fresh copies
 *    of the arrays, so there are no data races. (A ForkJoinPool + parallel stream was used first;
 *    HotSpot C2 on JDK 21.0.x intermittently crashed compiling ForkJoinTask.doExec under it.)
 *  - COPY-ON-WRITE PUBLICATION: the new {@link BookSnapshot} is published with one volatile
 *    write after all workers have joined (join + volatile write = happens-before for readers).
 *  - Every price is a pure function of (bond layout, curve, spread) evaluated in a fixed order:
 *    results are bit-identical for any thread count, and incremental == full reprice bit for bit.
 */
public final class StreamingEngine implements AutoCloseable {
    private static final int PARALLEL_THRESHOLD = 256;

    public record TickResult(boolean accepted, TickValidator.Reason reason, String detail, int repriced, long version, long nanos) {}

    private final List<StreamBond> bonds;
    private final Map<String, Integer> indexById = new HashMap<>();
    private final int[][] nodeToBonds;
    private final ExecutorService pool; // null when single-threaded
    private final int threads;
    private final TickValidator validator;
    private final Object writeLock = new Object();
    private volatile BookSnapshot snapshot;

    private final AtomicLong accepted = new AtomicLong();
    private final AtomicLong repricedTotal = new AtomicLong();
    private final AtomicLong applyNanos = new AtomicLong();
    private final EnumMap<TickValidator.Reason, AtomicLong> rejected = new EnumMap<>(TickValidator.Reason.class);

    public StreamingEngine(ZeroCurve curve, List<PreparedBond> prepared, double[] initialZ, int threads, TickValidator validator) {
        if (prepared.size() != initialZ.length) throw new IllegalArgumentException("one Z-spread per bond");
        this.validator = validator;
        this.threads = Math.max(1, threads);
        this.pool = this.threads == 1 ? null : Executors.newFixedThreadPool(this.threads - 1, r -> {
            Thread t = new Thread(r, "stream-worker");
            t.setDaemon(true);
            return t;
        });
        for (TickValidator.Reason r : TickValidator.Reason.values()) rejected.put(r, new AtomicLong());

        int n = prepared.size();
        List<StreamBond> sbs = new ArrayList<>(n);
        String[] ids = new String[n];
        double[] acc = new double[n];
        for (int i = 0; i < n; i++) {
            PreparedBond b = prepared.get(i);
            sbs.add(new StreamBond(b, curve));
            ids[i] = b.schedule().termSheet().id();
            acc[i] = b.accrued();
            if (indexById.put(ids[i], i) != null) throw new IllegalArgumentException("duplicate bond id " + ids[i]);
        }
        this.bonds = List.copyOf(sbs);
        this.nodeToBonds = new int[curve.size()][];
        for (int k = 0; k < curve.size(); k++) {
            final int node = k;
            nodeToBonds[k] = IntStream.range(0, n).filter(i -> bonds.get(i).dependsOn(node)).toArray();
        }
        double[] L = logDf(curve);
        double[] z = initialZ.clone();
        double[][] seg = new double[n][];
        double[] dirty = new double[n];
        for (int i = 0; i < n; i++) {
            seg[i] = bonds.get(i).allSegments(L, z[i]);
            dirty[i] = bonds.get(i).price(seg[i], L, z[i]);
        }
        this.snapshot = new BookSnapshot(0, curve, L, ids, dirty, acc, z, new long[n], seg);
    }

    static double[] logDf(ZeroCurve c) {
        double[] L = new double[c.size()];
        for (int k = 0; k < L.length; k++) L[k] = -c.zero(k) * c.time(k);
        return L;
    }

    public BookSnapshot snapshot() { return snapshot; }
    public int dependents(int node) { return nodeToBonds[node].length; }
    public int bondCount() { return bonds.size(); }
    public PreparedBond bond(int i) { return bonds.get(i).bond; }
    public Integer indexOf(String id) { return indexById.get(id); }

    public TickResult apply(Tick t) {
        synchronized (writeLock) {
            long t0 = System.nanoTime();
            TickValidator.Verdict v = validator.check(t);
            if (!v.accepted()) {
                rejected.get(v.reason()).incrementAndGet();
                return new TickResult(false, v.reason(), v.detail(), 0, snapshot.version(), System.nanoTime() - t0);
            }
            BookSnapshot cur = snapshot;
            long version = cur.version() + 1;
            BookSnapshot next;
            int repriced;
            if (t.type() == Tick.Type.CURVE) {
                int k = cur.curve().indexOf(t.key());
                ZeroCurve curve = cur.curve().withNode(k, t.value() / 100.0);
                double[] L = cur.logDf().clone();
                L[k] = -curve.zero(k) * curve.time(k);
                int[] affected = nodeToBonds[k];
                double[] dirty = cur.dirtyArray().clone();
                long[] at = cur.computedAtArray().clone();
                double[][] seg = cur.segArray().clone();
                double[] z = cur.zArray();
                double[][] oldSeg = cur.segArray();
                runAll(affected.length, j -> {
                    int i = affected[j];
                    StreamBond b = bonds.get(i);
                    double[] s = oldSeg[i].clone();
                    if (b.hasFlowsIn(k)) s[k] = b.segmentSum(k, L, z[i]);
                    if (k + 1 < b.segments && b.hasFlowsIn(k + 1)) s[k + 1] = b.segmentSum(k + 1, L, z[i]);
                    seg[i] = s;
                    dirty[i] = b.price(s, L, z[i]);
                    at[i] = version;
                });
                next = new BookSnapshot(version, curve, L, cur.idArray(), dirty, cur.accruedArray(), z, at, seg);
                repriced = affected.length;
            } else {
                int i = indexById.get(t.key());
                StreamBond b = bonds.get(i);
                double s;
                try {
                    s = CurvePricer.zSpread(b.bond, cur.curve(), t.mid() + b.bond.accrued());
                } catch (InvalidInputException e) {
                    rejected.get(TickValidator.Reason.NON_POSITIVE_PRICE).incrementAndGet();
                    return new TickResult(false, TickValidator.Reason.NON_POSITIVE_PRICE, e.getMessage(), 0, cur.version(), System.nanoTime() - t0);
                }
                double[] z = cur.zArray().clone();
                z[i] = s;
                double[][] seg = cur.segArray().clone();
                seg[i] = b.allSegments(cur.logDf(), s);
                double[] dirty = cur.dirtyArray().clone();
                dirty[i] = b.price(seg[i], cur.logDf(), s);
                long[] at = cur.computedAtArray().clone();
                at[i] = version;
                next = new BookSnapshot(version, cur.curve(), cur.logDf(), cur.idArray(), dirty, cur.accruedArray(), z, at, seg);
                repriced = 1;
            }
            snapshot = next; // volatile publish
            long dt = System.nanoTime() - t0;
            accepted.incrementAndGet();
            repricedTotal.addAndGet(repriced);
            applyNanos.addAndGet(dt);
            return new TickResult(true, null, null, repriced, version, dt);
        }
    }

    private void runAll(int count, java.util.function.IntConsumer task) {
        if (count < PARALLEL_THRESHOLD || pool == null) {
            for (int j = 0; j < count; j++) task.accept(j);
            return;
        }
        int chunks = Math.min(threads, (count + 63) / 64);
        List<Future<?>> pending = new ArrayList<>(chunks - 1);
        for (int c = 1; c < chunks; c++) {
            int lo = (int) ((long) count * c / chunks), hi = (int) ((long) count * (c + 1) / chunks);
            pending.add(pool.submit(() -> {
                for (int j = lo; j < hi; j++) task.accept(j);
            }));
        }
        int hi0 = (int) ((long) count / chunks);
        for (int j = 0; j < hi0; j++) task.accept(j);
        try {
            for (Future<?> f : pending) f.get(); // completion of every chunk happens-before the publish
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while repricing", e);
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            if (c instanceof RuntimeException re) throw re;
            if (c instanceof Error er) throw er;
            throw new IllegalStateException(c);
        }
    }

    /** Recomputes every bond from scratch under the snapshot's curve and spreads (verification and benchmark). */
    public double[] fullReprice(BookSnapshot s) {
        double[] out = new double[bonds.size()];
        double[] L = logDf(s.curve());
        runAll(out.length, i -> {
            StreamBond b = bonds.get(i);
            out[i] = b.price(b.allSegments(L, s.zSpread(i)), L, s.zSpread(i));
        });
        return out;
    }

    public Map<String, Long> rejectionCounts() {
        Map<String, Long> m = new LinkedHashMap<>();
        rejected.forEach((r, c) -> {
            if (c.get() > 0) m.put(r.name(), c.get());
        });
        return m;
    }

    public long acceptedCount() { return accepted.get(); }
    public long repricedTotal() { return repricedTotal.get(); }
    public long applyNanosTotal() { return applyNanos.get(); }

    @Override public void close() {
        if (pool != null) pool.shutdownNow();
    }
}
