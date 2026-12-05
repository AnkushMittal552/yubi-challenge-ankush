package bondstream.daycount;

import java.time.LocalDate;

/** Actual days over a fixed denominator: ACT/360, ACT/365F, ACT/364. */
public final class ActualFixed implements DayCount {
    private final long denominator;
    private final String code;

    public ActualFixed(long denominator, String code) {
        this.denominator = denominator;
        this.code = code;
    }

    @Override public String code() { return code; }

    @Override public YearFraction fraction(LocalDate d1, LocalDate d2, LocalDate rs, LocalDate re) {
        return YearFraction.of(DayCount.days(d1, d2), denominator);
    }
}
