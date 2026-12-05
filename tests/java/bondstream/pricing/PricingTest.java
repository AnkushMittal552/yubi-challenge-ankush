package bondstream.pricing;

import bondstream.support.Bonds;
import bondstream.termsheet.InvalidInputException;
import bondstream.schedule.BondSchedule;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class PricingTest {
    static LocalDate d(String s) { return LocalDate.parse(s); }

    @Test
    void parBondOnCouponDatePricesAtPar() throws Exception {
        PreparedBond b = Bonds.prepared("2026-01-15");
        Valuation v = BondPricer.fromYield(b, 0.07);
        assertEquals(100.0, v.dirtyPrice(), 1e-10);
        assertEquals(0.07, BondPricer.fromCleanPrice(b, 100).yield(), 1e-14);
    }

    @Test
    void negativeAndVeryHighYieldsSolve() throws Exception {
        PreparedBond b = Bonds.prepared("2026-03-02");
        for (double y : new double[]{-0.015, -0.005, 0.0, 0.41, 0.65, 1.5}) {
            Valuation v = BondPricer.fromYield(b, y);
            Valuation back = BondPricer.fromDirtyPrice(b, v.dirtyPrice());
            assertEquals(y, back.yield(), 1e-12, "y=" + y);
        }
    }

    @Test
    void zeroYieldPriceIsSumOfCashFlows() throws Exception {
        PreparedBond b = Bonds.prepared("2026-03-02");
        assertEquals(b.undiscountedTotal(), BondPricer.fromYield(b, 0.0).dirtyPrice(), 1e-10);
    }

    @Test
    void subPeriodMaturityUsesSimpleOrCompoundedConsistently() throws Exception {
        PreparedBond b = Bonds.prepared("2033-11-01", "yield_compounding=SIMPLE_THEN_COMPOUNDED");
        assertEquals(1, b.size());
        double y = 0.068;
        double t = b.yieldTime(0);
        assertEquals(b.amount(0) / (1 + y * t), BondPricer.fromYield(b, y).dirtyPrice(), 1e-10);
    }

    @Test
    void zeroCouponMacaulayEqualsTime() throws Exception {
        PreparedBond b = Bonds.prepared("2026-03-02", "coupon_type=ZERO", "coupon_pct=0");
        Valuation v = BondPricer.fromYield(b, 0.07);
        assertEquals(b.yieldTime(0), v.macaulayDuration(), 1e-12);
    }

    @Test
    void settlementAfterLastCashFlowIsMatured() {
        BondSchedule s = Bonds.schedule(Bonds.custom());
        InvalidInputException e = assertThrows(InvalidInputException.class, () -> PreparedBond.prepare(s, d("2034-02-01")));
        assertEquals("E_MATURED", e.primaryCode());
        // flows paid on the settlement date belong to the seller
        assertThrows(InvalidInputException.class, () -> PreparedBond.prepare(s, d("2034-01-16")));
    }

    @Test
    void settlementBeforeIssueIsRejected() {
        BondSchedule s = Bonds.schedule(Bonds.custom());
        InvalidInputException e = assertThrows(InvalidInputException.class, () -> PreparedBond.prepare(s, d("2023-12-01")));
        assertEquals("E_SETTLE_BEFORE_ISSUE", e.primaryCode());
    }

    @Test
    void impossiblePricesHaveNoYield() {
        PreparedBond b = Bonds.prepared("2026-03-02");
        assertEquals("E_NO_YIELD_SOLUTION", assertThrows(InvalidInputException.class,
                () -> BondPricer.fromDirtyPrice(b, 1e-6)).primaryCode(), "below the price at a 1,000,000% yield");
        assertEquals("E_NAN", assertThrows(InvalidInputException.class,
                () -> BondPricer.fromCleanPrice(b, Double.NaN)).primaryCode());
        assertThrows(InvalidInputException.class, () -> BondPricer.fromDirtyPrice(b, -5));
        assertThrows(InvalidInputException.class, () -> BondPricer.fromYield(b, Double.POSITIVE_INFINITY));
        assertThrows(InvalidInputException.class, () -> BondPricer.fromYield(b, -3.0));
    }

    @Test
    void solverConvergesInFewIterations() throws Exception {
        PreparedBond b = Bonds.prepared("2026-03-02");
        YieldSolver.Result r = YieldSolver.solve(b, 97.25);
        assertTrue(r.iterations() <= 8, "iterations " + r.iterations());
        assertFalse(r.usedBrent());
    }

    @Test
    void callableYieldToWorstIsNotAboveYieldToMaturity() throws Exception {
        PreparedBond b = Bonds.prepared("2026-03-02", "calls=2028-01-15:100|2030-01-15:100");
        OptionAnalytics.Result premium = OptionAnalytics.fromDirtyPrice(b, 106);
        assertTrue(premium.yieldToWorst() <= premium.ytm() + 1e-15);
        assertEquals(OptionAnalytics.Kind.CALL, premium.worst().kind());
        OptionAnalytics.Result discount = OptionAnalytics.fromDirtyPrice(b, 92);
        assertEquals(discount.ytm(), discount.yieldToWorst(), 1e-12, "at a discount the issuer does not call");
    }

    @Test
    void putableBondYieldToWorstAtADiscountIsThePut() throws Exception {
        PreparedBond b = Bonds.prepared("2026-03-02", "puts=2028-01-15:100");
        OptionAnalytics.Result r = OptionAnalytics.fromDirtyPrice(b, 92);
        assertTrue(r.scenarios().size() >= 2);
        assertTrue(r.yieldToWorst() <= r.ytm() + 1e-15);
    }

    @Test
    void amortizingBondPricesPerHundredOutstanding() throws Exception {
        PreparedBond b = Bonds.prepared("2030-03-02", "amortization=2028-01-15:25|2030-01-15:25");
        assertEquals(0.5, b.outstandingFraction(), 0);
        // remaining flows per 100 outstanding: 100 principal + 8 coupons of 3.5
        assertEquals(128.0, b.undiscountedTotal(), 1e-9);
    }

    @Test
    void settlementOnLeapDay() throws Exception {
        PreparedBond b = Bonds.prepared("2028-02-29", "day_count=ACT/ACT-ICMA", "yield_day_count=ACT/ACT-ICMA");
        // 2028-01-15 -> 2028-02-29 = 45 days of the 182-day period to 2028-07-15
        assertEquals(3.5 * 45 / 182, b.accrued(), 1e-9);
        assertEquals(0.068, BondPricer.fromDirtyPrice(b, BondPricer.fromYield(b, 0.068).dirtyPrice()).yield(), 1e-12);
    }
}
