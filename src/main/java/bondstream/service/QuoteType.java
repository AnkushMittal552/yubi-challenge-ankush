package bondstream.service;

public enum QuoteType {
    CLEAN_PRICE, DIRTY_PRICE, YIELD, ZSPREAD_BPS, DM_BPS;

    public static QuoteType parse(String s) {
        return switch (s.trim().toUpperCase().replace(' ', '_').replace('-', '_')) {
            case "CLEAN", "CLEAN_PRICE", "PRICE" -> CLEAN_PRICE;
            case "DIRTY", "DIRTY_PRICE", "FULL_PRICE" -> DIRTY_PRICE;
            case "YIELD", "YTM", "YIELD_PCT" -> YIELD;
            case "ZSPREAD", "Z_SPREAD", "ZSPREAD_BPS", "Z_SPREAD_BPS" -> ZSPREAD_BPS;
            case "DM", "DM_BPS", "DISCOUNT_MARGIN" -> DM_BPS;
            default -> throw new IllegalArgumentException("unknown quote type: " + s);
        };
    }
}
