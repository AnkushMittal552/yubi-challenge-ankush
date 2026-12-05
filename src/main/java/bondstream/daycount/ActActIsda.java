package bondstream.daycount;

import java.time.LocalDate;
import java.time.Year;

/** ACT/ACT ISDA: days in each calendar year divided by that year's length (365 or 366). */
public final class ActActIsda implements DayCount {
    @Override public String code() { return "ACT/ACT-ISDA"; }

    @Override public YearFraction fraction(LocalDate d1, LocalDate d2, LocalDate rs, LocalDate re) {
        if (d1.equals(d2)) return YearFraction.ZERO;
        if (d2.isBefore(d1)) return fraction(d2, d1, rs, re).negate();
        int y1 = d1.getYear(), y2 = d2.getYear();
        long dib1 = Year.isLeap(y1) ? 366 : 365;
        long dib2 = Year.isLeap(y2) ? 366 : 365;
        YearFraction sum = YearFraction.whole(y2 - y1 - 1);
        sum = sum.plus(YearFraction.of(DayCount.days(d1, LocalDate.of(y1 + 1, 1, 1)), dib1));
        sum = sum.plus(YearFraction.of(DayCount.days(LocalDate.of(y2, 1, 1), d2), dib2));
        return sum;
    }
}
