package bondstream.termsheet;

import bondstream.daycount.DayCount;
import bondstream.time.BusinessDayConvention;
import bondstream.time.HolidayCalendar;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * A fully resolved, validated bond term sheet. Instances only come out of
 * {@link TermSheetFactory}, which applies market-preset defaults and validates every field.
 *
 * @param face             notional of one unit (e.g. 1,000,000 for an Indian NCD); prices are per 100
 * @param couponPct        annual coupon in percent (FIXED); ignored for ZERO/FLOATING; base rate for STEP
 * @param frequency        coupons per year (1,2,3,4,6,12); 0 for ZERO
 * @param accrualBdc       adjustment of accrual (schedule) dates
 * @param paymentBdc       adjustment of coupon payment dates
 * @param redemptionBdc    adjustment of the final redemption date (SEBI: preceding business day)
 * @param exCouponDays     calendar days before payment when the bond trades ex-coupon (record date); 0 = none
 * @param settlementLag    T+n business days
 * @param yieldFrequency   compounding frequency used to quote yields
 * @param yieldDayCount    day count used to measure time when discounting at a yield
 * @param redemptionPct    redemption amount per 100 outstanding
 * @param steps            step-up coupon schedule: (date from which the rate applies, rate %)
 * @param amortization     principal repayments: (scheduled date, % of original face)
 * @param calls            issuer call schedule: (date, call price per 100)
 * @param puts             investor put schedule: (date, put price per 100)
 */
public record TermSheet(
        String id,
        String preset,
        String currency,
        BigDecimal face,
        CouponType couponType,
        BigDecimal couponPct,
        int frequency,
        LocalDate issueDate,
        LocalDate maturityDate,
        LocalDate firstCouponDate,
        DayCount dayCount,
        BusinessDayConvention accrualBdc,
        BusinessDayConvention paymentBdc,
        BusinessDayConvention redemptionBdc,
        HolidayCalendar calendar,
        boolean endOfMonth,
        int exCouponDays,
        int settlementLag,
        Compounding yieldCompounding,
        int yieldFrequency,
        DayCount yieldDayCount,
        BigDecimal redemptionPct,
        List<DatedValue> steps,
        List<DatedValue> amortization,
        List<DatedValue> calls,
        List<DatedValue> puts,
        FloatingSpec floating) {

    public TermSheet {
        steps = List.copyOf(steps);
        amortization = List.copyOf(amortization);
        calls = List.copyOf(calls);
        puts = List.copyOf(puts);
    }

    public boolean isZero() { return couponType == CouponType.ZERO; }
    public boolean isFloating() { return couponType == CouponType.FLOATING; }
    public boolean isCallable() { return !calls.isEmpty(); }
    public boolean isPutable() { return !puts.isEmpty(); }
    public boolean isAmortizing() { return !amortization.isEmpty(); }

    /** Months between regular coupon dates. */
    public int periodMonths() { return frequency == 0 ? 12 : 12 / frequency; }

    /** Settlement date for a trade done on tradeDate (T + settlementLag business days). */
    public LocalDate settlementFor(LocalDate tradeDate) {
        return calendar.advanceBusinessDays(tradeDate, settlementLag);
    }
}
