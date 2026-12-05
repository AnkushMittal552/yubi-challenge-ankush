package bondstream.daycount;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Registry of day-count conventions with common aliases. Lookup ignores case and spaces. */
public final class DayCounts {
    public static final DayCount THIRTY_360 = new Thirty360Bond();
    public static final DayCount THIRTY_E_360 = new Thirty360European();
    public static final DayCount ACT_360 = new ActualFixed(360, "ACT/360");
    public static final DayCount ACT_365F = new ActualFixed(365, "ACT/365F");
    public static final DayCount ACT_364 = new ActualFixed(364, "ACT/364");
    public static final DayCount NL_365 = new NoLeap365();
    public static final DayCount ACT_ACT_ICMA = new ActActIcma();
    public static final DayCount ACT_ACT_ISDA = new ActActIsda();
    public static final DayCount ACT_ACT_AFB = new ActActAfb();

    private static final Map<String, DayCount> BY_KEY = new LinkedHashMap<>();
    private static final Set<String> CODES = new TreeSet<>();

    static {
        register(THIRTY_360, "30/360 BOND", "BOND BASIS", "30/360 BOND BASIS", "30/360 ISDA BOND");
        register(THIRTY_E_360, "30E/360 EUROBOND", "EUROBOND", "30/360 EUROPEAN");
        register(ACT_360, "ACTUAL/360", "A/360");
        register(ACT_365F, "ACT/365", "ACTUAL/365 FIXED", "A/365F", "ACT/365 FIXED");
        register(ACT_364, "ACTUAL/364", "A/364");
        register(NL_365, "ACT/365 NOLEAP", "NOLEAP/365");
        register(ACT_ACT_ICMA, "ACT/ACT ICMA", "ACT/ACT ISMA", "ACT/ACT-ISMA", "ACTUAL/ACTUAL ICMA", "ISMA-99");
        register(ACT_ACT_ISDA, "ACT/ACT ISDA", "ACT/ACT", "ACTUAL/ACTUAL ISDA", "ACT/ACT HISTORICAL");
        register(ACT_ACT_AFB, "ACT/ACT AFB", "ACTUAL/ACTUAL AFB", "ACT/ACT EURO", "SEBI");
    }

    private DayCounts() {}

    public static void register(DayCount dc, String... aliases) {
        BY_KEY.put(key(dc.code()), dc);
        for (String a : aliases) BY_KEY.put(key(a), dc);
        CODES.add(dc.code());
    }

    public static boolean isKnown(String name) { return name != null && BY_KEY.containsKey(key(name)); }

    public static DayCount of(String name) {
        DayCount dc = BY_KEY.get(key(name));
        if (dc == null) throw new IllegalArgumentException("unknown day count: " + name + " (known: " + CODES + ")");
        return dc;
    }

    public static Set<String> codes() { return Collections.unmodifiableSet(CODES); }

    private static String key(String s) {
        return s.trim().toUpperCase().replaceAll("[\\s_]+", "").replace("ACTUAL", "ACT");
    }
}
