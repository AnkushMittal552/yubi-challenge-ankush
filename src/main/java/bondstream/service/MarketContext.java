package bondstream.service;

import bondstream.curve.ParYieldCurve;
import bondstream.curve.ZeroCurve;
import bondstream.liquidity.LiquidityModel;
import bondstream.termsheet.TermSheet;

import java.time.LocalDate;
import java.util.Map;

/**
 * Everything market-dependent that analytics may use. Curve, benchmark curve and liquidity
 * models are optional: analytics that need a missing piece are simply left out of the output.
 * The curve is single-currency: curve analytics (Z/G-spread, key rates) apply only to bonds in
 * {@link #curveCurrency()}; pricing a USD bond off an INR curve would be meaningless.
 */
public record MarketContext(LocalDate valuationDate, ZeroCurve curve, ParYieldCurve benchmark, String curveCurrency,
                            Map<String, LiquidityModel.Fit> liquidityBySegment) {

    /** The curve if it applies to this bond's currency, else null. */
    public ZeroCurve curveFor(TermSheet ts) {
        return curve != null && ts.currency().equalsIgnoreCase(curveCurrency) ? curve : null;
    }

    public ParYieldCurve benchmarkFor(TermSheet ts) {
        return benchmark != null && ts.currency().equalsIgnoreCase(curveCurrency) ? benchmark : null;
    }

    /** Liquidity segment of a preset: sovereign-like paper vs credit. */
    public static String segmentOf(String preset) {
        return switch (preset) {
            case "IN_GSEC", "IN_SDL", "IN_TBILL", "US_TREASURY", "UK_GILT" -> "SOVEREIGN";
            default -> "CREDIT";
        };
    }
}
