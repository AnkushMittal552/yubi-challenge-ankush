package bondstream.curve;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.DoubleUnaryOperator;

/**
 * Sequential bootstrap: instruments sorted by tenor, each one solves for exactly one new node
 * so that it reprices exactly (to 1e-14) given the nodes already found. Coupon times of par
 * bonds that fall between the previous node and the new one depend on the unknown node through
 * the log-DF interpolation, so each node is a 1-D root find (Brent-style bisection/secant).
 */
public final class CurveBootstrapper {
    private CurveBootstrapper() {}

    public static ZeroCurve bootstrap(LocalDate refDate, List<CurveInstrument> input) {
        if (input.isEmpty()) throw new IllegalArgumentException("no curve instruments");
        List<CurveInstrument> ins = new ArrayList<>(input);
        ins.sort(Comparator.comparingDouble(CurveInstrument::tenorYears));
        for (int i = 1; i < ins.size(); i++) {
            if (ins.get(i).tenorYears() <= ins.get(i - 1).tenorYears()) {
                throw new IllegalArgumentException("duplicate curve tenor " + ins.get(i).label());
            }
        }
        int n = ins.size();
        double[] times = new double[n];
        double[] zeros = new double[n];
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            CurveInstrument c = ins.get(i);
            times[i] = c.tenorYears();
            labels.add(c.label());
        }
        for (int i = 0; i < n; i++) {
            CurveInstrument c = ins.get(i);
            final int k = i;
            double T = c.tenorYears();
            switch (c.kind()) {
                case ZERO_CONT -> zeros[k] = c.rate();
                case ZERO_SIMPLE -> zeros[k] = Math.log(1 + c.rate() * T) / T;
                case PAR -> {
                    DoubleUnaryOperator err = z -> {
                        zeros[k] = z;
                        ZeroCurve partial = partialCurve(refDate, labels, times, zeros, k);
                        return parBondPv(partial, c) - 1.0;
                    };
                    zeros[k] = solve(err, c.rate());
                }
            }
        }
        ZeroCurve curve = new ZeroCurve(refDate, labels, times, zeros, 1);
        return curve;
    }

    /** PV of a unit-notional par bond (coupon = quoted rate) on the curve. Exactly 1.0 when the curve is right. */
    public static double parBondPv(ZeroCurve curve, CurveInstrument c) {
        if (c.kind() != CurveInstrument.Kind.PAR) {
            double T = c.tenorYears();
            double df = curve.df(T);
            return c.kind() == CurveInstrument.Kind.ZERO_SIMPLE ? df * (1 + c.rate() * T) : df * Math.exp(c.rate() * T);
        }
        double T = c.tenorYears();
        double period = 1.0 / c.frequency();
        double pv = curve.df(T);
        double t = T;
        while (t > 1e-12) {
            double prev = Math.max(0, t - period);
            double accrual = t - prev;
            pv += c.rate() * accrual * curve.df(t);
            t = prev;
        }
        return pv;
    }

    private static ZeroCurve partialCurve(LocalDate ref, List<String> labels, double[] times, double[] zeros, int k) {
        double[] t = new double[k + 1];
        double[] z = new double[k + 1];
        System.arraycopy(times, 0, t, 0, k + 1);
        System.arraycopy(zeros, 0, z, 0, k + 1);
        return new ZeroCurve(ref, labels.subList(0, k + 1), t, z, 0);
    }

    /** Root of a decreasing-in-z error function: secant from the quote, bracketed bisection fallback. */
    private static double solve(DoubleUnaryOperator f, double guess) {
        double lo = -0.2, hi = 1.0;
        double flo = f.applyAsDouble(lo), fhi = f.applyAsDouble(hi);
        if (!(flo > 0 && fhi < 0)) throw new IllegalArgumentException("curve bootstrap: cannot bracket node");
        double x0 = guess, f0 = f.applyAsDouble(x0);
        double x1 = guess + 1e-4, f1 = f.applyAsDouble(x1);
        for (int i = 0; i < 100; i++) {
            if (Math.abs(f1) < 1e-15) return x1;
            if (f1 > 0) lo = x1; else hi = x1;
            double x2 = (f1 != f0) ? x1 - f1 * (x1 - x0) / (f1 - f0) : Double.NaN;
            if (!(x2 > lo && x2 < hi)) x2 = 0.5 * (lo + hi);
            x0 = x1;
            f0 = f1;
            x1 = x2;
            f1 = f.applyAsDouble(x1);
            if (Math.abs(x1 - x0) < 1e-16) return x1;
        }
        return x1;
    }
}
