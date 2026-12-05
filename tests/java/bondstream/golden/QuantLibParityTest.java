package bondstream.golden;

import bondstream.daycount.DayCount;
import bondstream.daycount.DayCounts;
import bondstream.io.Csv;
import bondstream.pricing.BondPricer;
import bondstream.pricing.PreparedBond;
import bondstream.pricing.Valuation;
import bondstream.support.Bonds;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Differential test against QuantLib 1.44 (tests/resources/golden, produced by tools/golden/generate_quantlib_golden.py).
 * 1,080 day-count cases and 600 randomly generated bonds: stubs, EOM, ex-coupon, holiday calendars, all supported
 * compounding conventions, yields from -1% to 45%.
 */
class QuantLibParityTest {
    static final double YF_TOL = 1e-14;
    static final double PRICE_TOL = 1e-7;   // per 100 face: cash flows are fixed-point (1e-9 per 100), QuantLib uses raw doubles
    static final double ACCRUED_TOL = 1e-9;  // accrued is exact rational, rounded to 1e-9 per 100 at most once
    static final double DUR_TOL = 1e-8;
    static final double YIELD_TOL = 1e-9;   // decimal (0.0000001%)

    static List<Csv.Row> rows(String name) throws Exception {
        try (Reader r = new InputStreamReader(Objects.requireNonNull(
                QuantLibParityTest.class.getResourceAsStream("/golden/" + name)), StandardCharsets.UTF_8)) {
            return Csv.read(r);
        }
    }

    @TestFactory
    List<DynamicTest> dayCountsMatchQuantLib() throws Exception {
        List<DynamicTest> out = new ArrayList<>();
        List<Csv.Row> rows = rows("daycount_cases.csv");
        assertTrue(rows.size() >= 1000);
        for (Csv.Row row : rows) {
            Map<String, String> f = row.fields();
            out.add(DynamicTest.dynamicTest(f.get("day_count") + " " + f.get("d1") + ".." + f.get("d2"), () -> {
                DayCount dc = DayCounts.of(f.get("day_count"));
                LocalDate d1 = LocalDate.parse(f.get("d1")), d2 = LocalDate.parse(f.get("d2"));
                LocalDate rs = f.get("ref_start").isEmpty() ? null : LocalDate.parse(f.get("ref_start"));
                LocalDate re = f.get("ref_end").isEmpty() ? null : LocalDate.parse(f.get("ref_end"));
                double expected = Double.parseDouble(f.get("ql_year_fraction"));
                assertEquals(expected, dc.fraction(d1, d2, rs, re).value(), YF_TOL);
            }));
        }
        return out;
    }

    @TestFactory
    List<DynamicTest> bondsMatchQuantLib() throws Exception {
        List<DynamicTest> out = new ArrayList<>();
        List<Csv.Row> rows = rows("bond_cases.csv");
        assertTrue(rows.size() >= 500);
        for (Csv.Row row : rows) {
            Map<String, String> f = row.fields();
            out.add(DynamicTest.dynamicTest(f.get("case"), () -> check(f)));
        }
        return out;
    }

    private static void check(Map<String, String> f) throws Exception {
        boolean zero = f.get("coupon_type").equals("ZERO");
        Map<String, String> m = Bonds.with(
                "id=" + f.get("case"),
                "coupon_type=" + f.get("coupon_type"),
                "coupon_pct=" + f.get("coupon_pct"),
                "issue_date=" + f.get("issue_date"),
                "maturity_date=" + f.get("maturity_date"),
                "day_count=" + f.get("day_count"),
                "accrual_bdc=" + f.get("accrual_bdc"),
                "payment_bdc=" + f.get("payment_bdc"),
                "redemption_bdc=" + f.get("payment_bdc"),
                "calendar=" + f.get("calendar"),
                "ex_coupon_days=" + f.get("ex_coupon_days"),
                "yield_compounding=" + f.get("yield_compounding"),
                "yield_frequency=" + f.get("yield_frequency"),
                "yield_day_count=" + f.get("day_count"));
        if (zero) m.remove("frequency"); else m.put("frequency", f.get("frequency"));
        if (!f.get("first_coupon_date").isEmpty()) m.put("first_coupon_date", f.get("first_coupon_date"));
        PreparedBond b = Bonds.prepared(m, f.get("settlement_date"));
        double y = Double.parseDouble(f.get("yield_pct")) / 100;
        Valuation v = BondPricer.fromYield(b, y);
        String id = f.get("case");
        assertEquals(Double.parseDouble(f.get("ql_accrued")), b.accrued(), ACCRUED_TOL, id + " accrued");
        assertEquals(Double.parseDouble(f.get("ql_dirty")), v.dirtyPrice(), PRICE_TOL, id + " dirty");
        assertEquals(Double.parseDouble(f.get("ql_clean")), v.cleanPrice(), PRICE_TOL, id + " clean");
        assertEquals(Double.parseDouble(f.get("ql_modified_duration")), v.modifiedDuration(), DUR_TOL, id + " mod dur");
        double qlConv = Double.parseDouble(f.get("ql_convexity"));
        assertEquals(qlConv, v.convexity(), DUR_TOL * Math.max(1, Math.abs(qlConv)), id + " convexity");
        Valuation solved = BondPricer.fromCleanPrice(b, Double.parseDouble(f.get("market_clean")));
        assertEquals(Double.parseDouble(f.get("ql_yield_from_market_pct")) / 100, solved.yield(), YIELD_TOL, id + " yield");
    }
}
