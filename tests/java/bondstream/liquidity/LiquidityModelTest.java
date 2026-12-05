package bondstream.liquidity;

import bondstream.sim.SyntheticData;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LiquidityModelTest {
    @Test
    void studentTMatchesTables() {
        assertEquals(2.228, StudentT.critical(0.95, 10), 5e-4);
        assertEquals(1.960, StudentT.critical(0.95, 1e6), 5e-4);
        assertEquals(12.706, StudentT.critical(0.95, 1), 5e-3);
        assertEquals(0.5, StudentT.cdf(0, 7), 1e-15);
    }

    @Test
    void fitRecoversTheTrueImpactLawInsideItsConfidenceInterval() {
        List<TradePrint> t = SyntheticData.trades(List.of("A", "B", "C"), 1500, 11, 3.5, 0.65, 0.35, LocalDate.of(2026, 1, 1));
        LiquidityModel.Fit f = LiquidityModel.fit("CREDIT", t);
        assertTrue(f.betaLo95() < 0.65 && 0.65 < f.betaHi95(), f.toString());
        assertTrue(f.lambdaLo95() < 3.5 && 3.5 < f.lambdaHi95(), f.toString());
        assertEquals(1 / f.beta(), f.demandElasticity(), 1e-12);
        assertTrue(f.nTest() > 0 && f.nTrain() > 3 * f.nTest(), "80/20 split by time");
        assertEquals(f.lambdaBps() * Math.pow(25, f.beta()), f.impactBps(25), 1e-12);
        assertEquals(0, f.impactBps(0));
    }

    @Test
    void impactSignFollowsTradeSide() {
        TradePrint sell = new TradePrint("1", "A", LocalDate.of(2026, 1, 2), TradePrint.Side.CLIENT_SELL, 5, 7.05, 7.00);
        TradePrint buy = new TradePrint("2", "A", LocalDate.of(2026, 1, 2), TradePrint.Side.CLIENT_BUY, 5, 6.95, 7.00);
        assertEquals(5, sell.impactBps(), 1e-9);
        assertEquals(5, buy.impactBps(), 1e-9);
    }

    @Test
    void nonPositiveImpactsAreDroppedNotLogged() {
        List<TradePrint> t = new ArrayList<>(SyntheticData.trades(List.of("A"), 400, 3, 1, 0.5, 0.3, LocalDate.of(2026, 1, 1)));
        t.add(new TradePrint("X", "A", LocalDate.of(2026, 3, 1), TradePrint.Side.CLIENT_SELL, 5, 6.9, 7.0));
        LiquidityModel.Fit f = LiquidityModel.fit("S", t);
        assertTrue(f.droppedNonPositive() >= 1);
        assertTrue(Double.isFinite(f.beta()));
    }
}
