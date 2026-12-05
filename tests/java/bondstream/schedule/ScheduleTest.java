package bondstream.schedule;

import bondstream.pricing.PreparedBond;
import bondstream.support.Bonds;
import bondstream.termsheet.InvalidInputException;
import bondstream.termsheet.TermSheetFactory;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ScheduleTest {
    static LocalDate d(String s) { return LocalDate.parse(s); }

    @Test
    void regularSemiAnnualHasTwentyCouponsAndFullRedemption() {
        BondSchedule s = Bonds.schedule(Bonds.custom());
        List<CashFlowLine> l = s.lines();
        assertEquals(20, l.size());
        assertEquals(3_500_000_000L, l.get(0).couponNanos(), "7% / 2 per 100 = 3.5");
        long principal = l.stream().mapToLong(CashFlowLine::principalNanos).sum();
        assertEquals(CashFlowLine.HUNDRED_NANOS, principal);
        assertTrue(l.stream().allMatch(CashFlowLine::regular));
    }

    @Test
    void longFirstStubUsesNotionalReferencePeriods() {
        BondSchedule s = Bonds.schedule(Bonds.with("issue_date=2024-01-15", "first_coupon_date=2024-10-15",
                "maturity_date=2030-04-15", "day_count=ACT/ACT-ICMA", "yield_day_count=ACT/ACT-ICMA"));
        CashFlowLine first = s.lines().get(0);
        assertEquals(d("2024-10-15"), first.accrualEnd());
        assertFalse(first.regular());
        // ICMA long stub: regular half-year Apr-Oct 2024 (0.5) + Jan 15-Apr 15 (91 days) measured in the
        // notional period Oct 15 2023-Apr 15 2024 (183 days) -> (0.5 + 0.5 * 91/183) * 7
        assertEquals((0.5 + 0.5 * 91 / 183.0) * 7, first.coupon(), 1e-9);
    }

    @Test
    void endOfMonthRollsStayOnMonthEnd() {
        BondSchedule s = Bonds.schedule(Bonds.with("issue_date=2024-02-29", "maturity_date=2027-08-31", "eom=true",
                "calendar=WEEKENDS", "accrual_bdc=UNADJUSTED"));
        for (LocalDate u : s.unadjustedDates()) assertEquals(u.lengthOfMonth(), u.getDayOfMonth(), u.toString());
    }

    @Test
    void holidayMaturityIsPaidOnNextBusinessDay() {
        // 2033-01-15 is a Saturday
        BondSchedule s = Bonds.schedule(Bonds.with("calendar=WEEKENDS", "maturity_date=2033-01-15", "issue_date=2023-01-15"));
        assertEquals(d("2033-01-17"), s.finalPaymentDate());
    }

    @Test
    void accruedIsZeroOnCouponDateAndLinearInside() {
        BondSchedule s = Bonds.schedule(Bonds.custom());
        assertEquals(0, s.accruedNanos(d("2024-07-15"), null));
        // 30/360: 2024-07-15 -> 2024-10-15 = 90 days of 180 -> 1.75
        assertEquals(1_750_000_000L, s.accruedNanos(d("2024-10-15"), null));
    }

    @Test
    void exCouponWindowGivesNegativeAccrued() {
        BondSchedule s = Bonds.schedule(Bonds.with("ex_coupon_days=7"));
        LocalDate settle = d("2024-07-10"); // 5 days before the 15 Jul coupon, inside the 7-day window
        assertTrue(s.isExCoupon(settle));
        assertTrue(s.accruedNanos(settle, null) < 0);
        PreparedBond b = Bonds.prepared(Bonds.with("ex_coupon_days=7"), "2024-07-10");
        assertTrue(b.exCoupon());
        assertEquals(-5.0 / 360 * 7, b.accrued(), 1e-9);
        assertFalse(s.isExCoupon(d("2024-07-07")));
    }

    @Test
    void amortizationReducesOutstanding() {
        BondSchedule s = Bonds.schedule(Bonds.with("amortization=2028-01-15:25|2030-01-15:25"));
        assertEquals(CashFlowLine.HUNDRED_NANOS, s.outstandingNanos(d("2027-06-01")));
        assertEquals(75 * CashFlowLine.NANOS, s.outstandingNanos(d("2028-06-01")));
        assertEquals(50 * CashFlowLine.NANOS, s.outstandingNanos(d("2031-06-01")));
        // coupon after the first amortization is on 75
        CashFlowLine after = s.lines().stream().filter(l -> l.accrualStart().equals(d("2028-01-15"))).findFirst().orElseThrow();
        assertEquals(75 * CashFlowLine.NANOS, after.notionalNanos());
        assertEquals(new BigDecimal("2.625"), BigDecimal.valueOf(after.couponNanos(), 9).stripTrailingZeros());
    }

    @Test
    void stepUpChangesRate() {
        BondSchedule s = Bonds.schedule(Bonds.with("coupon_type=STEP", "steps=2027-01-15:8|2029-01-15:9"));
        assertEquals(3.5, s.lines().get(0).coupon(), 1e-12);
        assertEquals(4.0, s.lines().get(6).coupon(), 1e-12);
        assertEquals(4.5, s.lines().get(19).coupon(), 1e-12);
    }

    @Test
    void amortizationOffScheduleIsRejected() {
        InvalidInputException e = assertThrows(InvalidInputException.class,
                () -> ScheduleBuilder.build(TermSheetFactory.fromFields(Bonds.with("amortization=2027-03-17:10"))));
        assertEquals("E_AMORT_NOT_ON_SCHEDULE", e.primaryCode());
    }

    @Test
    void leapDayIssueOnThirtyThreeSixty() {
        BondSchedule s = Bonds.schedule(Bonds.with("issue_date=2024-02-29", "maturity_date=2029-02-28", "frequency=1",
                "yield_frequency=1"));
        assertTrue(s.lines().size() >= 5);
        assertEquals(CashFlowLine.HUNDRED_NANOS, s.lines().stream().mapToLong(CashFlowLine::principalNanos).sum());
    }
}
