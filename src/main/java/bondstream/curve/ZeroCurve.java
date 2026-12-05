package bondstream.curve;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

/**
 * Immutable, versioned zero curve. Nodes are (time in years ACT/365F, continuously
 * compounded zero rate). Interpolation is linear in log discount factor (piecewise-flat
 * forwards), with flat zero-rate extrapolation on both sides.
 *
 * Locality property used by the streaming engine: DF(t) depends only on the two nodes
 * around t, so moving node k changes prices of bonds with cash flows in (T[k-1], T[k+1]) only.
 * A parallel shift h of every zero rate changes log DF(t) by exactly -h*t everywhere.
 */
public final class ZeroCurve {
    private final LocalDate referenceDate;
    private final String[] labels;
    private final double[] times;
    private final double[] zeros;
    private final double[] logDf;
    private final long version;

    public ZeroCurve(LocalDate referenceDate, List<String> labels, double[] times, double[] zeros, long version) {
        if (times.length == 0 || times.length != zeros.length || labels.size() != times.length) {
            throw new IllegalArgumentException("curve needs matching, non-empty node arrays");
        }
        for (int i = 0; i < times.length; i++) {
            if (!(times[i] > 0) || !Double.isFinite(zeros[i])) throw new IllegalArgumentException("bad curve node " + i);
            if (i > 0 && !(times[i] > times[i - 1])) throw new IllegalArgumentException("curve node times must increase");
        }
        this.referenceDate = referenceDate;
        this.labels = labels.toArray(String[]::new);
        this.times = times.clone();
        this.zeros = zeros.clone();
        this.logDf = new double[times.length];
        for (int i = 0; i < times.length; i++) logDf[i] = -zeros[i] * times[i];
        this.version = version;
    }

    public LocalDate referenceDate() { return referenceDate; }
    public long version() { return version; }
    public int size() { return times.length; }
    public double time(int k) { return times[k]; }
    public double zero(int k) { return zeros[k]; }
    public String label(int k) { return labels[k]; }
    public List<String> labels() { return List.of(labels); }
    public double[] times() { return times.clone(); }
    public double[] zeros() { return zeros.clone(); }

    public int indexOf(String label) {
        for (int i = 0; i < labels.length; i++) if (labels[i].equalsIgnoreCase(label)) return i;
        return -1;
    }

    public double df(double t) {
        if (t <= 0) return t == 0 ? 1.0 : Math.exp(-zeros[0] * t);
        int n = times.length;
        if (t <= times[0]) return Math.exp(-zeros[0] * t);
        if (t >= times[n - 1]) return Math.exp(-zeros[n - 1] * t);
        int k = Arrays.binarySearch(times, t);
        if (k >= 0) return Math.exp(logDf[k]);
        int hi = -k - 1, lo = hi - 1;
        double w = (t - times[lo]) / (times[hi] - times[lo]);
        return Math.exp((1 - w) * logDf[lo] + w * logDf[hi]);
    }

    /** Continuously compounded zero rate at t. */
    public double zeroRate(double t) {
        return t <= 0 ? zeros[0] : -Math.log(df(t)) / t;
    }

    /** Simple forward rate between t1 and t2 over accrual fraction tau. */
    public double forward(double t1, double t2, double tau) {
        return (df(t1) / df(t2) - 1) / tau;
    }

    /** New curve, version+1, with node k replaced. */
    public ZeroCurve withNode(int k, double zero) {
        double[] z = zeros.clone();
        z[k] = zero;
        return new ZeroCurve(referenceDate, List.of(labels), times, z, version + 1);
    }

    public ZeroCurve bumped(int k, double bump) {
        double[] z = zeros.clone();
        z[k] += bump;
        return new ZeroCurve(referenceDate, List.of(labels), times, z, version);
    }

    public ZeroCurve shifted(double bump) {
        double[] z = zeros.clone();
        for (int i = 0; i < z.length; i++) z[i] += bump;
        return new ZeroCurve(referenceDate, List.of(labels), times, z, version);
    }

    /**
     * Nodes whose value DF(t) depends on: {0} below the first node, {n-1} beyond the last,
     * {k} exactly on node k, {k, k+1} strictly between. Writes them to out, returns the count.
     */
    public int nodesFor(double t, int[] out) {
        int n = times.length;
        if (t <= 0) return 0;
        if (t <= times[0]) {
            out[0] = 0;
            return 1;
        }
        if (t >= times[n - 1]) {
            out[0] = n - 1;
            return 1;
        }
        int k = Arrays.binarySearch(times, t);
        if (k >= 0) {
            out[0] = k;
            return 1;
        }
        int hi = -k - 1;
        out[0] = hi - 1;
        out[1] = hi;
        return 2;
    }
}
