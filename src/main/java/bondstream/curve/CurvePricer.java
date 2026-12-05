package bondstream.curve;

import bondstream.pricing.PreparedBond;
import bondstream.termsheet.InvalidInputException;

/**
 * Prices a bond off a zero curve plus a constant continuously-compounded spread s (Z-spread):
 *
 *   dirty(settle) = sum_i CF_i * DF(t_i) e^{-s t_i}  /  ( DF(t_s) e^{-s t_s} )
 *
 * where t are ACT/365F times from the curve date and t_s is the settlement time
 * (the division forward-values the PV from the curve date to settlement).
 */
public final class CurvePricer {
    private CurvePricer() {}

    public static double dirty(PreparedBond b, ZeroCurve curve, double zSpread) {
        double num = 0;
        for (int i = 0; i < b.size(); i++) {
            double t = b.curveTime(i);
            num += b.amount(i) * curve.df(t) * Math.exp(-zSpread * t);
        }
        double ts = b.settleCurveTime();
        return num / (curve.df(ts) * Math.exp(-zSpread * ts));
    }

    /** d dirty / d s, analytic. */
    static double dDirtyDs(PreparedBond b, ZeroCurve curve, double s) {
        double ts = b.settleCurveTime();
        double norm = curve.df(ts) * Math.exp(-s * ts);
        double d = 0;
        for (int i = 0; i < b.size(); i++) {
            double t = b.curveTime(i);
            d += -(t - ts) * b.amount(i) * curve.df(t) * Math.exp(-s * t);
        }
        return d / norm;
    }

    /** Z-spread (decimal, continuous) that reprices the bond to the given dirty price. */
    public static double zSpread(PreparedBond b, ZeroCurve curve, double targetDirty) throws InvalidInputException {
        if (!Double.isFinite(targetDirty) || targetDirty <= 0) {
            throw new InvalidInputException("E_NO_SPREAD_SOLUTION", "price", "price must be finite and > 0");
        }
        double lo = -0.5, hi = 5.0;
        double flo = dirty(b, curve, lo) - targetDirty, fhi = dirty(b, curve, hi) - targetDirty;
        if (!(flo > 0 && fhi < 0)) {
            throw new InvalidInputException("E_NO_SPREAD_SOLUTION", "price", "no Z-spread in [-5000, 50000] bps reprices " + targetDirty);
        }
        double s = 0;
        for (int i = 0; i < 100; i++) {
            double f = dirty(b, curve, s) - targetDirty;
            if (Math.abs(f) < 1e-12 * targetDirty) return s;
            if (f > 0) lo = s; else hi = s;
            double d = dDirtyDs(b, curve, s);
            double next = d != 0 ? s - f / d : Double.NaN;
            if (!(next > lo && next < hi)) next = 0.5 * (lo + hi);
            if (Math.abs(next - s) < 1e-16) return next;
            s = next;
        }
        return s;
    }

    /**
     * Key-rate durations: -(1/P) dP/dz_k for each curve node, central difference with a 0.1 bp bump.
     * Their sum equals the effective (parallel) duration because a parallel shift of every node
     * shifts log DF(t) by exactly -h*t under log-DF interpolation.
     */
    public static double[] keyRateDurations(PreparedBond b, ZeroCurve curve, double zSpread) {
        double h = 1e-5;
        double p = dirty(b, curve, zSpread);
        double[] krd = new double[curve.size()];
        for (int k = 0; k < curve.size(); k++) {
            double up = dirty(b, curve.bumped(k, h), zSpread);
            double dn = dirty(b, curve.bumped(k, -h), zSpread);
            krd[k] = -(up - dn) / (2 * h * p);
        }
        return krd;
    }

    public static double effectiveDuration(PreparedBond b, ZeroCurve curve, double zSpread) {
        double h = 1e-5;
        double p = dirty(b, curve, zSpread);
        return -(dirty(b, curve.shifted(h), zSpread) - dirty(b, curve.shifted(-h), zSpread)) / (2 * h * p);
    }
}
