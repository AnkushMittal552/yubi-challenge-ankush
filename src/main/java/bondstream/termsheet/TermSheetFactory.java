package bondstream.termsheet;

import bondstream.daycount.DayCount;
import bondstream.daycount.DayCounts;
import bondstream.time.BusinessDayConvention;
import bondstream.time.CalendarRegistry;
import bondstream.time.HolidayCalendar;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns loosely-typed field maps (from CSV rows or JSON requests) into validated {@link TermSheet}s.
 * Never throws an unchecked exception for bad input: every problem becomes an {@link Issue}
 * and all of them are reported together in one {@link InvalidInputException}.
 */
public final class TermSheetFactory {

    public static final List<String> FIELDS = List.of(
            "id", "preset", "currency", "face", "coupon_type", "coupon_pct", "frequency",
            "issue_date", "maturity_date", "first_coupon_date", "day_count",
            "accrual_bdc", "payment_bdc", "redemption_bdc", "calendar", "eom",
            "ex_coupon_days", "settlement_lag", "yield_compounding", "yield_frequency", "yield_day_count",
            "redemption_pct", "steps", "amortization", "calls", "puts",
            "float_index", "float_spread_bps", "current_fixing_pct");

    private static final Set<Integer> FREQUENCIES = Set.of(1, 2, 3, 4, 6, 12);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal TWO_HUNDRED = BigDecimal.valueOf(200);

    private TermSheetFactory() {}

