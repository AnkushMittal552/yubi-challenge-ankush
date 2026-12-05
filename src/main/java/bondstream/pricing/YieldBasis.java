package bondstream.pricing;

import bondstream.daycount.DayCount;
import bondstream.termsheet.Compounding;
import bondstream.termsheet.TermSheet;

/** How a yield is quoted: compounding rule, compounding frequency and the day count that measures time. */
public record YieldBasis(Compounding compounding, int frequency, DayCount dayCount) {
    public static YieldBasis of(TermSheet ts) {
        return new YieldBasis(ts.yieldCompounding(), ts.yieldFrequency(), ts.yieldDayCount());
    }

    /** Lowest yield for which every discount factor is still defined and positive. */
    double lowerBound(double maxTime) {
        return switch (compounding) {
            case COMPOUNDED, SIMPLE_THEN_COMPOUNDED -> -frequency * (1 - 1e-10);
            case SIMPLE -> maxTime > 0 ? -(1 - 1e-10) / maxTime : -0.99;
            case CONTINUOUS -> -5.0;
        };
    }
}
