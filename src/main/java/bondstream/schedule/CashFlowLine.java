package bondstream.schedule;

import bondstream.daycount.YearFraction;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One payment date of a bond. Money is fixed-point: nanos (1e-9) per 100 of ORIGINAL face.
 *
 * @param accrualStart   adjusted accrual start (schedule date)
 * @param accrualEnd     adjusted accrual end (schedule date)
 * @param refStart       coupon reference period start (differs from accrualStart only for stubs)
 * @param refEnd         coupon reference period end
 * @param paymentDate    business-day adjusted payment date
 * @param exDate         first date on which a buyer no longer receives this coupon (null = none)
 * @param accrualFraction exact year fraction of the accrual period under the bond's day count
 * @param notionalNanos  outstanding notional during this period, nanos per 100 original face
 * @param ratePct        fixed/step coupon rate in percent; for floaters the spread in percent
 * @param couponNanos    coupon amount (0 for floaters: projected at pricing time)
 * @param principalNanos principal repaid on paymentDate
 * @param hasCoupon      false for the redemption-only line of a zero-coupon bond
 * @param floating       coupon is index + spread
 * @param regular        false for first/last stub periods
 */
public record CashFlowLine(
        int index,
        LocalDate accrualStart,
        LocalDate accrualEnd,
        LocalDate refStart,
        LocalDate refEnd,
        LocalDate paymentDate,
        LocalDate exDate,
        YearFraction accrualFraction,
        long notionalNanos,
        BigDecimal ratePct,
        long couponNanos,
        long principalNanos,
        boolean hasCoupon,
        boolean floating,
        boolean regular) {

    public static final long NANOS = 1_000_000_000L;
    public static final long HUNDRED_NANOS = 100L * NANOS;

    public long totalNanos() { return couponNanos + principalNanos; }

    public double coupon() { return couponNanos / (double) NANOS; }
    public double principal() { return principalNanos / (double) NANOS; }
}
