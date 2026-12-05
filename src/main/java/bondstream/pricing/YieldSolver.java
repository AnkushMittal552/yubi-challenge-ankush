package bondstream.pricing;

import bondstream.termsheet.InvalidInputException;

/**
 * Price -> yield. Dirty price is strictly decreasing in yield when all cash flows are
 * positive, so the root is unique when it exists.
 *
 * Strategy:
 *  1. Halley's method from a closed-form initial guess (uses P, P', P'' from one pass;
 *     typically 2-4 iterations to machine precision).
 *  2. Every evaluation tightens a sign bracket [lo, hi].
 *  3. If a Halley step is non-finite or leaves the bracket, switch to Brent's method on the
 *     bracket, which is guaranteed to converge.
 *  4. Prices above the price at the domain's lower bound, or below the price at a 1,000,000%
 *     yield, have no solution and are rejected with E_NO_YIELD_SOLUTION.
 */
public final class YieldSolver {
    public static final double PRICE_TOL = 1e-12;
    public static final double YIELD_TOL = 1e-15;
    private static final int MAX_HALLEY = 50;
    private static final int MAX_BRENT = 300;

    private YieldSolver() {}

    public record Result(double yield, int iterations, boolean usedBrent) {}

    public static Result solve(PreparedBond b, double targetDirty) throws InvalidInputException {
        if (!Double.isFinite(targetDirty) || targetDirty <= 0) {
            throw new InvalidInputException("E_NO_YIELD_SOLUTION", "price", "dirty price must be finite and > 0, got " + targetDirty);
        }
        double total = b.undiscountedTotal();
        if (!(total > 0)) {
            throw new InvalidInputException("E_NO_YIELD_SOLUTION", "price", "no remaining positive cash flows");
        }
        double[] e = new double[4];
        double lo = b.basis().lowerBound(b.maxYieldTime());
        double hi = 1e4;
        double flo = Double.NaN, fhi = Double.NaN; // f = P - target; f(lo) > 0, f(hi) < 0

        double y = initialGuess(b, targetDirty);
        if (!(y > lo && y < hi)) y = 0.05;
        int it = 0;
        for (; it < MAX_HALLEY; it++) {
            YieldMath.evaluate(b, y, e);
            double f = e[0] - targetDirty;
            if (!Double.isFinite(f)) break;
            if (Math.abs(f) <= PRICE_TOL * Math.max(1.0, targetDirty)) return new Result(y, it + 1, false);
            if (f > 0) {
                lo = y;
                flo = f;
            } else {
                hi = y;
                fhi = f;
            }
            double p1 = e[1], p2 = e[2];
            double den = 2 * p1 * p1 - f * p2;
            double step = den != 0 ? -2 * f * p1 / den : (p1 != 0 ? -f / p1 : Double.NaN);
            double next = y + step;
            if (!Double.isFinite(next) || next <= lo || next >= hi) break;
            if (Math.abs(step) <= YIELD_TOL * (1 + Math.abs(y))) {
                return new Result(next, it + 1, false);
            }
            y = next;
        }
        return brent(b, targetDirty, lo, flo, hi, fhi, it);
    }

    /** Current yield + pull-to-par approximation: (C + (R - P)/T) / ((R + P)/2), per year. */
    static double initialGuess(PreparedBond b, double dirty) {
        double T = b.maxYieldTime();
        if (!(T > 0)) return 0.05;
        int n = b.size();
        double redemption = b.amount(n - 1);
        double coupons = b.undiscountedTotal() - redemption;
        double g = (coupons / T + (redemption - dirty) / T) / ((redemption + dirty) / 2);
        return Double.isFinite(g) ? Math.max(-0.5, Math.min(g, 5.0)) : 0.05;
    }

    /** Brent on a sign bracket; package-private so the fallback can be tested directly. */
    static Result brent(PreparedBond b, double target, double lo, double flo, double hi, double fhi, int itSoFar)
            throws InvalidInputException {
        if (Double.isNaN(flo)) {
            flo = YieldMath.price(b, lo) - target;
            if (!(flo > 0)) {
                throw new InvalidInputException("E_NO_YIELD_SOLUTION", "price",
                        "price " + target + " is above the maximum attainable price for this yield convention");
            }
        }
        if (Double.isNaN(fhi)) {
            fhi = YieldMath.price(b, hi) - target;
            if (!(fhi < 0)) {
                throw new InvalidInputException("E_NO_YIELD_SOLUTION", "price",
                        "price " + target + " implies a yield above " + hi * 100 + "%");
            }
        }
        double a = lo, fa = flo, c = hi, fc = fhi;
        double bb = c, fb = fc;
        double d = bb - a, ee = d;
        for (int i = 0; i < MAX_BRENT; i++) {
            if ((fb > 0 && fc > 0) || (fb < 0 && fc < 0)) {
                c = a;
                fc = fa;
                d = bb - a;
                ee = d;
            }
            if (Math.abs(fc) < Math.abs(fb)) {
                a = bb;
                bb = c;
                c = a;
                fa = fb;
                fb = fc;
                fc = fa;
            }
            double tol1 = 2 * Math.ulp(bb) + 0.5 * YIELD_TOL;
            double xm = 0.5 * (c - bb);
            if (Math.abs(xm) <= tol1 || fb == 0 || Math.abs(fb) <= PRICE_TOL * Math.max(1.0, target)) {
                return new Result(bb, itSoFar + i + 1, true);
            }
            if (Math.abs(ee) >= tol1 && Math.abs(fa) > Math.abs(fb)) {
                double s = fb / fa, p, q;
                if (a == c) {
                    p = 2 * xm * s;
                    q = 1 - s;
                } else {
                    double qq = fa / fc, r = fb / fc;
                    p = s * (2 * xm * qq * (qq - r) - (bb - a) * (r - 1));
                    q = (qq - 1) * (r - 1) * (s - 1);
                }
                if (p > 0) q = -q;
                p = Math.abs(p);
                if (2 * p < Math.min(3 * xm * q - Math.abs(tol1 * q), Math.abs(ee * q))) {
                    ee = d;
                    d = p / q;
                } else {
                    d = xm;
                    ee = d;
                }
            } else {
                d = xm;
                ee = d;
            }
            a = bb;
            fa = fb;
            bb += Math.abs(d) > tol1 ? d : Math.copySign(tol1, xm);
            fb = YieldMath.price(b, bb) - target;
            if (Double.isNaN(fb)) fb = Double.MAX_VALUE; // left of the domain: price is "infinite"
        }
        throw new InvalidInputException("E_NO_YIELD_SOLUTION", "price", "solver did not converge");
    }
}