    public static TermSheet fromFields(Map<String, String> raw) throws InvalidInputException {
        Map<String, String> in = new LinkedHashMap<>();
        raw.forEach((k, v) -> {
            if (k != null && v != null && !v.isBlank()) in.put(k.trim().toLowerCase(), v.trim());
        });
        List<Issue> issues = new ArrayList<>();
        P p = new P(issues);

        String preset = in.getOrDefault("preset", "CUSTOM").toUpperCase();
        if (!MarketPresets.exists(preset)) {
            issues.add(new Issue("E_UNKNOWN_PRESET", "preset", preset + " (known: " + MarketPresets.names() + ")"));
            preset = "CUSTOM";
        }
        Map<String, String> f = MarketPresets.defaultsFor(preset);
        f.putAll(in);

        String id = f.get("id");
        if (id == null) issues.add(new Issue("E_MISSING", "id", "bond id is required"));
        else if (id.length() > 64 || !id.matches("[A-Za-z0-9._\\-/]+")) issues.add(new Issue("E_BAD_ID", "id", "id must be 1-64 chars of [A-Za-z0-9._-/]"));

        String currency = f.getOrDefault("currency", "XXX");
        BigDecimal face = p.decimal(f, "face", true);
        CouponType type = p.parse(f, "coupon_type", CouponType::parse, true);
        LocalDate issue = p.date(f, "issue_date", true);
        LocalDate maturity = p.date(f, "maturity_date", true);
        LocalDate firstCoupon = p.date(f, "first_coupon_date", false);
        Integer frequency = p.integer(f, "frequency", type != CouponType.ZERO);
        DayCount dc = p.parse(f, "day_count", DayCounts::of, true);
        BusinessDayConvention accrualBdc = p.parse(f, "accrual_bdc", BusinessDayConvention::parse, true);
        BusinessDayConvention paymentBdc = p.parse(f, "payment_bdc", BusinessDayConvention::parse, true);
        if (!f.containsKey("redemption_bdc") && f.containsKey("payment_bdc")) f.put("redemption_bdc", f.get("payment_bdc"));
        BusinessDayConvention redemptionBdc = p.parse(f, "redemption_bdc", BusinessDayConvention::parse, true);
        HolidayCalendar cal = p.parse(f, "calendar", CalendarRegistry::get, true);
        Boolean eom = p.bool(f, "eom");
        Integer exDays = p.integer(f, "ex_coupon_days", true);
        Integer lag = p.integer(f, "settlement_lag", true);
        Compounding comp = p.parse(f, "yield_compounding", Compounding::parse, true);
        BigDecimal redemption = p.decimal(f, "redemption_pct", true);
        BigDecimal coupon = p.decimal(f, "coupon_pct", type == CouponType.FIXED || type == CouponType.STEP);
        List<DatedValue> steps = p.list(f, "steps");
        List<DatedValue> amort = p.list(f, "amortization");
        List<DatedValue> calls = p.list(f, "calls");
        List<DatedValue> puts = p.list(f, "puts");

        if (type == CouponType.ZERO) {
            frequency = 0;
            coupon = BigDecimal.ZERO;
        }
        if (!f.containsKey("yield_frequency") && frequency != null) f.put("yield_frequency", String.valueOf(frequency == 0 ? 1 : frequency));
        Integer yieldFreq = p.integer(f, "yield_frequency", true);
        if (!f.containsKey("yield_day_count") && f.containsKey("day_count")) f.put("yield_day_count", f.get("day_count"));
        DayCount ydc = p.parse(f, "yield_day_count", DayCounts::of, true);

        FloatingSpec floating = null;
        if (type == CouponType.FLOATING) {
            BigDecimal spread = p.decimal(f, "float_spread_bps", true);
            BigDecimal fixing = p.decimal(f, "current_fixing_pct", true);
            floating = new FloatingSpec(f.getOrDefault("float_index", "INDEX"), spread, fixing);
            if (coupon == null) coupon = BigDecimal.ZERO;
            if (spread != null && spread.abs().compareTo(BigDecimal.valueOf(5000)) > 0)
                issues.add(new Issue("E_RANGE", "float_spread_bps", "spread beyond +/-5000 bps"));
            if (fixing != null && (fixing.compareTo(BigDecimal.valueOf(-10)) < 0 || fixing.compareTo(HUNDRED) >= 0))
                issues.add(new Issue("E_RANGE", "current_fixing_pct", "fixing outside [-10, 100)"));
        }

        // ---- semantic validation ----
        if (face != null && face.signum() <= 0) issues.add(new Issue("E_RANGE", "face", "face must be > 0"));
        if (coupon != null && (coupon.signum() < 0 || coupon.compareTo(HUNDRED) >= 0))
            issues.add(new Issue("E_RANGE", "coupon_pct", "coupon must be in [0, 100)"));
        if (frequency != null && type != CouponType.ZERO && !FREQUENCIES.contains(frequency))
            issues.add(new Issue("E_RANGE", "frequency", "frequency must be one of [1, 2, 3, 4, 6, 12]"));
        if (yieldFreq != null && !FREQUENCIES.contains(yieldFreq))
            issues.add(new Issue("E_RANGE", "yield_frequency", "yield frequency must be one of [1, 2, 3, 4, 6, 12]"));
        if (redemption != null && (redemption.signum() <= 0 || redemption.compareTo(TWO_HUNDRED) > 0))
            issues.add(new Issue("E_RANGE", "redemption_pct", "redemption must be in (0, 200]"));
        if (exDays != null && (exDays < 0 || exDays > 60))
            issues.add(new Issue("E_RANGE", "ex_coupon_days", "ex-coupon days must be in [0, 60]"));
        if (lag != null && (lag < 0 || lag > 10))
            issues.add(new Issue("E_RANGE", "settlement_lag", "settlement lag must be in [0, 10]"));
        if (issue != null && maturity != null) {
            if (!maturity.isAfter(issue)) issues.add(new Issue("E_DATES", "maturity_date", "maturity must be after issue"));
            else if (ChronoUnit.YEARS.between(issue, maturity) > 100) issues.add(new Issue("E_DATES", "maturity_date", "tenor above 100 years"));
            if (firstCoupon != null && (!firstCoupon.isAfter(issue) || firstCoupon.isAfter(maturity)))
                issues.add(new Issue("E_DATES", "first_coupon_date", "first coupon must be in (issue, maturity]"));
            if (frequency != null && frequency > 0 && exDays != null && exDays >= 365 / frequency)
                issues.add(new Issue("E_RANGE", "ex_coupon_days", "ex-coupon period longer than a coupon period"));
            checkDated(issues, "amortization", amort, issue, maturity, BigDecimal.ZERO, HUNDRED, false);
            checkDated(issues, "calls", calls, issue, maturity, BigDecimal.ZERO, TWO_HUNDRED, false);
            checkDated(issues, "puts", puts, issue, maturity, BigDecimal.ZERO, TWO_HUNDRED, false);
            checkDated(issues, "steps", steps, issue.minusDays(1), maturity, BigDecimal.ONE.negate(), HUNDRED, true);
            BigDecimal amortSum = amort.stream().map(DatedValue::value).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (amortSum.compareTo(HUNDRED) > 0) issues.add(new Issue("E_AMORT_SUM", "amortization", "repayments exceed 100% of face"));
        }
        if (type == CouponType.STEP && steps.isEmpty())
            issues.add(new Issue("E_MISSING", "steps", "STEP coupon needs a steps schedule"));
        if (type == CouponType.ZERO && (!calls.isEmpty() || !amort.isEmpty()))
            issues.add(new Issue("E_UNSUPPORTED", "coupon_type", "calls/amortization on zero-coupon bonds are not supported"));
        if (type == CouponType.FLOATING && (!calls.isEmpty() || !puts.isEmpty()))
            issues.add(new Issue("E_UNSUPPORTED", "coupon_type", "embedded options on floating-rate notes are not supported"));
        if (!issues.isEmpty()) throw new InvalidInputException(issues);

        return new TermSheet(id, preset, currency, face, type, coupon, frequency, issue, maturity, firstCoupon,
                dc, accrualBdc, paymentBdc, redemptionBdc, cal, eom != null && eom, exDays, lag,
                comp, yieldFreq, ydc, redemption, steps, amort, calls, puts, floating);
    }

