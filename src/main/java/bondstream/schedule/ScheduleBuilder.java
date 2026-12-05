package bondstream.schedule;

import bondstream.daycount.YearFraction;
import bondstream.termsheet.CouponType;
import bondstream.termsheet.DatedValue;
import bondstream.termsheet.InvalidInputException;
import bondstream.termsheet.TermSheet;
import bondstream.time.BusinessDayConvention;
import bondstream.time.HolidayCalendar;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Generates coupon schedules.
 *
 * Dates roll BACKWARD from maturity in whole coupon periods, each computed from the
 * maturity date itself (maturity - k*period), so month-end clamping never drifts.
 * The left-over piece at the start becomes a short front stub, or a long one if an
 * explicit first-coupon date is given. Schedule dates are then adjusted with the
 * accrual convention; payment dates with the payment convention.
 */
public final class ScheduleBuilder {
    private ScheduleBuilder() {}

    public static BondSchedule build(TermSheet ts) throws InvalidInputException {
        HolidayCalendar cal = ts.calendar();
        if (ts.couponType() == CouponType.ZERO) {
            LocalDate pay = cal.adjust(ts.maturityDate(), ts.redemptionBdc());
            long principal = redemptionNanos(CashFlowLine.HUNDRED_NANOS, ts.redemptionPct());
            CashFlowLine line = new CashFlowLine(0, ts.issueDate(), ts.maturityDate(), ts.issueDate(), ts.maturityDate(),
                    pay, null, YearFraction.ZERO, CashFlowLine.HUNDRED_NANOS, BigDecimal.ZERO, 0, principal, false, false, true);
            return new BondSchedule(ts, List.of(line), List.of(ts.issueDate(), ts.maturityDate()));
        }

        int months = ts.periodMonths();
        BusinessDayConvention conv = ts.accrualBdc();
        LocalDate maturity = ts.maturityDate();
        LocalDate issue = ts.issueDate();
        LocalDate first = ts.firstCouponDate();
        boolean eom = ts.endOfMonth() && isMonthEnd(cal, maturity, conv);

        // ---- 1. backward generation of unadjusted dates ----
        List<LocalDate> dates = new ArrayList<>();
        List<Boolean> regular = new ArrayList<>();
        dates.add(maturity);
        LocalDate exit = first != null ? first : issue;
        for (int k = 1; ; k++) {
            LocalDate temp = maturity.minusMonths((long) k * months);
            if (eom) temp = temp.withDayOfMonth(temp.lengthOfMonth());
            if (temp.isBefore(exit)) {
                if (first != null && !cal.adjust(last(dates), conv).equals(cal.adjust(first, conv))) {
                    dates.add(first);
                    regular.add(false);
                }
                break;
            }
            if (!cal.adjust(last(dates), conv).equals(cal.adjust(temp, conv))) {
                dates.add(temp);
                regular.add(true);
            }
            if (k > 2400) throw new InvalidInputException("E_SCHEDULE", "maturity_date", "schedule exceeds 2400 periods");
        }
        if (!cal.adjust(last(dates), conv).equals(cal.adjust(issue, conv))) {
            dates.add(issue);
            regular.add(false);
        }
        Collections.reverse(dates);
        Collections.reverse(regular);
        List<LocalDate> unadjusted = List.copyOf(dates);

        // ---- 2. adjustment ----
        List<LocalDate> adj = new ArrayList<>(dates.size());
        for (int i = 0; i < dates.size(); i++) {
            LocalDate d = dates.get(i);
            if (eom && i > 0 && i < dates.size() - 1) {
                d = conv == BusinessDayConvention.UNADJUSTED ? d.withDayOfMonth(d.lengthOfMonth()) : cal.endOfMonth(d);
            } else {
                d = cal.adjust(d, conv);
            }
            adj.add(d);
        }
        for (int i = 1; i < adj.size(); i++) {
            if (!adj.get(i).isAfter(adj.get(i - 1))) {
                throw new InvalidInputException("E_SCHEDULE", "maturity_date", "degenerate schedule around " + adj.get(i));
            }
        }

        // ---- 3. principal schedule ----
        Map<LocalDate, Long> amortByDate = new HashMap<>();
        for (DatedValue a : ts.amortization()) {
            int idx = unadjusted.indexOf(a.date());
            if (idx <= 0) {
                throw new InvalidInputException("E_AMORT_NOT_ON_SCHEDULE", "amortization",
                        a.date() + " is not a coupon date of the schedule");
            }
            amortByDate.put(a.date(), a.value().multiply(BigDecimal.valueOf(CashFlowLine.NANOS)).setScale(0, RoundingMode.HALF_EVEN).longValueExact());
        }

        // ---- 4. lines ----
        int n = adj.size() - 1;
        List<CashFlowLine> lines = new ArrayList<>(n);
        long outstanding = CashFlowLine.HUNDRED_NANOS;
        for (int i = 1; i <= n; i++) {
            LocalDate start = adj.get(i - 1), end = adj.get(i);
            LocalDate refStart = start, refEnd = end;
            boolean reg = regular.get(i - 1);
            if (i == 1 && !reg) refStart = cal.adjust(end.minusMonths(months), conv);
            if (i == n && n > 1 && !reg) refEnd = cal.adjust(start.plusMonths(months), conv);

            boolean last = i == n;
            LocalDate pay = cal.adjust(end, last ? ts.redemptionBdc() : ts.paymentBdc());
            LocalDate exDate = ts.exCouponDays() > 0 ? pay.minusDays(ts.exCouponDays()) : null;

            YearFraction yf = ts.dayCount().fraction(start, end, refStart, refEnd);
            BigDecimal rate = rateFor(ts, unadjusted.get(i - 1));
            long coupon = ts.isFloating() ? 0 : BondSchedule.amountNanos(outstanding, rate, yf);

            long principal;
            if (last) {
                principal = redemptionNanos(outstanding, ts.redemptionPct());
            } else {
                principal = amortByDate.getOrDefault(unadjusted.get(i), 0L);
                if (principal > outstanding) {
                    throw new InvalidInputException("E_AMORT_SUM", "amortization", "repayment exceeds outstanding notional");
                }
            }
            lines.add(new CashFlowLine(i - 1, start, end, refStart, refEnd, pay, exDate, yf, outstanding, rate,
                    coupon, principal, true, ts.isFloating(), reg));
            outstanding -= last ? outstanding : principal;
        }
        return new BondSchedule(ts, lines, unadjusted);
    }

    private static BigDecimal rateFor(TermSheet ts, LocalDate periodStart) {
        if (ts.isFloating()) return ts.floating().spreadBps().movePointLeft(2);
        BigDecimal r = ts.couponPct();
        if (ts.couponType() == CouponType.STEP) {
            for (DatedValue s : ts.steps()) {
                if (!s.date().isAfter(periodStart)) r = s.value();
            }
        }
        return r;
    }

    private static long redemptionNanos(long outstanding, BigDecimal redemptionPct) {
        return BigDecimal.valueOf(outstanding).multiply(redemptionPct)
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_EVEN).longValueExact();
    }

    private static boolean isMonthEnd(HolidayCalendar cal, LocalDate d, BusinessDayConvention conv) {
        return conv == BusinessDayConvention.UNADJUSTED ? d.getDayOfMonth() == d.lengthOfMonth() : cal.isEndOfMonth(d);
    }

    private static LocalDate last(List<LocalDate> l) { return l.get(l.size() - 1); }
}
