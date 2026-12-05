package bondstream.daycount;

import java.time.LocalDate;

/**
 * A day-count convention. Implementations must be stateless and thread-safe.
 * refStart/refEnd are the coupon reference period (only ACT/ACT ICMA uses them).
 *
 * Adding a convention = one class implementing this interface + one line in {@link DayCounts}.
 */
public interface DayCount {

    /** Canonical code, e.g. "ACT/365F". */
    String code();

    /** Exact year fraction between d1 and d2 (negative if d2 is before d1). */
    YearFraction fraction(LocalDate d1, LocalDate d2, LocalDate refStart, LocalDate refEnd);

    default YearFraction fraction(LocalDate d1, LocalDate d2) {
        return fraction(d1, d2, null, null);
    }

    default double yearFraction(LocalDate d1, LocalDate d2, LocalDate refStart, LocalDate refEnd) {
        return fraction(d1, d2, refStart, refEnd).value();
    }

    default double yearFraction(LocalDate d1, LocalDate d2) {
        return fraction(d1, d2, null, null).value();
    }

    static long days(LocalDate a, LocalDate b) {
        return b.toEpochDay() - a.toEpochDay();
    }
}
