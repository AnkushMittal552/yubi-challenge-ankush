package bondstream.app;

import bondstream.curve.CurvePricer;
import bondstream.curve.ZeroCurve;
import bondstream.pricing.PreparedBond;
import bondstream.pricing.YieldBasis;
import bondstream.schedule.BondSchedule;
import bondstream.schedule.ScheduleBuilder;
import bondstream.service.MarketContext;
import bondstream.sim.SyntheticData;
import bondstream.termsheet.InvalidInputException;
import bondstream.termsheet.TermSheetFactory;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Builds the set of bonds the streaming engine and benchmarks run on. */
public final class Universe {
    public final List<PreparedBond> bonds = new ArrayList<>();
    public final List<Double> zSpreads = new ArrayList<>();
    public int skipped;

    /** Fixed/step/zero bonds from the input plus {@code synthetic} generated ones, prepared at the curve date. */
    public static Universe build(Collection<BondSchedule> input, Map<String, Double> quotedClean, int synthetic, long seed,
                                 ZeroCurve curve, LocalDate valuationDate, String curveCurrency) {
        Universe u = new Universe();
        List<BondSchedule> all = new ArrayList<>();
        for (BondSchedule s : input) {
            if (!s.termSheet().isFloating() && s.termSheet().currency().equalsIgnoreCase(curveCurrency)) all.add(s);
        }
        for (Map<String, String> f : SyntheticData.termSheets(synthetic, seed, valuationDate)) {
            try {
                BondSchedule s = ScheduleBuilder.build(TermSheetFactory.fromFields(f));
                if (s.termSheet().currency().equalsIgnoreCase(curveCurrency)) all.add(s);
                else u.skipped++;
            } catch (InvalidInputException e) {
                u.skipped++;
            }
        }
        LocalDate settle = curve.referenceDate();
        for (BondSchedule s : all) {
            try {
                PreparedBond b = PreparedBond.prepare(s, settle, YieldBasis.of(s.termSheet()), settle, null, null);
                double z = defaultSpread(s.termSheet().preset());
                Double clean = quotedClean.get(s.termSheet().id());
                if (clean != null) {
                    try {
                        z = CurvePricer.zSpread(b, curve, clean + b.accrued());
                    } catch (InvalidInputException ignored) {
                        // keep the default spread
                    }
                }
                u.bonds.add(b);
                u.zSpreads.add(z);
            } catch (InvalidInputException e) {
                u.skipped++; // matured or not yet issued at the curve date
            }
        }
        return u;
    }

    static double defaultSpread(String preset) {
        return MarketContext.segmentOf(preset).equals("SOVEREIGN") ? 0.0 : 0.015;
    }

    public double[] spreadArray() {
        double[] z = new double[zSpreads.size()];
        for (int i = 0; i < z.length; i++) z[i] = zSpreads.get(i);
        return z;
    }

    public List<String> ids() {
        List<String> l = new ArrayList<>(bonds.size());
        for (PreparedBond b : bonds) l.add(b.schedule().termSheet().id());
        return l;
    }
}
