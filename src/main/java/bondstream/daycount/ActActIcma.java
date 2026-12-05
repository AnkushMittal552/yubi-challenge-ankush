package bondstream.daycount;

import java.time.LocalDate;

/**
 * ACT/ACT ICMA (ISMA rule 251). The fraction depends on the coupon reference period:
 * yf = (months/12) * days(d1,d2) / days(refStart,refEnd).
 * Long first and long final stubs are split into notional reference periods.
 * Without a reference period, a one-year period starting at d1 is assumed.
 */
public final class ActActIcma implements DayCount {
    @Override public String code() { return "ACT/ACT-ICMA"; }

    @Override public YearFraction fraction(LocalDate d1, LocalDate d2, LocalDate refStart, LocalDate refEnd) {
        if (d1.equals(d2)) return YearFraction.ZERO;
        if (d2.isBefore(d1)) return fraction(d2, d1, refStart, refEnd).negate();

        LocalDate rs = refStart != null ? refStart : d1;
        LocalDate re = refEnd != null ? refEnd : d2;
        if (!re.isAfter(rs) || !re.isAfter(d1)) {
            throw new IllegalArgumentException("ACT/ACT ICMA: invalid reference period " + rs + ".." + re + " for start " + d1);
        }
        long months = Math.round(12.0 * DayCount.days(rs, re) / 365.0);
        if (months == 0) {
            rs = d1;
            re = d1.plusYears(1);
            months = 12;
        }

        if (!d2.isAfter(re)) {
            if (!d1.isBefore(rs)) {
                // regular: period * days / refDays  ==  months*days / (12*refDays)
                return YearFraction.of(months * DayCount.days(d1, d2), 12 * DayCount.days(rs, re));
            }
            // long first coupon: d1 lies before the reference period
            LocalDate previousRef = rs.minusMonths(months);
            if (d2.isAfter(rs)) {
                return fraction(d1, rs, previousRef, rs).plus(fraction(rs, d2, rs, re));
            }
            return fraction(d1, d2, previousRef, rs);
        }

        // long final coupon: d2 lies beyond the reference period end
        if (rs.isAfter(d1)) {
            throw new IllegalArgumentException("ACT/ACT ICMA: invalid reference period " + rs + ".." + re + " for " + d1 + ".." + d2);
        }
        YearFraction sum = fraction(d1, re, rs, re);
        int i = 0;
        LocalDate newRefStart;
        LocalDate newRefEnd;
        while (true) {
            newRefStart = re.plusMonths(months * i);
            newRefEnd = re.plusMonths(months * (i + 1));
            if (d2.isBefore(newRefEnd)) break;
            sum = sum.plus(YearFraction.of(months, 12));
            i++;
        }
        return sum.plus(fraction(newRefStart, d2, newRefStart, newRefEnd));
    }
}
