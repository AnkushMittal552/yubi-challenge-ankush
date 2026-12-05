package bondstream.pricing;

import bondstream.termsheet.DatedValue;
import bondstream.termsheet.InvalidInputException;
import bondstream.termsheet.TermSheet;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Yield-to-call / yield-to-put / yield-to-worst for bonds with embedded options,
 * using the market's deterministic "exercise scenario" convention: each exercise date is
 * treated as an alternative redemption, the bond is solved to each, and the worst
 * outcome for the holder is reported.
 */
public final class OptionAnalytics {
    private OptionAnalytics() {}

    public enum Kind { MATURITY, CALL, PUT }

    public record Scenario(Kind kind, LocalDate date, double exercisePrice, double yield, double dirtyPrice) {}

    public record Result(double ytm, double yieldToWorst, Scenario worst, List<Scenario> scenarios, double priceToWorst) {}

    /** Scenarios from a dirty price: solves a yield for each exercise date. */
    public static Result fromDirtyPrice(PreparedBond b, double dirty) throws InvalidInputException {
        TermSheet ts = b.schedule().termSheet();
        List<Scenario> out = new ArrayList<>();
        double ytm = YieldSolver.solve(b, dirty).yield();
        Scenario mat = new Scenario(Kind.MATURITY, ts.maturityDate(), ts.redemptionPct().doubleValue(), ytm, dirty);
        out.add(mat);
        Scenario worst = mat;
        for (DatedValue c : ts.calls()) {
            if (!c.date().isAfter(b.settlement())) continue;
            PreparedBond t = b.truncatedAt(c.date(), c.value().doubleValue());
            double y = YieldSolver.solve(t, dirty).yield();
            Scenario s = new Scenario(Kind.CALL, c.date(), c.value().doubleValue(), y, dirty);
            out.add(s);
            if (y < worst.yield()) worst = s;
        }
        for (DatedValue p : ts.puts()) {
            if (!p.date().isAfter(b.settlement())) continue;
            PreparedBond t = b.truncatedAt(p.date(), p.value().doubleValue());
            double y = YieldSolver.solve(t, dirty).yield();
            out.add(new Scenario(Kind.PUT, p.date(), p.value().doubleValue(), y, dirty));
        }
        return new Result(ytm, worst.yield(), worst, out, Double.NaN);
    }

    /** Scenarios from a yield: price-to-worst is the lowest price across maturity and call dates. */
    public static Result fromYield(PreparedBond b, double yield) {
        TermSheet ts = b.schedule().termSheet();
        List<Scenario> out = new ArrayList<>();
        double p = YieldMath.price(b, yield);
        Scenario worst = new Scenario(Kind.MATURITY, ts.maturityDate(), ts.redemptionPct().doubleValue(), yield, p);
        out.add(worst);
        for (DatedValue c : ts.calls()) {
            if (!c.date().isAfter(b.settlement())) continue;
            double pc = YieldMath.price(b.truncatedAt(c.date(), c.value().doubleValue()), yield);
            Scenario s = new Scenario(Kind.CALL, c.date(), c.value().doubleValue(), yield, pc);
            out.add(s);
            if (pc < worst.dirtyPrice()) worst = s;
        }
        for (DatedValue pt : ts.puts()) {
            if (!pt.date().isAfter(b.settlement())) continue;
            double pp = YieldMath.price(b.truncatedAt(pt.date(), pt.value().doubleValue()), yield);
            out.add(new Scenario(Kind.PUT, pt.date(), pt.value().doubleValue(), yield, pp));
        }
        return new Result(yield, yield, worst, out, worst.dirtyPrice());
    }
}
