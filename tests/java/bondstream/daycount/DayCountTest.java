package bondstream.daycount;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class DayCountTest {
    static LocalDate d(String s) { return LocalDate.parse(s); }

    @Test
    void thirty360BondBasisHandlesMonthEnds() {
        // 30/360 US bond basis: D1=31 -> 30; D2=31 -> 30 only if D1 >= 30
        assertEquals(0.5, DayCounts.THIRTY_360.fraction(d("2024-01-31"), d("2024-07-31")).value(), 0);
        assertEquals(29.0 / 360, DayCounts.THIRTY_360.fraction(d("2024-02-01"), d("2024-03-01")).value() - 1.0 / 360, 1e-15);
    }

    @Test
    void thirtyEuropeanCapsBothEnds() {
        // D2 = 31 -> 30; Feb 29 is not moved by 30E/360: (8-2)*30 + (30-29) = 181 days
        assertEquals(181.0 / 360, DayCounts.THIRTY_E_360.fraction(d("2024-02-29"), d("2024-08-31")).value(), 1e-15);
        assertEquals(0.5, DayCounts.THIRTY_E_360.fraction(d("2024-01-31"), d("2024-07-31")).value(), 0);
    }

    @Test
    void actualFixedCountsCalendarDays() {
        assertEquals(366.0 / 365, DayCounts.ACT_365F.fraction(d("2024-01-01"), d("2025-01-01")).value(), 0);
        assertEquals(366.0 / 360, DayCounts.ACT_360.fraction(d("2024-01-01"), d("2025-01-01")).value(), 0);
        assertEquals(1.0, DayCounts.ACT_364.fraction(d("2024-01-01"), d("2024-12-30")).value(), 0);
    }

    @Test
    void noLeapSkipsTwentyNinthFebruary() {
        assertEquals(1.0, DayCounts.NL_365.fraction(d("2024-01-01"), d("2025-01-01")).value(), 0);
    }

    @Test
    void isdaSplitsAcrossLeapAndNonLeapYears() {
        double expected = 1.0 / 366 + 1.0 / 365; // 2024-12-31 -> 2025-01-02
        assertEquals(expected, DayCounts.ACT_ACT_ISDA.fraction(d("2024-12-31"), d("2025-01-02")).value(), 1e-16);
    }

    @Test
    void icmaRegularPeriodIsExactlyOneOverFrequency() {
        YearFraction yf = DayCounts.ACT_ACT_ICMA.fraction(d("2024-01-15"), d("2024-07-15"), d("2024-01-15"), d("2024-07-15"));
        assertEquals(0.5, yf.value(), 0);
    }

    @Test
    void afbUsesThreeSixtySixWhenPeriodContainsLeapDay() {
        assertEquals(1.0, DayCounts.ACT_ACT_AFB.fraction(d("2024-01-01"), d("2025-01-01")).value(), 1e-15);
        assertEquals(60.0 / 366, DayCounts.ACT_ACT_AFB.fraction(d("2024-01-01"), d("2024-03-01")).value(), 1e-16);
    }

    @Test
    void reversedDatesGiveNegativeFraction() {
        for (String c : DayCounts.codes()) {
            DayCount dc = DayCounts.of(c);
            if (c.equals("ACT/ACT-ICMA")) continue; // needs a reference period
            assertEquals(-dc.fraction(d("2024-01-10"), d("2025-03-20")).value(),
                    dc.fraction(d("2025-03-20"), d("2024-01-10")).value(), 1e-15, c);
        }
    }

    @Test
    void aliasesResolveAndUnknownIsRejected() {
        assertTrue(DayCounts.isKnown("act/365f"));
        assertTrue(DayCounts.isKnown("30/360"));
        assertFalse(DayCounts.isKnown("ACT/999"));
        assertThrows(IllegalArgumentException.class, () -> DayCounts.of("ACT/999"));
    }

    @Test
    void yearFractionIsExactRational() {
        YearFraction a = DayCounts.ACT_360.fraction(d("2024-01-01"), d("2024-01-04"));
        assertEquals(3.0 / 360, a.value(), 0);
    }
}
