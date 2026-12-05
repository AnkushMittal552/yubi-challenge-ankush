package bondstream.marketdata;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static bondstream.marketdata.TickValidator.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

class TickValidatorTest {
    TickValidator v;
    final long t0 = 1_765_000_000_000L;

    @BeforeEach
    void setUp() {
        v = new TickValidator(Set.of("1Y", "5Y"), Set.of("B1"), 60_000, 100, Map.of("1Y", 6.0, "5Y", 6.5));
    }

    TickValidator.Reason reason(Tick t) {
        TickValidator.Verdict r = v.check(t);
        return r.accepted() ? null : r.reason();
    }

    @Test
    void acceptsGoodTicks() {
        assertNull(reason(Tick.curve(1, t0, "FEED", "1Y", 6.02)));
        assertNull(reason(Tick.quote(2, t0 + 1, "FEED", "B1", 99.9, 100.1)));
    }

    @Test
    void rejectsEachFailureModeWithItsCode() {
        assertNull(reason(Tick.curve(10, t0, "FEED", "1Y", 6.01)));
        assertEquals(NON_FINITE, reason(Tick.curve(11, t0, "FEED", "1Y", Double.NaN)));
        assertEquals(UNKNOWN_KEY, reason(Tick.curve(12, t0, "FEED", "99Y", 6)));
        assertEquals(UNKNOWN_KEY, reason(Tick.quote(13, t0, "FEED", "NOPE", 99, 100)));
        assertEquals(DUPLICATE, reason(Tick.curve(10, t0, "FEED", "1Y", 6.01)));
        assertEquals(OUT_OF_ORDER, reason(Tick.curve(5, t0, "FEED", "1Y", 6.01)));
        assertEquals(STALE, reason(Tick.curve(20, t0 - 3_600_000, "FEED", "1Y", 6.01)));
        assertEquals(CROSSED, reason(Tick.quote(21, t0, "FEED", "B1", 101, 99)));
        assertEquals(NON_POSITIVE_PRICE, reason(Tick.quote(22, t0, "FEED", "B1", -1, 99)));
        assertEquals(JUMP, reason(Tick.curve(23, t0, "FEED", "1Y", 9.5)));
        assertEquals(RATE_RANGE, reason(Tick.curve(24, t0, "FEED", "5Y", 90)));
    }

    @Test
    void rejectedTicksDoNotAdvanceWatermarks() {
        assertNull(reason(Tick.curve(1, t0, "FEED", "1Y", 6.0)));
        assertEquals(JUMP, reason(Tick.curve(1000, t0 + 10, "FEED", "1Y", 50)));
        // seq 2 is still in order because the rejected seq 1000 did not move the watermark
        assertNull(reason(Tick.curve(2, t0 + 20, "FEED", "1Y", 6.01)));
        // and the jump reference is still the last accepted value
        assertEquals(JUMP, reason(Tick.curve(3, t0 + 30, "FEED", "1Y", 7.2)));
    }
}
