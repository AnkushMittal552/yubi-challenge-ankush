package bondstream.curve;

import bondstream.pricing.PreparedBond;
import bondstream.schedule.BondSchedule;
import bondstream.schedule.CashFlowLine;
import bondstream.support.Bonds;
import bondstream.support.Fixtures;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CurveTest {
    final ZeroCurve curve = Fixtures.curve();

    @Test
    void bootstrapRepricesEveryInputInstrument() {
        for (CurveInstrument c : Fixtures.instruments()) {
            assertEquals(1.0, CurveBootstrapper.parBondPv(curve, c), 1e-13, c.label());
        }
    }

    @Test
    void discountFactorsArePositiveDecreasingAndStartAtOne() {
        assertEquals(1.0, curve.df(0), 0);
        double prev = 1;
        for (double t = 0.05; t < 40; t += 0.05) {
            double df = curve.df(t);
            assertTrue(df > 0 && df < prev, "t=" + t);
            prev = df;
        }
    }

    @Test
    void flatZeroExtrapolationBeyondLastNode() {
        double last = curve.time(curve.size() - 1);
        assertEquals(curve.zero(curve.size() - 1), curve.zeroRate(last + 10), 1e-15);
    }

    @Test
    void nodeUpdateIsCopyOnWrite() {
        ZeroCurve bumped = curve.withNode(3, curve.zero(3) + 0.001);
        assertNotSame(curve, bumped);
        assertEquals(curve.version() + 1, bumped.version());
        assertNotEquals(curve.zero(3), bumped.zero(3));
        assertEquals(curve.zero(4), bumped.zero(4));
    }

    @Test
    void instrumentParsingRejectsGarbage() {
        assertThrows(RuntimeException.class, () -> CurveInstrument.parse("PAR", "0M", "6", "2"));
        assertThrows(RuntimeException.class, () -> CurveInstrument.parse("SWAP", "2Y", "6", "2"));
        assertThrows(RuntimeException.class, () -> CurveInstrument.parse("PAR", "2Y", "NaN", "2"));
        assertThrows(RuntimeException.class, () -> CurveBootstrapper.bootstrap(Fixtures.CURVE_DATE,
                List.of(CurveInstrument.parse("PAR", "2Y", "6", "2"), CurveInstrument.parse("PAR", "2Y", "6.1", "2"))));
    }

    @Test
    void parYieldCurveInterpolatesInputs() {
        ParYieldCurve p = new ParYieldCurve(Fixtures.instruments());
        assertEquals(0.0645, p.yieldAt(10), 1e-12);
        assertTrue(p.yieldAt(12) > 0.0645 && p.yieldAt(12) < 0.066);
    }

    @Test
    void floatingRateNoteAtZeroSpreadPricesAtParOnResetDate() throws Exception {
        LocalDate d0 = Fixtures.CURVE_DATE;
        Map<String, String> m = Bonds.with("id=FRN", "coupon_type=FLOATING", "coupon_pct=0", "float_index=TBILL182",
                "float_spread_bps=0", "issue_date=" + d0, "maturity_date=" + d0.plusYears(5),
                "day_count=ACT/365F", "yield_day_count=ACT/365F", "current_fixing_pct=5");
        BondSchedule s0 = Bonds.schedule(m);
        CashFlowLine first = s0.lines().get(0);
        double tau = first.accrualFraction().value();
        double t1 = ChronoUnit.DAYS.between(d0, first.paymentDate()) / 365.0;
        double fwd = (1 / curve.df(t1) - 1) / tau * 100;
        m.put("current_fixing_pct", new java.math.BigDecimal(fwd).setScale(12, java.math.RoundingMode.HALF_EVEN).toPlainString());
        BondSchedule s = Bonds.schedule(m);
        FloatingRatePricer.Result r = FloatingRatePricer.priceFromMargin(s, curve, d0, 0);
        assertEquals(100.0, r.dirty(), 1e-7);
        // round trip: margin from the clean price
        FloatingRatePricer.Result r2 = FloatingRatePricer.priceFromMargin(s, curve, d0, 85);
        assertTrue(r2.dirty() < 100);
        assertEquals(85, FloatingRatePricer.marginFromCleanPrice(s, curve, d0, r2.clean()).discountMarginBps(), 1e-7);
    }

    @Test
    void zSpreadOfAPriceAboveTheCurveIsNegative() throws Exception {
        PreparedBond b = Bonds.prepared("2026-12-04", "issue_date=2026-01-15", "maturity_date=2031-01-15", "coupon_pct=6.2");
        double atCurve = CurvePricer.dirty(b, curve, 0);
        assertTrue(CurvePricer.zSpread(b, curve, atCurve + 1) < 0);
        assertTrue(CurvePricer.zSpread(b, curve, atCurve - 1) > 0);
        assertThrows(Exception.class, () -> CurvePricer.zSpread(b, curve, -1));
    }
}
