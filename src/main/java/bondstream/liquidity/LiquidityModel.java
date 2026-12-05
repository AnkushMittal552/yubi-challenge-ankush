package bondstream.liquidity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Price elasticity of demand in the secondary bond market.
 *
 * A dealer quoting size Q has to move the price (yield) to find the other side. We model the
 * concession as a power law of size:
 *
 *     impact_bps(Q) = lambda * Q^beta          (Q in crores of face)
 *     ln impact = ln lambda + beta ln Q + e     (fitted by OLS on trades with positive impact)
 *
 * Inverting gives the quantity the market absorbs for a given price concession,
 * Q(c) = (c/lambda)^(1/beta), so the elasticity of quantity demanded with respect to the
 * price concession is  e_d = d ln Q / d ln c = 1/beta.  beta < 1 (concave impact) means demand
 * is elastic: a small extra concession clears a lot more size.
 *
 * Fit on the earliest 80% of trades by date and validated on the latest 20% (out of sample).
 */
public final class LiquidityModel {

    public record Fit(String segment, int nTrain, int nTest, int droppedNonPositive,
                      double lambdaBps, double beta, double seLnLambda, double seBeta,
                      double betaLo95, double betaHi95, double lambdaLo95, double lambdaHi95,
                      double r2, double oosMaeBps, double oosR2Log,
                      double demandElasticity, double elasticityLo95, double elasticityHi95) {

        public double impactBps(double sizeCr) {
            return sizeCr <= 0 ? 0 : lambdaBps * Math.pow(sizeCr, beta);
        }
    }

    private LiquidityModel() {}

    public static Fit fit(String segment, List<TradePrint> trades) {
        List<TradePrint> usable = new ArrayList<>();
        int dropped = 0;
        for (TradePrint t : trades) {
            if (t.sizeCr() > 0 && t.impactBps() > 0 && Double.isFinite(t.impactBps())) usable.add(t);
            else dropped++;
        }
        if (usable.size() < 10) throw new IllegalArgumentException("segment " + segment + ": need >= 10 usable trades, have " + usable.size());
        usable.sort(Comparator.comparing(TradePrint::date).thenComparing(TradePrint::tradeId));
        int nTrain = (int) Math.floor(usable.size() * 0.8);
        List<TradePrint> train = usable.subList(0, nTrain);
        List<TradePrint> test = usable.subList(nTrain, usable.size());

        int n = train.size();
        double sx = 0, sy = 0;
        double[] x = new double[n], y = new double[n];
        for (int i = 0; i < n; i++) {
            x[i] = Math.log(train.get(i).sizeCr());
            y[i] = Math.log(train.get(i).impactBps());
            sx += x[i];
            sy += y[i];
        }
        double mx = sx / n, my = sy / n;
        double sxx = 0, sxy = 0, syy = 0;
        for (int i = 0; i < n; i++) {
            sxx += (x[i] - mx) * (x[i] - mx);
            sxy += (x[i] - mx) * (y[i] - my);
            syy += (y[i] - my) * (y[i] - my);
        }
        if (sxx == 0) throw new IllegalArgumentException("segment " + segment + ": all trades have the same size");
        double beta = sxy / sxx;
        double alpha = my - beta * mx;
        double sse = 0;
        for (int i = 0; i < n; i++) {
            double r = y[i] - alpha - beta * x[i];
            sse += r * r;
        }
        double s2 = sse / (n - 2);
        double seBeta = Math.sqrt(s2 / sxx);
        double seAlpha = Math.sqrt(s2 * (1.0 / n + mx * mx / sxx));
        double tq = StudentT.critical(0.95, n - 2);
        double r2 = syy == 0 ? 1 : 1 - sse / syy;

        double mae = 0, ssTest = 0, ssResTest = 0, myTest = 0;
        for (TradePrint t : test) myTest += Math.log(t.impactBps());
        myTest /= Math.max(1, test.size());
        for (TradePrint t : test) {
            double pred = Math.exp(alpha) * Math.pow(t.sizeCr(), beta);
            mae += Math.abs(pred - t.impactBps());
            double ly = Math.log(t.impactBps());
            double lp = alpha + beta * Math.log(t.sizeCr());
            ssResTest += (ly - lp) * (ly - lp);
            ssTest += (ly - myTest) * (ly - myTest);
        }
        mae /= Math.max(1, test.size());
        double oosR2 = ssTest == 0 ? Double.NaN : 1 - ssResTest / ssTest;

        double bLo = beta - tq * seBeta, bHi = beta + tq * seBeta;
        double eLo = bHi > 0 ? 1 / bHi : Double.POSITIVE_INFINITY;
        double eHi = bLo > 0 ? 1 / bLo : Double.POSITIVE_INFINITY;
        return new Fit(segment, n, test.size(), dropped, Math.exp(alpha), beta, seAlpha, seBeta, bLo, bHi,
                Math.exp(alpha - tq * seAlpha), Math.exp(alpha + tq * seAlpha), r2, mae, oosR2,
                beta != 0 ? 1 / beta : Double.POSITIVE_INFINITY, eLo, eHi);
    }
}
