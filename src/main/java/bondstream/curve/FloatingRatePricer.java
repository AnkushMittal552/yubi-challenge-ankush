package bondstream.curve;

import bondstream.daycount.DayCounts;
import bondstream.pricing.PreparedBond;
import bondstream.pricing.YieldBasis;
import bondstream.schedule.BondSchedule;
import bondstream.schedule.CashFlowLine;
import bondstream.termsheet.FloatingSpec;
import bondstream.termsheet.InvalidInputException;
import bondstream.termsheet.TermSheet;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;

/**
 * Floating-rate notes. The running coupon uses the known fixing; every later coupon uses the
 * simple forward rate implied by the curve over its accrual period, plus the quoted spread.
 * Discounting is on the same curve plus a discount margin (continuous).
 *
 * Invariant (tested): spread 0, margin 0, valued on a reset date with the fixing equal to the
 * curve forward, the note prices at exactly par, because projected coupons telescope:
 * sum N*(DF(s_i)/DF(e_i) - 1)*DF(e_i) + N*DF(e_n) = N*DF(s_0).
 */
public final class FloatingRatePricer {
    private FloatingRatePricer() {}

    public record Result(double dirty, double clean, double accrued, double discountMarginBps,
                         double runningCouponPct, double[] projectedRatesPct, PreparedBond prepared) {}

    public static PreparedBond prepare(BondSchedule s, ZeroCurve curve, LocalDate settle) throws InvalidInputException {
        TermSheet ts = s.termSheet();
        FloatingSpec fs = ts.floating();
        BigDecimal spreadPct = fs.spreadBps().movePointLeft(2);
        BigDecimal running = fs.currentFixingPct().add(spreadPct);
        long[] coupons = new long[s.lines().size()];
        for (CashFlowLine l : s.lines()) {
            BigDecimal ratePct;
            if (!l.accrualStart().isAfter(settle)) {
                ratePct = running;
            } else {
                double ts0 = DayCounts.ACT_365F.yearFraction(curve.referenceDate(), l.accrualStart());
                double ts1 = DayCounts.ACT_365F.yearFraction(curve.referenceDate(), l.accrualEnd());
                double tau = l.accrualFraction().value();
                double fwd = curve.forward(ts0, ts1, tau);
                ratePct = new BigDecimal(fwd * 100, MathContext.DECIMAL64).add(spreadPct);
            }
            coupons[l.index()] = BondSchedule.amountNanos(l.notionalNanos(), ratePct, l.accrualFraction());
        }
        return PreparedBond.prepare(s, settle, YieldBasis.of(ts), curve.referenceDate(), coupons, running);
    }

    public static Result priceFromMargin(BondSchedule s, ZeroCurve curve, LocalDate settle, double marginBps) throws InvalidInputException {
        PreparedBond b = prepare(s, curve, settle);
        double dirty = CurvePricer.dirty(b, curve, marginBps / 1e4);
        return result(s, curve, settle, b, dirty, marginBps);
    }

    public static Result marginFromCleanPrice(BondSchedule s, ZeroCurve curve, LocalDate settle, double clean) throws InvalidInputException {
        PreparedBond b = prepare(s, curve, settle);
        double dirty = clean + b.accrued();
        double dm = CurvePricer.zSpread(b, curve, dirty) * 1e4;
        return result(s, curve, settle, b, dirty, dm);
    }

    private static Result result(BondSchedule s, ZeroCurve curve, LocalDate settle, PreparedBond b, double dirty, double dm) {
        FloatingSpec fs = s.termSheet().floating();
        double[] rates = new double[s.lines().size()];
        for (CashFlowLine l : s.lines()) {
            double tau = l.accrualFraction().value();
            if (!l.accrualStart().isAfter(settle)) {
                rates[l.index()] = fs.currentFixingPct().doubleValue() + fs.spreadBps().doubleValue() / 100;
            } else {
                double t0 = DayCounts.ACT_365F.yearFraction(curve.referenceDate(), l.accrualStart());
                double t1 = DayCounts.ACT_365F.yearFraction(curve.referenceDate(), l.accrualEnd());
                rates[l.index()] = curve.forward(t0, t1, tau) * 100 + fs.spreadBps().doubleValue() / 100;
            }
        }
        double running = fs.currentFixingPct().doubleValue() + fs.spreadBps().doubleValue() / 100;
        return new Result(dirty, dirty - b.accrued(), b.accrued(), dm, running, rates, b);
    }
}
