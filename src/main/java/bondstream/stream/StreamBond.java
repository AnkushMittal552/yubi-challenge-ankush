package bondstream.stream;

import bondstream.curve.ZeroCurve;
import bondstream.pricing.PreparedBond;

/**
 * A bond laid out against the curve's fixed node grid, so a curve tick costs one exp() per
 * affected cash flow and no searching.
 *
 * Node times never change, only node rates do. So for every cash flow we precompute once which
 * nodes it interpolates between and the weights:
 *     log DF(t) = alpha * L[lo] + beta * L[hi],   L[k] = -z[k] * T[k]
 * (interior: alpha = 1-w, beta = w; before the first / after the last node: alpha = t/T, beta = 0).
 *
 * Cash flows are grouped into SEGMENTS of the node grid: seg 0 = (0, T0], seg i = (T[i-1], T[i]],
 * seg n = (T[n-1], inf). Node k only feeds segments k and k+1, so a tick on node k recomputes
 * just those two partial sums. The price is then the sum of the segment sums in fixed order;
 * a full reprice uses the same code path, which is why incremental == full holds bit for bit.
 */
final class StreamBond {
    final PreparedBond bond;
    final int segments;            // n + 1
    final int[] segStart;          // flows of segment s are [segStart[s], segStart[s+1])
    final double[] amount;
    final double[] time;
    final int[] lo;
    final int[] hi;
    final double[] alpha;
    final double[] beta;
    // settlement normalisation point (t_s = 0 when settlement is the curve date)
    final double ts;
    final int tsLo, tsHi;
    final double tsAlpha, tsBeta;

    StreamBond(PreparedBond b, ZeroCurve curve) {
        this.bond = b;
        int n = curve.size();
        this.segments = n + 1;
        int m = b.size();
        amount = new double[m];
        time = new double[m];
        lo = new int[m];
        hi = new int[m];
        alpha = new double[m];
        beta = new double[m];
        int[] seg = new int[m];
        double[] T = curve.times();
        for (int i = 0; i < m; i++) {
            double t = b.curveTime(i);
            amount[i] = b.amount(i);
            time[i] = t;
            seg[i] = segmentOf(T, t);
            weights(T, t, i);
        }
        segStart = new int[segments + 1];
        for (int i = 0; i < m; i++) segStart[seg[i] + 1]++;
        for (int s = 0; s < segments; s++) segStart[s + 1] += segStart[s];
        for (int i = 1; i < m; i++) {
            if (seg[i] < seg[i - 1]) throw new IllegalStateException("cash-flow times must be non-decreasing");
        }
        ts = b.settleCurveTime();
        double[] tmp = new double[2];
        int[] idx = new int[2];
        weightsAt(T, ts, idx, tmp);
        tsLo = idx[0];
        tsHi = idx[1];
        tsAlpha = tmp[0];
        tsBeta = tmp[1];
    }

    private void weights(double[] T, double t, int i) {
        int[] idx = new int[2];
        double[] w = new double[2];
        weightsAt(T, t, idx, w);
        lo[i] = idx[0];
        hi[i] = idx[1];
        alpha[i] = w[0];
        beta[i] = w[1];
    }

    static void weightsAt(double[] T, double t, int[] idx, double[] w) {
        int n = T.length;
        if (t <= T[0]) {
            idx[0] = idx[1] = 0;
            w[0] = t / T[0];
            w[1] = 0;
        } else if (t > T[n - 1]) {
            idx[0] = idx[1] = n - 1;
            w[0] = t / T[n - 1];
            w[1] = 0;
        } else {
            int k = 1;
            while (T[k] < t) k++;
            double x = (t - T[k - 1]) / (T[k] - T[k - 1]);
            idx[0] = k - 1;
            idx[1] = k;
            w[0] = 1 - x;
            w[1] = x;
        }
    }

    static int segmentOf(double[] T, double t) {
        int n = T.length;
        if (t <= T[0]) return 0;
        if (t > T[n - 1]) return n;
        int k = 1;
        while (T[k] < t) k++;
        return k;
    }

    boolean hasFlowsIn(int s) { return segStart[s + 1] > segStart[s]; }

    /** Present value (at the curve date) of the flows in segment s. */
    double segmentSum(int s, double[] L, double z) {
        double sum = 0;
        for (int i = segStart[s], e = segStart[s + 1]; i < e; i++) {
            sum += amount[i] * Math.exp(alpha[i] * L[lo[i]] + beta[i] * L[hi[i]] - z * time[i]);
        }
        return sum;
    }

    /** Dirty price at settlement from segment sums (fixed summation order). */
    double price(double[] segSums, double[] L, double z) {
        double pv = 0;
        for (double s : segSums) pv += s;
        if (ts == 0) return pv;
        return pv / Math.exp(tsAlpha * L[tsLo] + tsBeta * L[tsHi] - z * ts);
    }

    double[] allSegments(double[] L, double z) {
        double[] out = new double[segments];
        for (int s = 0; s < segments; s++) out[s] = hasFlowsIn(s) ? segmentSum(s, L, z) : 0.0;
        return out;
    }

    /** Does a change of node k affect this bond? */
    boolean dependsOn(int k) {
        if ((hasFlowsIn(k) || hasFlowsIn(k + 1))) return true;
        return ts != 0 && (tsLo == k || tsHi == k);
    }
}
