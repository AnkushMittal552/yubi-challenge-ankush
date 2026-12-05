package bondstream.daycount;

import java.time.LocalDate;

/**
 * 30/360 Bond Basis (ISDA 2006 4.16(f)); also used for Indian G-Secs.
 * D1 = 31 -> 30; D2 = 31 -> 30 only if D1 is now 30.
 */
public final class Thirty360Bond implements DayCount {
    @Override public String code() { return "30/360"; }

    @Override public YearFraction fraction(LocalDate d1, LocalDate d2, LocalDate rs, LocalDate re) {
        int dd1 = d1.getDayOfMonth(), dd2 = d2.getDayOfMonth();
        if (dd1 == 31) dd1 = 30;
        if (dd2 == 31 && dd1 >= 30) dd2 = 30;
        long days = 360L * (d2.getYear() - d1.getYear()) + 30L * (d2.getMonthValue() - d1.getMonthValue()) + (dd2 - dd1);
        return YearFraction.of(days, 360);
    }
}
