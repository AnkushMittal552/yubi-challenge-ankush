package bondstream.pricing;

import bondstream.curve.CurvePricer;
import bondstream.curve.ZeroCurve;
import bondstream.schedule.BondSchedule;
import bondstream.schedule.ScheduleBuilder;
import bondstream.support.Bonds;
import bondstream.support.Fixtures;
import bondstream.termsheet.InvalidInputException;
import bondstream.termsheet.TermSheetFactory;
import net.jqwik.api.*;
import net.jqwik.api.constraints.DoubleRange;

import java.time.LocalDate;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Invariants that must hold for every bond the generator can produce (random conventions, stubs,
 * ex-coupon windows, amortization, settlement anywhere in the bond's life, yields from -1% to 40%).
 */
class PricingProperties {
    static final ZeroCurve CURVE = Fixtures.curve();
    static final String[] DAY_COUNTS = {"30/360", "30E/360", "ACT/360", "ACT/365F", "ACT/ACT-ICMA", "ACT/ACT-ISDA", "ACT/ACT-AFB", "NL/365"};
    static final String[] COMPOUNDING = {"COMPOUNDED", "COMPOUNDED", "CONTINUOUS", "SIMPLE_THEN_COMPOUNDED"};
    static final int[] FREQS = {1, 2, 4, 12};

    record Case(Map<String, String> fields, PreparedBond bond) {
        @Override public String toString() { return fields.toString() + " @ " + bond.settlement(); }
    }

    @Provide
    Arbitrary<Case> bonds() {
        return Arbitraries.randoms().map(r -> {
            for (int attempt = 0; ; attempt++) {
                int freq = FREQS[r.nextInt(FREQS.length)];
                String dc = DAY_COUNTS[r.nextInt(DAY_COUNTS.length)];
                LocalDate issue = LocalDate.of(2015, 1, 1).plusDays(r.nextInt(4000));
                LocalDate maturity = issue.plusMonths(6 + r.nextInt(30 * 12)).plusDays(r.nextInt(3) == 0 ? r.nextInt(40) : 0);
                boolean zero = r.nextInt(10) == 0;
                Map<String, String> m = Bonds.with(
                        "id=P" + attempt,
                        "coupon_type=" + (zero ? "ZERO" : "FIXED"),
                        "coupon_pct=" + (zero ? "0" : String.format(java.util.Locale.ROOT, "%.3f", r.nextDouble() * 15)),
                        "frequency=" + freq, "yield_frequency=" + freq,
                        "issue_date=" + issue, "maturity_date=" + maturity,
                        "day_count=" + dc, "yield_day_count=" + dc,
                        "calendar=" + (r.nextBoolean() ? "IN_NSE" : "WEEKENDS"),
                        "accrual_bdc=" + (r.nextBoolean() ? "UNADJUSTED" : "MODIFIED_FOLLOWING"),
                        "ex_coupon_days=" + (r.nextInt(4) == 0 ? 7 : 0),
                        "yield_compounding=" + COMPOUNDING[r.nextInt(COMPOUNDING.length)],
                        "face=" + new String[]{"100", "1000", "100000"}[r.nextInt(3)]);
                if (zero) m.remove("frequency");
                long life = maturity.toEpochDay() - issue.toEpochDay();
                LocalDate settle = issue.plusDays(1 + r.nextInt((int) Math.max(1, life - 10)));
                try {
                    BondSchedule s = ScheduleBuilder.build(TermSheetFactory.fromFields(m));
                    return new Case(m, PreparedBond.prepare(s, settle));
                } catch (InvalidInputException e) {
                    if (attempt > 50) throw new IllegalStateException(e);
                }
            }
        });
    }

    @Property
    void priceToYieldRoundTrip(@ForAll("bonds") Case c, @ForAll @DoubleRange(min = -0.01, max = 0.40) double y) throws Exception {
        PreparedBond b = c.bond();
        Valuation v = BondPricer.fromYield(b, y);
        Valuation back = BondPricer.fromDirtyPrice(b, v.dirtyPrice());
        assertEquals(y, back.yield(), 1e-9, c.toString());
        assertEquals(v.dirtyPrice(), BondPricer.fromYield(b, back.yield()).dirtyPrice(), 1e-9 * v.dirtyPrice());
    }

    @Property
    void dirtyEqualsCleanPlusAccrued(@ForAll("bonds") Case c, @ForAll @DoubleRange(min = -0.01, max = 0.40) double y) throws Exception {
        Valuation v = BondPricer.fromYield(c.bond(), y);
        assertEquals(v.dirtyPrice(), v.cleanPrice() + v.accrued().doubleValue(), 1e-12 * Math.max(1, v.dirtyPrice()));
    }

    @Property
    void priceIsStrictlyDecreasingAndConvexInYield(@ForAll("bonds") Case c, @ForAll @DoubleRange(min = -0.01, max = 0.40) double y) throws Exception {
        PreparedBond b = c.bond();
        double h = 1e-4;
        double p0 = YieldMath.price(b, y - h), p1 = YieldMath.price(b, y), p2 = YieldMath.price(b, y + h);
        assertTrue(p0 > p1 && p1 > p2, "monotone");
        assertTrue(p0 + p2 - 2 * p1 > -1e-12 * p1, "convex");
        assertTrue(BondPricer.fromYield(b, y).convexity() > 0);
    }

    @Property
    void analyticRiskMatchesFiniteDifferences(@ForAll("bonds") Case c, @ForAll @DoubleRange(min = 0.0, max = 0.30) double y) throws Exception {
        PreparedBond b = c.bond();
        Valuation v = BondPricer.fromYield(b, y);
        double h = 1e-6;
        double up = YieldMath.price(b, y + h), dn = YieldMath.price(b, y - h), p = v.dirtyPrice();
        double fdDuration = -(up - dn) / (2 * h * p);
        double h2 = 1e-4; // second difference: larger step, cancellation error ~ 4 eps / h^2
        double fdConvexity = (YieldMath.price(b, y + h2) + YieldMath.price(b, y - h2) - 2 * p) / (h2 * h2 * p);
        assertEquals(fdDuration, v.modifiedDuration(), 1e-6 * Math.max(1, v.modifiedDuration()));
        assertEquals(fdConvexity, v.convexity(), 1e-4 * Math.max(1, v.convexity()));
        assertEquals((dn - up) / 2 / h * 1e-4, v.dv01(), 1e-8 * Math.max(1, Math.abs(v.dv01())));
    }

    @Property
    void faceAmountDoesNotChangePerHundredPrice(@ForAll("bonds") Case c, @ForAll @DoubleRange(min = -0.01, max = 0.40) double y) throws Exception {
        Map<String, String> other = new java.util.LinkedHashMap<>(c.fields());
        other.put("face", c.fields().get("face").equals("100") ? "100000" : "100");
        PreparedBond b2 = Bonds.prepared(other, c.bond().settlement().toString());
        assertEquals(BondPricer.fromYield(c.bond(), y).dirtyPrice(), BondPricer.fromYield(b2, y).dirtyPrice(), 0.0);
    }

    @Property(maxDiscardRatio = 30)
    void zeroCouponMacaulayDurationEqualsTime(@ForAll("bonds") Case c, @ForAll @DoubleRange(min = -0.01, max = 0.40) double y) throws Exception {
        PreparedBond b = c.bond();
        Assume.that(b.size() == 1);
        assertEquals(b.yieldTime(0), BondPricer.fromYield(b, y).macaulayDuration(), 1e-12 * Math.max(1, b.yieldTime(0)));
    }

    @Property
    void curvePriceEqualsSumOfStrips(@ForAll("bonds") Case c, @ForAll @DoubleRange(min = -0.01, max = 0.05) double z) {
        PreparedBond b = c.bond();
        double strips = 0;
        double norm = CURVE.df(b.settleCurveTime()) * Math.exp(-z * b.settleCurveTime());
        for (int k = 0; k < b.size(); k++) {
            strips += b.amount(k) * CURVE.df(b.curveTime(k)) * Math.exp(-z * b.curveTime(k)) / norm;
        }
        assertEquals(strips, CurvePricer.dirty(b, CURVE, z), 1e-12 * strips);
    }

    @Property
    void zSpreadRoundTrip(@ForAll("bonds") Case c, @ForAll @DoubleRange(min = -0.02, max = 0.10) double z) throws Exception {
        PreparedBond b = c.bond();
        double p = CurvePricer.dirty(b, CURVE, z);
        assertEquals(z, CurvePricer.zSpread(b, CURVE, p), 1e-9);
    }

    @Property
    void keyRateDurationsSumToEffectiveDuration(@ForAll("bonds") Case c) {
        PreparedBond b = c.bond();
        double sum = 0;
        for (double k : CurvePricer.keyRateDurations(b, CURVE, 0.01)) sum += k;
        double eff = CurvePricer.effectiveDuration(b, CURVE, 0.01);
        assertEquals(eff, sum, 1e-6 * Math.max(1, eff));
    }

    @Property(tries = 150, maxDiscardRatio = 10)
    void yieldToWorstNeverExceedsYieldToMaturity(@ForAll("bonds") Case c, @ForAll @DoubleRange(min = 80, max = 120) double clean) throws Exception {
        PreparedBond plain = c.bond();
        LocalDate settle = plain.settlement();
        LocalDate callDate = null;
        for (var l : plain.schedule().lines()) {
            if (l.accrualEnd().isAfter(settle.plusDays(30)) && l.accrualEnd().isBefore(plain.schedule().termSheet().maturityDate().minusDays(30))) {
                callDate = l.accrualEnd();
                break;
            }
        }
        Assume.that(callDate != null && plain.size() > 2);
        Map<String, String> f = new java.util.LinkedHashMap<>(c.fields());
        f.put("calls", callDate + ":100");
        f.put("ex_coupon_days", "0");
        PreparedBond b = Bonds.prepared(f, settle.toString());
        OptionAnalytics.Result r;
        try {
            r = OptionAnalytics.fromDirtyPrice(b, clean + b.accrued());
        } catch (InvalidInputException e) {
            return; // price unattainable for this bond; covered elsewhere
        }
        assertTrue(r.yieldToWorst() <= r.ytm() + 1e-14);
        for (OptionAnalytics.Scenario s : r.scenarios()) assertTrue(r.yieldToWorst() <= s.yield() + 1e-14);
    }

    @Property
    void scheduleInvariants(@ForAll("bonds") Case c) {
        var lines = c.bond().schedule().lines();
        long principal = 0;
        for (int i = 0; i < lines.size(); i++) {
            var l = lines.get(i);
            principal += l.principalNanos();
            assertTrue(l.accrualEnd().isAfter(l.accrualStart()), "accrual period has positive length");
            if (i > 0) {
                assertEquals(lines.get(i - 1).accrualEnd(), l.accrualStart(), "accrual periods are contiguous");
                assertFalse(l.paymentDate().isBefore(lines.get(i - 1).paymentDate()), "payment dates non-decreasing");
            }
            assertTrue(l.couponNanos() >= 0);
        }
        assertEquals(bondstream.schedule.CashFlowLine.HUNDRED_NANOS, principal, "principal sums to face");
    }

    @Property(tries = 150, maxDiscardRatio = 10)
    void callablePriceNeverExceedsNonCallablePrice(@ForAll("bonds") Case c, @ForAll @DoubleRange(min = -0.01, max = 0.30) double y) throws Exception {
        PreparedBond plain = c.bond();
        LocalDate settle = plain.settlement();
        LocalDate callDate = null;
        for (var l : plain.schedule().lines()) {
            if (l.accrualEnd().isAfter(settle.plusDays(30)) && l.accrualEnd().isBefore(plain.schedule().termSheet().maturityDate().minusDays(30))) {
                callDate = l.accrualEnd();
                break;
            }
        }
        Assume.that(callDate != null);
        Map<String, String> f = new java.util.LinkedHashMap<>(c.fields());
        f.put("calls", callDate + ":100");
        PreparedBond callable = Bonds.prepared(f, settle.toString());
        double straight = BondPricer.fromYield(plain, y).dirtyPrice();
        OptionAnalytics.Result r = OptionAnalytics.fromYield(callable, y);
        assertTrue(r.priceToWorst() <= straight + 1e-9 * straight, r.priceToWorst() + " > " + straight);
    }
}