    private static void checkDated(List<Issue> issues, String field, List<DatedValue> list, LocalDate after, LocalDate notAfter,
                                   BigDecimal lowExclusive, BigDecimal highInclusive, boolean lowInclusive) {
        LocalDate prev = null;
        for (DatedValue d : list) {
            if (!d.date().isAfter(after) || d.date().isAfter(notAfter))
                issues.add(new Issue("E_DATES", field, d.date() + " outside the bond's life"));
            int cmp = d.value().compareTo(lowExclusive);
            if ((lowInclusive ? cmp < 0 : cmp <= 0) || d.value().compareTo(highInclusive) > 0)
                issues.add(new Issue("E_RANGE", field, d.value().toPlainString() + " out of range"));
            if (prev != null && prev.equals(d.date())) issues.add(new Issue("E_DUPLICATE", field, "duplicate date " + prev));
            prev = d.date();
        }
    }

    /** Small parsing helper that records issues instead of throwing. */
    private record P(List<Issue> issues) {
        interface Parser<T> { T parse(String s); }

        <T> T parse(Map<String, String> f, String key, Parser<T> parser, boolean required) {
            String v = f.get(key);
            if (v == null) {
                if (required) issues.add(new Issue("E_MISSING", key, key + " is required"));
                return null;
            }
            try {
                return parser.parse(v);
            } catch (RuntimeException e) {
                issues.add(new Issue("E_PARSE", key, e.getMessage() == null ? "cannot parse '" + v + "'" : e.getMessage()));
                return null;
            }
        }

        BigDecimal decimal(Map<String, String> f, String key, boolean required) {
            return parse(f, key, s -> {
                BigDecimal b;
                try {
                    b = new BigDecimal(s);
                } catch (NumberFormatException e) {
                    throw new NumberFormatException("not a decimal number: '" + s + "'");
                }
                if (b.precision() - b.scale() > 15) throw new NumberFormatException(key + " is unreasonably large: " + s);
                return b;
            }, required);
        }

        Integer integer(Map<String, String> f, String key, boolean required) {
            return parse(f, key, s -> {
                try {
                    return Integer.valueOf(s);
                } catch (NumberFormatException e) {
                    throw new NumberFormatException("not an integer: '" + s + "'");
                }
            }, required);
        }

        LocalDate date(Map<String, String> f, String key, boolean required) {
            return parse(f, key, s -> {
                try {
                    return LocalDate.parse(s);
                } catch (DateTimeParseException e) {
                    throw new IllegalArgumentException("bad ISO date '" + s + "'");
                }
            }, required);
        }

        Boolean bool(Map<String, String> f, String key) {
            return parse(f, key, s -> switch (s.toLowerCase()) {
                case "true", "yes", "y", "1" -> true;
                case "false", "no", "n", "0" -> false;
                default -> throw new IllegalArgumentException("bad boolean '" + s + "'");
            }, false);
        }

        List<DatedValue> list(Map<String, String> f, String key) {
            List<DatedValue> l = parse(f, key, DatedValue::parseList, false);
            return l == null ? List.of() : l;
        }
    }
}
