package bondstream.schedule;

import bondstream.daycount.YearFraction;
import bondstream.termsheet.TermSheet;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;

/** The generated cash-flow schedule of a bond. Immutable; independent of market data. */
public final class BondSchedule {
    private final TermSheet termSheet;
    private final List<CashFlowLine> lines;
    private final List<LocalDate> unadjustedDates;

    BondSchedule(TermSheet termSheet, List<CashFlowLine> lines, List<LocalDate> unadjustedDates) {
        this.termSheet = termSheet;
        this.lines = List.copyOf(lines);
        this.unadjustedDates = List.copyOf(unadjustedDates);
    }

    public TermSheet termSheet() { return termSheet; }
    public List<CashFlowLine> lines() { return lines; }
    public List<LocalDate> unadjustedDates() { return unadjustedDates; }

    public LocalDate finalPaymentDate() { return lines.get(lines.size() - 1).paymentDate(); }

    /** Index of the first line paid strictly after settle, or -1 if everything has been paid. */
    public int firstLiveLine(LocalDate settle) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).paymentDate().isAfter(settle)) return i;
        }
        return -1;
    }

    /** Outstanding notional at settlement, nanos per 100 original face. */
    public long outstandingNanos(LocalDate settle) {
        int i = firstLiveLine(settle);
        return i < 0 ? 0 : lines.get(i).notionalNanos();
    }

    /** True if settle falls in the ex-coupon window of the next coupon. */
    public boolean isExCoupon(LocalDate settle) {
        int i = firstLiveLine(settle);
        if (i < 0) return false;
        CashFlowLine l = lines.get(i);
        return l.hasCoupon() && l.exDate() != null && !settle.isBefore(l.exDate());
    }

    /**
     * Accrued interest at settlement, nanos per 100 ORIGINAL face, half-even rounded.
     * Negative inside the ex-coupon window (the seller keeps the whole coupon).
     *
     * @param floatingRatePct coupon rate for the running period of a floater (index fixing + spread); ignored otherwise
     */
    public long accruedNanos(LocalDate settle, BigDecimal floatingRatePct) {
        int i = firstLiveLine(settle);
        if (i < 0) return 0;
        CashFlowLine l = lines.get(i);
        if (!l.hasCoupon() || !settle.isAfter(l.accrualStart())) return 0;
        BigDecimal rate = l.floating() ? floatingRatePct : l.ratePct();
        if (rate == null) throw new IllegalArgumentException("floating accrued needs the current coupon rate");
        boolean ex = l.exDate() != null && !settle.isBefore(l.exDate());
        YearFraction yf;
        if (ex) {
            LocalDate end = settle.isAfter(l.accrualEnd()) ? settle : l.accrualEnd();
            yf = termSheet.dayCount().fraction(settle, end, l.refStart(), l.refEnd()).negate();
        } else {
            LocalDate end = settle.isBefore(l.accrualEnd()) ? settle : l.accrualEnd();
            yf = termSheet.dayCount().fraction(l.accrualStart(), end, l.refStart(), l.refEnd());
        }
        return amountNanos(l.notionalNanos(), rate, yf);
    }

    /** notional * rate% * yf, in nanos, exact decimal arithmetic then half-even rounding. */
    public static long amountNanos(long notionalNanos, BigDecimal ratePct, YearFraction yf) {
        return BigDecimal.valueOf(notionalNanos)
                .multiply(ratePct)
                .multiply(BigDecimal.valueOf(yf.num()))
                .divide(BigDecimal.valueOf(yf.den()).multiply(BigDecimal.valueOf(100)), 0, RoundingMode.HALF_EVEN)
                .longValueExact();
    }
}
