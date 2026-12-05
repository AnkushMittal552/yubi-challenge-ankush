package bondstream.io;

import java.math.BigDecimal;
import java.util.Locale;

/** Locale-independent, deterministic formatting of output values. */
public final class Fmt {
    private Fmt() {}

    public static String cell(Object v) {
        if (v == null) return "";
        if (v instanceof Double d) return num(d, 10);
        if (v instanceof Float f) return num(f, 10);
        if (v instanceof BigDecimal b) return b.stripTrailingZeros().toPlainString();
        return v.toString();
    }

    public static String num(double d, int decimals) {
        if (Double.isNaN(d)) return "";
        if (Double.isInfinite(d)) return d > 0 ? "inf" : "-inf";
        String s = String.format(Locale.ROOT, "%." + decimals + "f", d);
        if (s.indexOf('.') >= 0) {
            int end = s.length();
            while (end > 0 && s.charAt(end - 1) == '0') end--;
            if (end > 0 && s.charAt(end - 1) == '.') end--;
            s = s.substring(0, end);
        }
        return s.equals("-0") ? "0" : s;
    }

    public static double round(double d, int decimals) {
        if (!Double.isFinite(d)) return d;
        return new BigDecimal(Double.toString(d)).setScale(decimals, java.math.RoundingMode.HALF_EVEN).doubleValue();
    }
}
