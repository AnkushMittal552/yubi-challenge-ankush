package bondstream.pricing;

/**
 * Price and its first two yield derivatives in ONE pass over the cash flows.
 * Having P, P' and P'' together lets the solver use Halley's method (cubic convergence)
 * and gives duration and convexity analytically, with no finite-difference noise.
 *
 * All prices are dirty, per 100 outstanding.
 */
public final class YieldMath {
    private YieldMath() {}

    /** Dirty price at yield y. Returns NaN outside the yield domain. */
    public static double price(PreparedBond b, double y) {
        final double[] a = b.amounts();
        final double[] t = b.yieldTimes();
        final int f = b.basis().frequency();
        double p = 0;
        switch (b.basis().compounding()) {
            case COMPOUNDED -> {
                double base = 1 + y / f;
                if (!(base > 0)) return Double.NaN;
                double k = -f * Math.log(base);
                for (int i = 0; i < a.length; i++) p += a[i] * Math.exp(k * t[i]);
            }
            case CONTINUOUS -> {
                for (int i = 0; i < a.length; i++) p += a[i] * Math.exp(-y * t[i]);
            }
            case SIMPLE -> {
                for (int i = 0; i < a.length; i++) {
                    double d = 1 + y * t[i];
                    if (!(d > 0)) return Double.NaN;
                    p += a[i] / d;
                }
            }
            case SIMPLE_THEN_COMPOUNDED -> {
                double base = 1 + y / f;
                if (!(base > 0)) return Double.NaN;
                double k = -f * Math.log(base);
                double oneP = 1.0 / f;
                for (int i = 0; i < a.length; i++) {
                    p += a[i] * (t[i] <= oneP ? 1 / (1 + y * t[i]) : Math.exp(k * t[i]));
                }
            }
        }
        return p;
    }

    /**
     * out[0] = P, out[1] = dP/dy, out[2] = d2P/dy2, out[3] = sum(t * PV) (for Macaulay duration).
     */
    public static void evaluate(PreparedBond b, double y, double[] out) {
        final double[] a = b.amounts();
        final double[] t = b.yieldTimes();
        final int f = b.basis().frequency();
        double p = 0, d1 = 0, d2 = 0, tp = 0;
        switch (b.basis().compounding()) {
            case COMPOUNDED -> {
                double base = 1 + y / f;
                if (!(base > 0)) {
                    nan(out);
                    return;
                }
                double k = -f * Math.log(base);
                double invBase = 1 / base;
                for (int i = 0; i < a.length; i++) {
                    double ti = t[i];
                    double pv = a[i] * Math.exp(k * ti);
                    p += pv;
                    tp += ti * pv;
                    d1 -= ti * pv * invBase;
                    d2 += ti * (f * ti + 1) * pv * invBase * invBase / f;
                }
            }
            case CONTINUOUS -> {
                for (int i = 0; i < a.length; i++) {
                    double ti = t[i];
                    double pv = a[i] * Math.exp(-y * ti);
                    p += pv;
                    tp += ti * pv;
                    d1 -= ti * pv;
                    d2 += ti * ti * pv;
                }
            }
            case SIMPLE -> {
                for (int i = 0; i < a.length; i++) {
                    double ti = t[i];
                    double den = 1 + y * ti;
                    if (!(den > 0)) {
                        nan(out);
                        return;
                    }
                    double df = 1 / den;
                    double pv = a[i] * df;
                    p += pv;
                    tp += ti * pv;
                    d1 -= ti * pv * df;
                    d2 += 2 * ti * ti * pv * df * df;
                }
            }
            case SIMPLE_THEN_COMPOUNDED -> {
                double base = 1 + y / f;
                if (!(base > 0)) {
                    nan(out);
                    return;
                }
                double k = -f * Math.log(base);
                double invBase = 1 / base;
                double oneP = 1.0 / f;
                for (int i = 0; i < a.length; i++) {
                    double ti = t[i];
                    if (ti <= oneP) {
                        double df = 1 / (1 + y * ti);
                        double pv = a[i] * df;
                        p += pv;
                        tp += ti * pv;
                        d1 -= ti * pv * df;
                        d2 += 2 * ti * ti * pv * df * df;
                    } else {
                        double pv = a[i] * Math.exp(k * ti);
                        p += pv;
                        tp += ti * pv;
                        d1 -= ti * pv * invBase;
                        d2 += ti * (f * ti + 1) * pv * invBase * invBase / f;
                    }
                }
            }
        }
        out[0] = p;
        out[1] = d1;
        out[2] = d2;
        out[3] = tp;
    }

    private static void nan(double[] out) {
        out[0] = out[1] = out[2] = out[3] = Double.NaN;
    }
}
