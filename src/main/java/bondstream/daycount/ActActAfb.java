package bondstream.daycount;

import java.time.LocalDate;
import java.time.Month;
import java.time.Year;

/**
 * ACT/ACT AFB (Euro/French basis). Whole years are counted back from d2; the
 * remaining stub uses 366 if it contains a 29 February, else 365. This is the
 * leap-year treatment SEBI prescribes for Indian corporate debt
 * (interest period containing 29 Feb uses a 366-day year).
 */
public final class ActActAfb implements DayCount {
    @Override public String code() { return "ACT/ACT-AFB"; }

    @Override public YearFraction fraction(LocalDate d1, LocalDate d2, LocalDate rs, LocalDate re) {
        if (d1.equals(d2)) return YearFraction.ZERO;
        if (d2.isBefore(d1)) return fraction(d2, d1, rs, re).negate();
        LocalDate newD2 = d2;
        LocalDate temp = d2;
        long wholeYears = 0;
        while (temp.isAfter(d1)) {
            temp = newD2.minusYears(1);
            if (temp.getDayOfMonth() == 28 && temp.getMonth() == Month.FEBRUARY && Year.isLeap(temp.getYear())) {
                temp = temp.plusDays(1);
            }
            if (!temp.isBefore(d1)) {
                wholeYears++;
                newD2 = temp;
            }
        }
        long den = 365;
        if (Year.isLeap(newD2.getYear())) {
            LocalDate feb29 = LocalDate.of(newD2.getYear(), 2, 29);
            if (newD2.isAfter(feb29) && !d1.isAfter(feb29)) den = 366;
        } else if (Year.isLeap(d1.getYear())) {
            LocalDate feb29 = LocalDate.of(d1.getYear(), 2, 29);
            if (newD2.isAfter(feb29) && !d1.isAfter(feb29)) den = 366;
        }
        return YearFraction.whole(wholeYears).plus(YearFraction.of(DayCount.days(d1, newD2), den));
    }
}
