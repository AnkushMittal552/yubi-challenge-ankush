package bondstream.support;

import bondstream.pricing.PreparedBond;
import bondstream.schedule.BondSchedule;
import bondstream.schedule.ScheduleBuilder;
import bondstream.termsheet.InvalidInputException;
import bondstream.termsheet.TermSheet;
import bondstream.termsheet.TermSheetFactory;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/** Test helper: builds term sheets from key=value pairs on top of a plain semi-annual 30/360 template. */
public final class Bonds {
    private Bonds() {}

    public static Map<String, String> custom() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("id", "T-BOND");
        m.put("preset", "CUSTOM");
        m.put("currency", "INR");
        m.put("face", "100");
        m.put("coupon_type", "FIXED");
        m.put("coupon_pct", "7");
        m.put("frequency", "2");
        m.put("issue_date", "2024-01-15");
        m.put("maturity_date", "2034-01-15");
        m.put("day_count", "30/360");
        m.put("accrual_bdc", "UNADJUSTED");
        m.put("payment_bdc", "FOLLOWING");
        m.put("redemption_bdc", "FOLLOWING");
        m.put("calendar", "NULL");
        m.put("eom", "false");
        m.put("ex_coupon_days", "0");
        m.put("settlement_lag", "0");
        m.put("yield_compounding", "COMPOUNDED");
        m.put("yield_frequency", "2");
        m.put("yield_day_count", "30/360");
        m.put("redemption_pct", "100");
        return m;
    }

    /** Applies "key=value" overrides to the template. */
    public static Map<String, String> with(String... kv) {
        Map<String, String> m = custom();
        for (String s : kv) {
            int i = s.indexOf('=');
            m.put(s.substring(0, i), s.substring(i + 1));
        }
        return m;
    }

    public static TermSheet sheet(Map<String, String> m) {
        try {
            return TermSheetFactory.fromFields(m);
        } catch (InvalidInputException e) {
            throw new AssertionError("term sheet rejected: " + e.getMessage(), e);
        }
    }

    public static BondSchedule schedule(Map<String, String> m) {
        try {
            return ScheduleBuilder.build(sheet(m));
        } catch (InvalidInputException e) {
            throw new AssertionError("schedule rejected: " + e.getMessage(), e);
        }
    }

    public static PreparedBond prepared(Map<String, String> m, String settle) {
        try {
            return PreparedBond.prepare(schedule(m), LocalDate.parse(settle));
        } catch (InvalidInputException e) {
            throw new AssertionError("prepare rejected: " + e.getMessage(), e);
        }
    }

    public static PreparedBond prepared(String settle, String... kv) {
        return prepared(with(kv), settle);
    }
}
