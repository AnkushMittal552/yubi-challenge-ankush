package bondstream.daycount;

import java.time.LocalDate;

/** 30E/360 (Eurobond basis): any 31st becomes the 30th. */
public final class Thirty360European implements DayCount {
    @Override public String code() { return "30E/360"; }

    @Override public YearFraction fraction(LocalDate d1, LocalDate d2, LocalDate rs, LocalDate re) {
        int dd1 = Math.min(d1.getDayOfMonth(), 30), dd2 = Math.min(d2.getDayOfMonth(), 30);
        long days = 360L * (d2.getYear() - d1.getYear()) + 30L * (d2.getMonthValue() - d1.getMonthValue()) + (dd2 - dd1);
        return YearFraction.of(days, 360);
    }
}
