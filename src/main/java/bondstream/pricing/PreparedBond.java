package bondstream.pricing;

import bondstream.daycount.DayCount;
import bondstream.daycount.DayCounts;
import bondstream.schedule.BondSchedule;
import bondstream.schedule.CashFlowLine;
import bondstream.termsheet.InvalidInputException;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.List;

/**
 * A bond frozen at one settlement date: live cash-flow amounts (per 100 OUTSTANDING face),
 * their discount times under the yield basis and under the curve basis, and the accrued interest.
 *
 * Everything that does not depend on the market (schedule, day counts, ex-coupon status) is
 * computed once here, so repricing on every market tick is a single tight loop over
 * two primitive arrays.
 *
 * Yield times follow the stepwise convention used by bond markets (and QuantLib):
 * each step is measured inside its own coupon reference period, so ACT/ACT ICMA gives
 * exactly 1/f per regular period.
 */
public final class PreparedBond {
    private final BondSchedule schedule;
    private final LocalDate settlement;
    private final YieldBasis basis;
    private final double[] amounts;
    private final double[] yieldTimes;
    private final double[] curveTimes;
    private final LocalDate[] paymentDates;
    private final int[] lineIndex;
    private final double settleCurveTime;
    private final long outstandingNanos;
    private final long accruedNanosOriginal;
    private final BigDecimal accruedPer100;
    private final boolean exCoupon;

    private PreparedBond(BondSchedule schedule, LocalDate settlement, YieldBasis basis, double[] amounts, double[] yieldTimes,
                         double[] curveTimes, LocalDate[] paymentDates, int[] lineIndex, double settleCurveTime,
                         long outstandingNanos, long accruedNanosOriginal, BigDecimal accruedPer100, boolean exCoupon) {
        this.schedule = schedule;
        this.settlement = settlement;
        this.basis = basis;
        this.amounts = amounts;
        this.yieldTimes = yieldTimes;
        this.curveTimes = curveTimes;
        this.paymentDates = paymentDates;
        this.lineIndex = lineIndex;
        this.settleCurveTime = settleCurveTime;
        this.outstandingNanos = outstandingNanos;
        this.accruedNanosOriginal = accruedNanosOriginal;
        this.accruedPer100 = accruedPer100;
        this.exCoupon = exCoupon;
    }

    public static PreparedBond prepare(BondSchedule s, LocalDate settle) throws InvalidInputException {
        return prepare(s, settle, YieldBasis.of(s.termSheet()), settle, null, null);
    }

