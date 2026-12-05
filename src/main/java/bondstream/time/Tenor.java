package bondstream.time;

/** Tenor labels such as 3M, 1Y, 18M, 2W, 30D, converted to year lengths (ACT/365F basis). */
public record Tenor(String label, int amount, char unit) {

    public static Tenor parse(String s) {
        String t = s.trim().toUpperCase();
        if (t.length() < 2) throw new IllegalArgumentException("bad tenor: " + s);
        char u = t.charAt(t.length() - 1);
        int n;
        try {
            n = Integer.parseInt(t.substring(0, t.length() - 1));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("bad tenor: " + s, e);
        }
        if (n <= 0 || "DWMY".indexOf(u) < 0) throw new IllegalArgumentException("bad tenor: " + s);
        return new Tenor(t, n, u);
    }

    public double years() {
        return switch (unit) {
            case 'D' -> amount / 365.0;
            case 'W' -> amount * 7 / 365.0;
            case 'M' -> amount / 12.0;
            case 'Y' -> amount;
            default -> throw new IllegalStateException();
        };
    }

    public int months() {
        return switch (unit) {
            case 'M' -> amount;
            case 'Y' -> amount * 12;
            default -> throw new IllegalStateException("not a month tenor: " + label);
        };
    }
}
