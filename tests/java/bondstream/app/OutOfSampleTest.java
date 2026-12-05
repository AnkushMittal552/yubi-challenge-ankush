package bondstream.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** A data directory the engine has never seen, with its own holiday calendar and preset-free term sheet. */
class OutOfSampleTest {
    @Test
    void unseenDirectoryWithUserCalendarIsPriced(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("market.properties"), "valuation_date=2031-05-02\ncurve_currency=USD\n");
        Files.createDirectories(dir.resolve("calendars"));
        Files.writeString(dir.resolve("calendars").resolve("MARS_EXCHANGE.txt"), "weekend=FRI,SAT\n2031-05-04\n2031-11-10\n");
        Files.writeString(dir.resolve("termsheets.csv"), String.join("\n",
                "id,preset,currency,face,coupon_type,coupon_pct,frequency,issue_date,maturity_date,day_count,accrual_bdc,payment_bdc,redemption_bdc,calendar,eom,ex_coupon_days,settlement_lag,yield_compounding,yield_frequency,yield_day_count,redemption_pct",
                "OOS-1,CUSTOM,USD,250,FIXED,11.375,4,2029-11-10,2039-11-10,ACT/ACT-ICMA,MODIFIED_FOLLOWING,FOLLOWING,FOLLOWING,MARS_EXCHANGE,false,10,3,COMPOUNDED,4,ACT/ACT-ICMA,101.5",
                ""));
        Files.writeString(dir.resolve("quotes.csv"), "bond_id,settlement_date,quote_type,quote\nOOS-1,,CLEAN_PRICE,93.125\nOOS-1,2031-05-06,YIELD,13.2\n");
        Files.writeString(dir.resolve("curve.csv"), "kind,tenor,rate_pct,frequency\nZERO,1Y,4.1,\nPAR,5Y,4.4,2\nPAR,10Y,4.6,2\n");
        DataSet d = DataSet.load(dir);
        assertTrue(d.rejections.isEmpty(), d.rejections.toString());
        Path out = dir.resolve("out");
        int exit = new Pipeline(new Pipeline.Options(dir, out, 2, true, java.util.Map.of()), new java.io.PrintStream(java.io.OutputStream.nullOutputStream())).run();
        assertEquals(0, exit);
        String v = Files.readString(out.resolve("valuations.csv"));
        assertEquals(3, v.lines().count(), v);
        // T+3 on a Fri/Sat-weekend calendar from Fri 2031-05-02: Sun 4 May is a holiday -> Mon 5, Tue 6, Wed 7
        assertTrue(v.contains("2031-05-07"), v);
    }
}
