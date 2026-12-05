package bondstream.curve;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Benchmark (G-Sec) par yields by tenor, linearly interpolated, for G-spreads. */
public final class ParYieldCurve {
    private final double[] tenors;
    private final double[] yields;

    public ParYieldCurve(List<CurveInstrument> instruments) {
        List<CurveInstrument> l = new ArrayList<>(instruments);
        l.sort(Comparator.comparingDouble(CurveInstrument::tenorYears));
        tenors = new double[l.size()];
        yields = new double[l.size()];
        for (int i = 0; i < l.size(); i++) {
            tenors[i] = l.get(i).tenorYears();
            yields[i] = l.get(i).rate();
        }
    }

    public double yieldAt(double tenor) {
        int n = tenors.length;
        if (n == 0) return Double.NaN;
        if (tenor <= tenors[0]) return yields[0];
        if (tenor >= tenors[n - 1]) return yields[n - 1];
        int i = 1;
        while (tenors[i] < tenor) i++;
        double w = (tenor - tenors[i - 1]) / (tenors[i] - tenors[i - 1]);
        return yields[i - 1] + w * (yields[i] - yields[i - 1]);
    }
}
