package bondstream.curve;

import bondstream.time.Tenor;

/**
 * A market quote used to build the curve.
 * ZERO_SIMPLE: money-market / T-bill yield, DF = 1/(1 + r T).
 * ZERO_CONT:   continuously-compounded zero rate.
 * PAR:         par yield of a bond paying r/f every 1/f years (coupons generated backward from T).
 */
public record CurveInstrument(String label, double tenorYears, Kind kind, double rate, int frequency) {
    public enum Kind { ZERO_SIMPLE, ZERO_CONT, PAR }

    public static CurveInstrument parse(String kind, String tenor, String ratePct, String frequency) {
        Kind k = switch (kind.trim().toUpperCase()) {
            case "TBILL", "DEPOSIT", "ZERO_SIMPLE", "MM" -> Kind.ZERO_SIMPLE;
            case "ZERO", "ZERO_CONT" -> Kind.ZERO_CONT;
            case "PAR", "BOND", "GSEC" -> Kind.PAR;
            default -> throw new IllegalArgumentException("unknown curve instrument kind " + kind);
        };
        Tenor t = Tenor.parse(tenor);
        double r = Double.parseDouble(ratePct) / 100.0;
        if (!Double.isFinite(r) || r < -0.05 || r > 0.5) throw new IllegalArgumentException("curve rate out of range: " + ratePct);
        int f = frequency == null || frequency.isBlank() ? 2 : Integer.parseInt(frequency.trim());
        if (k == Kind.PAR && (f < 1 || f > 12 || 12 % f != 0)) throw new IllegalArgumentException("bad frequency " + f);
        return new CurveInstrument(t.label(), t.years(), k, r, f);
    }
}
