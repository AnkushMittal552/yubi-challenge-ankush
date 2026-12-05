package bondstream.daycount;

import java.time.LocalDate;
import java.time.Month;

/** NL/365: actual days, ignoring every 29 February, over 365. */
public final class NoLeap365 implements DayCount {
    @Override public String code() { return "NL/365"; }

    @Override public YearFraction fraction(LocalDate d1, LocalDate d2, LocalDate rs, LocalDate re) {
        if (d2.isBefore(d1)) return fraction(d2, d1, rs, re).negate();
        return YearFraction.of(DayCount.days(d1, d2) - leapDaysIn(d1, d2), 365);
    }

    /** Number of 29 Februaries in the half-open interval (d1, d2]. */
    static long leapDaysIn(LocalDate d1, LocalDate d2) {
        long n = 0;
        for (int y = d1.getYear(); y <= d2.getYear(); y++) {
            if (!java.time.Year.isLeap(y)) continue;
            LocalDate f = LocalDate.of(y, Month.FEBRUARY, 29);
            if (f.isAfter(d1) && !f.isAfter(d2)) n++;
        }
        return n;
    }
}
