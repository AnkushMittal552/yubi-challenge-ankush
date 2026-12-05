package bondstream.termsheet;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** A (date, value) pair used for step-up rates, amortization, call and put schedules. */
public record DatedValue(LocalDate date, BigDecimal value) {

    /** Parses "2027-06-30:101.5|2028-06-30:100" into a date-sorted list. Blank gives an empty list. */
    public static List<DatedValue> parseList(String s) {
        List<DatedValue> out = new ArrayList<>();
        if (s == null || s.isBlank()) return out;
        for (String part : s.split("[|;]")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            int c = p.lastIndexOf(':');
            if (c <= 0) throw new IllegalArgumentException("expected date:value but got '" + p + "'");
            out.add(new DatedValue(LocalDate.parse(p.substring(0, c).trim()), new BigDecimal(p.substring(c + 1).trim())));
        }
        out.sort(Comparator.comparing(DatedValue::date));
        return out;
    }

    public static String format(List<DatedValue> list) {
        StringBuilder sb = new StringBuilder();
        for (DatedValue d : list) {
            if (sb.length() > 0) sb.append('|');
            sb.append(d.date).append(':').append(d.value.toPlainString());
        }
        return sb.toString();
    }
}
