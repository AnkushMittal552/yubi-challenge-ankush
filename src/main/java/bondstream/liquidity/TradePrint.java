package bondstream.liquidity;

import java.time.LocalDate;

/**
 * One secondary-market trade.
 *
 * @param side           CLIENT_BUY (investor lifts the offer) or CLIENT_SELL (investor hits the bid)
 * @param sizeCr         face value traded, in crores (1 Cr = 10 million)
 * @param tradeYieldPct  yield the trade printed at
 * @param midYieldPct    contemporaneous mid yield (evaluated / screen mid)
 */
public record TradePrint(String tradeId, String bondId, LocalDate date, Side side, double sizeCr,
                         double tradeYieldPct, double midYieldPct) {
    public enum Side { CLIENT_BUY, CLIENT_SELL }

    /**
     * Price concession paid by the client in bps of yield: selling pushes the yield above mid,
     * buying pulls it below mid. Positive = the client paid for liquidity.
     */
    public double impactBps() {
        double d = (tradeYieldPct - midYieldPct) * 100;
        return side == Side.CLIENT_SELL ? d : -d;
    }
}
