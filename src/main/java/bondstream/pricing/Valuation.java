package bondstream.pricing;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Result of pricing one bond at one settlement date. Prices are per 100 outstanding face.
 *
 * @param modifiedDuration -(1/P) dP/dy
 * @param convexity        (1/P) d2P/dy2
 * @param dv01             price change per 100 for a 1 bp fall in yield (positive for plain bonds)
 * @param priceElasticity  (dP/P) / (dy/y) = -ModDur * y : % price change per 1% relative change in yield
 */
public record Valuation(
        String bondId,
        LocalDate settlement,
        double cleanPrice,
        double dirtyPrice,
        BigDecimal accrued,
        double yield,
        double macaulayDuration,
        double modifiedDuration,
        double convexity,
        double dv01,
        double priceElasticity,
        boolean exCoupon,
        double outstandingFraction,
        int solverIterations) {}
