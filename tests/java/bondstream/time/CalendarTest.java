package bondstream.time;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class CalendarTest {
    static LocalDate d(String s) { return LocalDate.parse(s); }

    final HolidayCalendar nse = CalendarRegistry.get("IN_NSE");
    final HolidayCalendar weekends = CalendarRegistry.get("WEEKENDS");

    @Test
    void nseHasIndianHolidaysAndWeekends() {
        assertTrue(nse.holidayCount() > 500);
        assertFalse(nse.isBusinessDay(d("2026-01-26")), "Republic Day");
        assertFalse(nse.isBusinessDay(d("2025-08-15")), "Independence Day");
        assertFalse(nse.isBusinessDay(d("2026-12-05")), "Saturday");
        assertTrue(nse.isBusinessDay(d("2026-12-04")));
    }

    @Test
    void businessDayConventions() {
        LocalDate sat = d("2026-01-31"); // Saturday, month end
        assertEquals(d("2026-02-02"), weekends.adjust(sat, BusinessDayConvention.FOLLOWING));
        assertEquals(d("2026-01-30"), weekends.adjust(sat, BusinessDayConvention.MODIFIED_FOLLOWING));
        assertEquals(d("2026-01-30"), weekends.adjust(sat, BusinessDayConvention.PRECEDING));
        assertEquals(sat, weekends.adjust(sat, BusinessDayConvention.UNADJUSTED));
        assertEquals(d("2026-01-30"), CalendarRegistry.get("NULL").adjust(d("2026-01-30"), BusinessDayConvention.FOLLOWING));
    }

    @Test
    void advanceSkipsHolidays() {
        // Fri 2026-01-23 + 1 business day: Mon 26 Jan is Republic Day -> Tue 27
        assertEquals(d("2026-01-27"), nse.advanceBusinessDays(d("2026-01-23"), 1));
        assertEquals(d("2026-12-07"), nse.advanceBusinessDays(d("2026-12-04"), 1));
    }

    @Test
    void endOfMonthHelpers() {
        assertTrue(weekends.isEndOfMonth(d("2024-02-29")));
        assertEquals(d("2024-02-29"), weekends.endOfMonth(d("2024-02-10")));
    }

    @Test
    void unknownCalendarIsRejected() {
        assertFalse(CalendarRegistry.contains("MARS"));
        assertThrows(RuntimeException.class, () -> CalendarRegistry.get("MARS"));
    }

    @Test
    void tenorParsing() {
        assertEquals(6, Tenor.parse("6M").months());
        assertEquals(10.0, Tenor.parse("10Y").years(), 0);
        assertThrows(RuntimeException.class, () -> Tenor.parse("0M"));
        assertThrows(RuntimeException.class, () -> Tenor.parse("abc"));
    }

    @Test
    void modifiedPrecedingStaysInMonth() {
        // Sun 2026-03-01: PRECEDING would go to Fri 27 Feb (other month), so MODIFIED_PRECEDING goes forward to Mon 2 Mar
        assertEquals(d("2026-03-02"), weekends.adjust(d("2026-03-01"), BusinessDayConvention.MODIFIED_PRECEDING));
        // Sat 2026-03-14: stays in month going back
        assertEquals(d("2026-03-13"), weekends.adjust(d("2026-03-14"), BusinessDayConvention.MODIFIED_PRECEDING));
        // business day: every convention leaves it alone
        for (BusinessDayConvention c : BusinessDayConvention.values()) assertEquals(d("2026-03-04"), weekends.adjust(d("2026-03-04"), c));
        // MODIFIED_FOLLOWING inside the month goes forward
        assertEquals(d("2026-03-16"), weekends.adjust(d("2026-03-14"), BusinessDayConvention.MODIFIED_FOLLOWING));
    }

    @Test
    void negativeAndZeroBusinessDayMoves() {
        assertEquals(d("2026-01-23"), nse.advanceBusinessDays(d("2026-01-27"), -1), "back over Republic Day and the weekend");
        assertEquals(d("2026-12-07"), nse.advanceBusinessDays(d("2026-12-05"), 0), "0 rolls a Saturday forward");
        assertEquals(d("2026-12-04"), nse.advanceBusinessDays(d("2026-12-04"), 0));
    }

    @Test
    void calendarFilesParseWeekendsCommentsAndDates() throws Exception {
        HolidayCalendar c = CalendarRegistry.parse("gulf", new java.io.StringReader(
                "# a comment line\nweekend=FRI,SAT\n\n2031-05-04  # trailing comment\n2031-11-10\n"));
        assertEquals("GULF", c.name());
        assertEquals(2, c.holidayCount());
        assertFalse(c.isBusinessDay(d("2031-05-02")), "Friday is weekend");
        assertTrue(c.isBusinessDay(d("2031-05-03")) == false, "Saturday is weekend");
        assertFalse(c.isBusinessDay(d("2031-05-04")), "holiday");
        assertTrue(c.isBusinessDay(d("2031-05-05")));
        assertTrue(c.isHoliday(d("2031-11-10")));
        assertThrows(java.io.IOException.class, () -> CalendarRegistry.parse("x", new java.io.StringReader("2031-02-30\n")));
        assertThrows(IllegalArgumentException.class, () -> CalendarRegistry.parse("x", new java.io.StringReader("weekend=FUNDAY\n")));
        CalendarRegistry.register(c);
        assertTrue(CalendarRegistry.contains("gulf"));
        assertSame(c, CalendarRegistry.get(" Gulf "));
        assertTrue(CalendarRegistry.names().contains("GULF"));
    }

    @Test
    void tenorUnits() {
        assertEquals(14 / 365.0, Tenor.parse("2w").years(), 0);
        assertEquals(30 / 365.0, Tenor.parse("30D").years(), 0);
        assertEquals(1.5, Tenor.parse("18M").years(), 0);
        assertEquals(24, Tenor.parse("2Y").months());
        assertThrows(IllegalStateException.class, () -> Tenor.parse("30D").months());
        assertThrows(IllegalArgumentException.class, () -> Tenor.parse("5Q"));
        assertThrows(IllegalArgumentException.class, () -> Tenor.parse("Y"));
    }
}
