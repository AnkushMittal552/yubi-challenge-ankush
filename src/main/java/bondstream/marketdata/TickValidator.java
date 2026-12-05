package bondstream.marketdata;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Quarantine gate in front of the pricing engine. A tick that fails any check never reaches
 * the curve or the book; it is counted under a stable reason code.
 *
 * Not thread-safe by design: it is owned by the engine's single writer thread.
 */
public final class TickValidator {
    public enum Reason {
        NON_FINITE, UNKNOWN_KEY, DUPLICATE, OUT_OF_ORDER, STALE, CROSSED, NON_POSITIVE_PRICE, RATE_RANGE, JUMP, MISSING_FIELD
    }

    public record Verdict(boolean accepted, Reason reason, String detail) {
        static final Verdict OK = new Verdict(true, null, null);

        static Verdict reject(Reason r, String d) { return new Verdict(false, r, d); }
    }

    private final Set<String> curveNodes;
    private final Set<String> bondIds;
    private final long maxLagMillis;
    private final double maxJumpBps;
    private final Map<String, Long> lastSeq = new HashMap<>();
    private final Map<String, Long> lastTs = new HashMap<>();
    private final Map<String, Double> lastCurve = new HashMap<>();

    /**
     * @param maxLagMillis a tick older than (latest seen timestamp of its source - maxLag) is stale
     * @param maxJumpBps   a curve move larger than this vs the last accepted value is rejected as a fat-finger
     */
    public TickValidator(Set<String> curveNodes, Set<String> bondIds, long maxLagMillis, double maxJumpBps,
                         Map<String, Double> initialCurvePct) {
        this.curveNodes = Set.copyOf(curveNodes);
        this.bondIds = Set.copyOf(bondIds);
        this.maxLagMillis = maxLagMillis;
        this.maxJumpBps = maxJumpBps;
        this.lastCurve.putAll(initialCurvePct);
    }

    public Verdict check(Tick t) {
        if (t == null || t.source() == null || t.key() == null || t.type() == null) {
            return Verdict.reject(Reason.MISSING_FIELD, "tick has null fields");
        }
        String src = t.source();
        Long prevSeq = lastSeq.get(src);
        if (prevSeq != null) {
            if (t.seq() == prevSeq) return Verdict.reject(Reason.DUPLICATE, "seq " + t.seq() + " already seen from " + src);
            if (t.seq() < prevSeq) return Verdict.reject(Reason.OUT_OF_ORDER, "seq " + t.seq() + " after " + prevSeq);
        }
        Long prevTs = lastTs.get(src);
        if (prevTs != null && t.tsMillis() < prevTs - maxLagMillis) {
            return Verdict.reject(Reason.STALE, "ts " + t.tsMillis() + " older than " + (prevTs - maxLagMillis));
        }
        Verdict v = t.type() == Tick.Type.CURVE ? checkCurve(t) : checkQuote(t);
        // sequence/timestamp watermarks advance only for accepted ticks, so a burst of junk cannot
        // push the watermark forward and make later good ticks look stale
        if (v.accepted()) {
            lastSeq.put(src, t.seq());
            lastTs.merge(src, t.tsMillis(), Math::max);
            if (t.type() == Tick.Type.CURVE) lastCurve.put(t.key().toUpperCase(), t.value());
        }
        return v;
    }

    private Verdict checkCurve(Tick t) {
        String node = t.key().toUpperCase();
        if (!curveNodes.contains(node)) return Verdict.reject(Reason.UNKNOWN_KEY, "curve node " + t.key());
        if (!Double.isFinite(t.value())) return Verdict.reject(Reason.NON_FINITE, "zero rate " + t.value());
        if (t.value() < -5 || t.value() > 50) return Verdict.reject(Reason.RATE_RANGE, "zero rate " + t.value() + "% outside [-5, 50]");
        Double prev = lastCurve.get(node);
        if (prev != null && Math.abs(t.value() - prev) * 100 > maxJumpBps) {
            return Verdict.reject(Reason.JUMP, String.format("%.1f bps move on %s", Math.abs(t.value() - prev) * 100, node));
        }
        return Verdict.OK;
    }

    private Verdict checkQuote(Tick t) {
        if (!bondIds.contains(t.key())) return Verdict.reject(Reason.UNKNOWN_KEY, "bond " + t.key());
        if (!Double.isFinite(t.bid()) || !Double.isFinite(t.ask())) return Verdict.reject(Reason.NON_FINITE, "bid/ask not finite");
        if (t.bid() <= 0 || t.ask() <= 0) return Verdict.reject(Reason.NON_POSITIVE_PRICE, "bid/ask must be > 0");
        if (t.bid() > t.ask()) return Verdict.reject(Reason.CROSSED, "bid " + t.bid() + " > ask " + t.ask());
        return Verdict.OK;
    }
}
