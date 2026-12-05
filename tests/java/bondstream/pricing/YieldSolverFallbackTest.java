package bondstream.pricing;

import bondstream.support.Bonds;
import bondstream.termsheet.InvalidInputException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The Brent fallback is the convergence guarantee, but Halley converges on every realistic input, so the end-to-end
 * tests never reach it. These tests drive it directly over the whole domain and compare it with Halley.
 */
class YieldSolverFallbackTest {

    @ParameterizedTest
    @CsvSource({
            "2026-03-02, COMPOUNDED, -0.015", "2026-03-02, COMPOUNDED, 0.0", "2026-03-02, COMPOUNDED, 0.07",
            "2026-03-02, COMPOUNDED, 0.45", "2026-03-02, COMPOUNDED, 3.0", "2033-11-01, SIMPLE, 0.068",
            "2030-05-20, CONTINUOUS, -0.2", "2030-05-20, CONTINUOUS, 1.2", "2026-03-02, SIMPLE_THEN_COMPOUNDED, 0.09"})
    void brentRecoversTheYieldEverywhere(String settle, String comp, double y) throws Exception {
        PreparedBond b = Bonds.prepared(settle, "yield_compounding=" + comp);
        double dirty = YieldMath.price(b, y);
        double lo = b.basis().lowerBound(b.maxYieldTime());
        YieldSolver.Result r = YieldSolver.brent(b, dirty, lo, Double.NaN, 1e4, Double.NaN, 0);
        assertTrue(r.usedBrent());
        assertEquals(y, r.yield(), 1e-10 * Math.max(1, Math.abs(y)));
        assertEquals(YieldSolver.solve(b, dirty).yield(), r.yield(), 1e-10 * Math.max(1, Math.abs(y)), "Halley and Brent agree");
        assertTrue(r.iterations() < 200);
    }

    @Test
    void brentAcceptsAPartiallyKnownBracket() throws Exception {
        PreparedBond b = Bonds.prepared("2026-03-02");
        double dirty = YieldMath.price(b, 0.0712);
        double flo = YieldMath.price(b, 0.0) - dirty, fhi = YieldMath.price(b, 0.5) - dirty;
        assertEquals(0.0712, YieldSolver.brent(b, dirty, 0.0, flo, 0.5, fhi, 3).yield(), 1e-12);
        assertEquals(0.0712, YieldSolver.brent(b, dirty, 0.0, flo, 0.5, Double.NaN, 3).yield(), 1e-12);
        assertEquals(0.0712, YieldSolver.brent(b, dirty, 0.0, Double.NaN, 0.5, fhi, 3).yield(), 1e-12);
    }

    @Test
    void brentRejectsPricesOutsideTheBracket() {
        PreparedBond b = Bonds.prepared("2026-03-02");
        double lo = 0.0, hi = 0.5;
        double above = YieldMath.price(b, lo) + 1, below = YieldMath.price(b, hi) - 1;
        assertEquals("E_NO_YIELD_SOLUTION", assertThrows(InvalidInputException.class,
                () -> YieldSolver.brent(b, above, lo, Double.NaN, hi, Double.NaN, 0)).primaryCode());
        assertEquals("E_NO_YIELD_SOLUTION", assertThrows(InvalidInputException.class,
                () -> YieldSolver.brent(b, below, lo, Double.NaN, hi, Double.NaN, 0)).primaryCode());
    }

    @Test
    void solverRejectsNonPositiveAndNonFinitePrices() {
        PreparedBond b = Bonds.prepared("2026-03-02");
        for (double p : new double[]{0, -1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertEquals("E_NO_YIELD_SOLUTION", assertThrows(InvalidInputException.class, () -> YieldSolver.solve(b, p)).primaryCode());
        }
    }

    @Test
    void solverHitsBothToleranceExitsAndStaysInsideTheDomain() throws Exception {
        PreparedBond b = Bonds.prepared("2026-03-02");
        double lo = b.basis().lowerBound(b.maxYieldTime());
        for (double y = -1.5; y <= 8; y += 0.37) {
            double dirty = YieldMath.price(b, y);
            YieldSolver.Result r = YieldSolver.solve(b, dirty);
            assertTrue(r.yield() > lo);
            assertEquals(dirty, YieldMath.price(b, r.yield()), 1e-9 * dirty, "y=" + y);
        }
    }

    @Test
    void initialGuessIsBoundedAndSensible() {
        PreparedBond b = Bonds.prepared("2026-03-02");
        double atPar = YieldSolver.initialGuess(b, 100 + b.accrued());
        assertEquals(0.07, atPar, 0.01, "pull-to-par guess near the coupon at par");
        // the (R - P)/T term explodes only when T is small: a bond ~0.2y from maturity hits both clamps
        PreparedBond shortBond = Bonds.prepared("2033-11-01");
        assertEquals(5.0, YieldSolver.initialGuess(shortBond, 1e-9), 0, "clamped above");
        assertEquals(-0.5, YieldSolver.initialGuess(shortBond, 1e9), 0, "clamped below");
    }
}