    /**
     * @param curveDate         reference date of the discount curve (curve times are ACT/365F from it)
     * @param floatCouponNanos  per-line coupon amounts for floaters (null for fixed-rate bonds)
     * @param floatRunningRate  running period's coupon rate % for a floater's accrued (null otherwise)
     */
    public static PreparedBond prepare(BondSchedule s, LocalDate settle, YieldBasis basis, LocalDate curveDate,
                                       long[] floatCouponNanos, BigDecimal floatRunningRate) throws InvalidInputException {
        if (settle.isBefore(s.termSheet().issueDate())) {
            throw new InvalidInputException("E_SETTLE_BEFORE_ISSUE", "settlement_date", settle + " is before issue " + s.termSheet().issueDate());
        }
        int first = s.firstLiveLine(settle);
        if (first < 0) {
            throw new InvalidInputException("E_MATURED", "settlement_date", "no cash flows after " + settle + " (bond has matured)");
        }
        List<CashFlowLine> lines = s.lines();
        int n = lines.size() - first;
        long outstanding = s.outstandingNanos(settle);
        if (outstanding <= 0) throw new InvalidInputException("E_MATURED", "settlement_date", "no outstanding notional at " + settle);
        double scale = CashFlowLine.HUNDRED_NANOS / (double) outstanding / CashFlowLine.NANOS;
        boolean ex = s.isExCoupon(settle);

        double[] amounts = new double[n];
        double[] yt = new double[n];
        double[] ct = new double[n];
        LocalDate[] pays = new LocalDate[n];
        int[] idx = new int[n];
        DayCount ydc = basis.dayCount();
        LocalDate lastDate = settle;
        double t = 0;
        for (int k = 0; k < n; k++) {
            CashFlowLine l = lines.get(first + k);
            long coupon = l.floating() ? (floatCouponNanos == null ? 0 : floatCouponNanos[l.index()]) : l.couponNanos();
            if (k == 0 && ex) coupon = 0;
            amounts[k] = (coupon + l.principalNanos()) * scale;
            LocalDate pay = l.paymentDate();
            double step;
            if (l.hasCoupon()) {
                if (!lastDate.equals(l.accrualStart())) {
                    step = ydc.yearFraction(l.accrualStart(), pay, l.refStart(), l.refEnd())
                            - ydc.yearFraction(l.accrualStart(), lastDate, l.refStart(), l.refEnd());
                } else {
                    step = ydc.yearFraction(lastDate, pay, l.refStart(), l.refEnd());
                }
            } else {
                LocalDate refStart = lastDate.equals(settle) ? pay.minusYears(1) : lastDate;
                step = ydc.yearFraction(lastDate, pay, refStart, pay);
            }
            t += step;
            yt[k] = t;
            ct[k] = DayCounts.ACT_365F.yearFraction(curveDate, pay);
            pays[k] = pay;
            idx[k] = l.index();
            lastDate = pay;
        }
        long accrued = s.accruedNanos(settle, floatRunningRate);
        BigDecimal accruedPer100 = BigDecimal.valueOf(accrued).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(outstanding), MathContext.DECIMAL64);
        return new PreparedBond(s, settle, basis, amounts, yt, ct, pays, idx,
                DayCounts.ACT_365F.yearFraction(curveDate, settle), outstanding, accrued, accruedPer100, ex);
    }

    public BondSchedule schedule() { return schedule; }
    public LocalDate settlement() { return settlement; }
    public YieldBasis basis() { return basis; }
    public int size() { return amounts.length; }
    public double amount(int k) { return amounts[k]; }
    public double yieldTime(int k) { return yieldTimes[k]; }
    public double curveTime(int k) { return curveTimes[k]; }
    public LocalDate paymentDate(int k) { return paymentDates[k]; }
    public int lineIndex(int k) { return lineIndex[k]; }
    public double settleCurveTime() { return settleCurveTime; }
    public double maxYieldTime() { return yieldTimes[yieldTimes.length - 1]; }
    public double maxCurveTime() { return curveTimes[curveTimes.length - 1]; }
    public boolean exCoupon() { return exCoupon; }

    /** Outstanding notional as a fraction of original face (1.0 unless amortizing). */
    public double outstandingFraction() { return outstandingNanos / (double) CashFlowLine.HUNDRED_NANOS; }
    public long outstandingNanos() { return outstandingNanos; }

    /** Accrued interest per 100 outstanding (exact decimal). */
    public BigDecimal accruedExact() { return accruedPer100; }
    public double accrued() { return accruedPer100.doubleValue(); }
    public long accruedNanosOriginal() { return accruedNanosOriginal; }

    double[] amounts() { return amounts; }
    double[] yieldTimes() { return yieldTimes; }
    double[] curveTimes() { return curveTimes; }

    /**
     * The same bond redeemed early at {@code exercisePricePct} per 100 of the notional outstanding
     * on {@code exerciseDate} (issuer call or investor put). Coupons paid before the exercise date
     * are kept; the running coupon is paid pro rata up to the exercise date.
     */
    public PreparedBond truncatedAt(LocalDate exerciseDate, double exercisePricePct) {
        if (!exerciseDate.isAfter(settlement)) throw new IllegalArgumentException("exercise date must be after settlement");
        int m = 0;
        while (m < amounts.length && paymentDates[m].isBefore(exerciseDate)) m++;
        if (m == amounts.length) return this;
        CashFlowLine l = schedule.lines().get(lineIndex[m]);
        DayCount dc = schedule.termSheet().dayCount();
        long coupon;
        if (!l.hasCoupon() || l.floating()) {
            coupon = 0;
        } else if (!exerciseDate.isBefore(l.accrualEnd())) {
            coupon = l.couponNanos();
        } else {
            coupon = BondSchedule.amountNanos(l.notionalNanos(), l.ratePct(),
                    dc.fraction(l.accrualStart(), exerciseDate, l.refStart(), l.refEnd()));
        }
        if (m == 0 && exCoupon) coupon = 0;
        long principal = Math.round(l.notionalNanos() * (exercisePricePct / 100.0));
        double scale = CashFlowLine.HUNDRED_NANOS / (double) outstandingNanos / CashFlowLine.NANOS;

        double[] a = java.util.Arrays.copyOf(amounts, m + 1);
        double[] yt = java.util.Arrays.copyOf(yieldTimes, m + 1);
        double[] ct = java.util.Arrays.copyOf(curveTimes, m + 1);
        LocalDate[] pd = java.util.Arrays.copyOf(paymentDates, m + 1);
        int[] li = java.util.Arrays.copyOf(lineIndex, m + 1);
        a[m] = (coupon + principal) * scale;
        LocalDate lastDate = m == 0 ? settlement : paymentDates[m - 1];
        DayCount ydc = basis.dayCount();
        double step;
        if (l.hasCoupon() && !lastDate.equals(l.accrualStart())) {
            step = ydc.yearFraction(l.accrualStart(), exerciseDate, l.refStart(), l.refEnd())
                    - ydc.yearFraction(l.accrualStart(), lastDate, l.refStart(), l.refEnd());
        } else {
            step = ydc.yearFraction(lastDate, exerciseDate, l.refStart(), l.refEnd());
        }
        yt[m] = (m == 0 ? 0 : yieldTimes[m - 1]) + step;
        ct[m] = settleCurveTime + DayCounts.ACT_365F.yearFraction(settlement, exerciseDate);
        pd[m] = exerciseDate;
        return new PreparedBond(schedule, settlement, basis, a, yt, ct, pd, li, settleCurveTime,
                outstandingNanos, accruedNanosOriginal, accruedPer100, exCoupon);
    }

    /** Sum of undiscounted remaining cash flows per 100 outstanding. */
    public double undiscountedTotal() {
        double s = 0;
        for (double a : amounts) s += a;
        return s;
    }
}
