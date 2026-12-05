package bondstream.support;

import bondstream.curve.CurveBootstrapper;
import bondstream.curve.CurveInstrument;
import bondstream.curve.ZeroCurve;

import java.time.LocalDate;
import java.util.List;

/** Shared market fixtures: an upward-sloping INR-style curve. */
public final class Fixtures {
    private Fixtures() {}

    public static final LocalDate CURVE_DATE = LocalDate.of(2026, 12, 4);

    public static List<CurveInstrument> instruments() {
        return List.of(
                CurveInstrument.parse("TBILL", "3M", "5.45", ""),
                CurveInstrument.parse("TBILL", "6M", "5.55", ""),
                CurveInstrument.parse("TBILL", "1Y", "5.65", ""),
                CurveInstrument.parse("PAR", "2Y", "5.85", "2"),
                CurveInstrument.parse("PAR", "3Y", "6.00", "2"),
                CurveInstrument.parse("PAR", "5Y", "6.20", "2"),
                CurveInstrument.parse("PAR", "7Y", "6.35", "2"),
                CurveInstrument.parse("PAR", "10Y", "6.45", "2"),
                CurveInstrument.parse("PAR", "15Y", "6.60", "2"),
                CurveInstrument.parse("PAR", "20Y", "6.70", "2"),
                CurveInstrument.parse("PAR", "30Y", "6.80", "2"));
    }

    public static ZeroCurve curve() {
        try {
            return CurveBootstrapper.bootstrap(CURVE_DATE, instruments());
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

}
