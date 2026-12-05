package bondstream.time;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.BitSet;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable business-day calendar: a weekend definition plus an explicit holiday list.
 * Holidays are stored in a BitSet keyed by epoch-day, so {@link #isBusinessDay} is O(1)
 * with no allocation (this is called millions of times while building schedules).
 */
public final class HolidayCalendar {
    private final String name;
    private final EnumSet<DayOfWeek> weekend;
    private final BitSet holidays = new BitSet();
    private final int holidayCount;

    public HolidayCalendar(String name, Set<DayOfWeek> weekend, Iterable<LocalDate> holidayDates) {
        this.name = Objects.requireNonNull(name);
        this.weekend = weekend.isEmpty() ? EnumSet.noneOf(DayOfWeek.class) : EnumSet.copyOf(weekend);
        int n = 0;
        for (LocalDate d : holidayDates) {
            long e = d.toEpochDay();
            if (e < 0 || e > Integer.MAX_VALUE) throw new IllegalArgumentException("holiday out of range: " + d);
            if (!holidays.get((int) e)) n++;
            holidays.set((int) e);
        }
        this.holidayCount = n;
    }

    public String name() { return name; }
    public int holidayCount() { return holidayCount; }

    public boolean isBusinessDay(LocalDate d) {
        if (weekend.contains(d.getDayOfWeek())) return false;
        long e = d.toEpochDay();
        return e < 0 || e > Integer.MAX_VALUE || !holidays.get((int) e);
    }

    public boolean isHoliday(LocalDate d) { return !isBusinessDay(d); }

    public LocalDate adjust(LocalDate d, BusinessDayConvention c) {
        switch (c) {
            case UNADJUSTED:
                return d;
            case FOLLOWING:
                return following(d);
            case PRECEDING:
                return preceding(d);
            case MODIFIED_FOLLOWING: {
                LocalDate f = following(d);
                return f.getMonthValue() != d.getMonthValue() ? preceding(d) : f;
            }
            case MODIFIED_PRECEDING: {
                LocalDate p = preceding(d);
                return p.getMonthValue() != d.getMonthValue() ? following(d) : p;
            }
            default:
                throw new IllegalStateException(c.name());
        }
    }

    private LocalDate following(LocalDate d) {
        LocalDate x = d;
        while (!isBusinessDay(x)) x = x.plusDays(1);
        return x;
    }

    private LocalDate preceding(LocalDate d) {
        LocalDate x = d;
        while (!isBusinessDay(x)) x = x.minusDays(1);
        return x;
    }

    /** Moves n business days (n may be negative). n = 0 rolls forward to a business day. */
    public LocalDate advanceBusinessDays(LocalDate d, int n) {
        if (n == 0) return following(d);
        LocalDate x = d;
        int step = n > 0 ? 1 : -1;
        int left = Math.abs(n);
        while (left > 0) {
            x = x.plusDays(step);
            if (isBusinessDay(x)) left--;
        }
        return x;
    }

    /** True if d is on or after the last business day of its month. */
    public boolean isEndOfMonth(LocalDate d) {
        return d.getMonthValue() != following(d.plusDays(1)).getMonthValue();
    }

    /** Last business day of d's month. */
    public LocalDate endOfMonth(LocalDate d) {
        return preceding(d.withDayOfMonth(d.lengthOfMonth()));
    }

    @Override public String toString() { return name; }
}
