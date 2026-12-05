package bondstream.termsheet;

/** How a yield turns into a discount factor DF(t). */
public enum Compounding {
    /** DF = 1 / (1 + y t). Money-market / T-bill yield. */
    SIMPLE,
    /** DF = (1 + y/f)^(-f t). Street / ISMA yield; f = 1 gives the annual effective (XIRR-style) yield. */
    COMPOUNDED,
    /** DF = exp(-y t). */
    CONTINUOUS,
    /** Simple for t at or below one coupon period, compounded beyond (bond in its final period). */
    SIMPLE_THEN_COMPOUNDED;

    public static Compounding parse(String s) {
        return switch (s.trim().toUpperCase().replace('-', '_').replace(' ', '_')) {
            case "SIMPLE", "MONEY_MARKET" -> SIMPLE;
            case "COMPOUNDED", "PERIODIC", "STREET", "ISMA" -> COMPOUNDED;
            case "CONTINUOUS", "CONT" -> CONTINUOUS;
            case "SIMPLE_THEN_COMPOUNDED", "SIMPLETHENCOMPOUNDED" -> SIMPLE_THEN_COMPOUNDED;
            default -> throw new IllegalArgumentException("unknown compounding: " + s);
        };
    }
}
