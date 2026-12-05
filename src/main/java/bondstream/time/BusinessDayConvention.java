package bondstream.time;

/** How a date that falls on a non-business day is moved. */
public enum BusinessDayConvention {
    /** Keep the date as it is. */
    UNADJUSTED,
    /** Next business day. */
    FOLLOWING,
    /** Next business day, unless that crosses into the next month; then previous business day. */
    MODIFIED_FOLLOWING,
    /** Previous business day. */
    PRECEDING,
    /** Previous business day, unless that crosses into the previous month; then next business day. */
    MODIFIED_PRECEDING;

    public static BusinessDayConvention parse(String s) {
        String k = s.trim().toUpperCase().replace(' ', '_').replace('-', '_');
        return switch (k) {
            case "NONE", "U", "UNADJ", "UNADJUSTED" -> UNADJUSTED;
            case "F", "FOLLOWING" -> FOLLOWING;
            case "MF", "MODFOLLOWING", "MODIFIED_FOLLOWING" -> MODIFIED_FOLLOWING;
            case "P", "PRECEDING" -> PRECEDING;
            case "MP", "MODPRECEDING", "MODIFIED_PRECEDING" -> MODIFIED_PRECEDING;
            default -> throw new IllegalArgumentException("unknown business-day convention: " + s);
        };
    }
}
