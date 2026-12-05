package bondstream.termsheet;

public enum CouponType {
    FIXED, ZERO, STEP, FLOATING;

    public static CouponType parse(String s) {
        return switch (s.trim().toUpperCase()) {
            case "FIXED", "FIX" -> FIXED;
            case "ZERO", "ZCB", "DISCOUNT" -> ZERO;
            case "STEP", "STEP_UP", "STEPUP" -> STEP;
            case "FLOATING", "FLOAT", "FRN", "FRB" -> FLOATING;
            default -> throw new IllegalArgumentException("unknown coupon type: " + s);
        };
    }
}
