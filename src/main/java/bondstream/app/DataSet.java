package bondstream.app;

import bondstream.curve.CurveBootstrapper;
import bondstream.curve.CurveInstrument;
import bondstream.curve.ParYieldCurve;
import bondstream.curve.ZeroCurve;
import bondstream.io.Csv;
import bondstream.liquidity.TradePrint;
import bondstream.marketdata.Tick;
import bondstream.schedule.BondSchedule;
import bondstream.schedule.ScheduleBuilder;
import bondstream.service.QuoteType;
import bondstream.termsheet.InvalidInputException;
import bondstream.termsheet.Issue;
import bondstream.termsheet.TermSheet;
import bondstream.termsheet.TermSheetFactory;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Loads an input directory. Only termsheets.csv, quotes.csv and market.properties are required;
 * curve.csv, ticks.csv and trades.csv switch on the analytics that need them.
 * Every bad row becomes a rejection with a reason code; loading never aborts on bad data.
 */
public final class DataSet {

    public record Rejection(String source, int line, String id, String code, String field, String message) {
        public Map<String, Object> toRow() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("source", source);
            m.put("line", line);
            m.put("id", id);
            m.put("code", code);
            m.put("field", field);
            m.put("message", message);
            return m;
        }
    }

    public record QuoteRow(int line, String bondId, LocalDate settlement, QuoteType type, double quote) {}

    public final Path dir;
    public final Properties props = new Properties();
    public LocalDate valuationDate;
    public String curveCurrency;
    public final Map<String, BondSchedule> schedules = new LinkedHashMap<>();
    public final List<QuoteRow> quotes = new ArrayList<>();
    public final List<CurveInstrument> curveInstruments = new ArrayList<>();
    public ZeroCurve curve;
    public ParYieldCurve benchmark;
    public final List<Tick> ticks = new ArrayList<>();
    public final List<TradePrint> trades = new ArrayList<>();
    public final List<Rejection> rejections = new ArrayList<>();
    public int termSheetRows;

    private DataSet(Path dir) { this.dir = dir; }

    public static DataSet load(Path dir) throws IOException {
        DataSet d = new DataSet(dir);
        Path mp = dir.resolve("market.properties");
        if (Files.exists(mp)) {
            try (Reader r = Files.newBufferedReader(mp, StandardCharsets.UTF_8)) {
                d.props.load(r);
            }
        }
        String vd = d.props.getProperty("valuation_date");
        if (vd == null) throw new IOException("market.properties must define valuation_date (ISO yyyy-mm-dd) in " + dir);
        d.valuationDate = LocalDate.parse(vd.trim());
        d.curveCurrency = d.props.getProperty("curve_currency", "INR").trim().toUpperCase();
        Path calendars = dir.resolve("calendars");
        if (Files.isDirectory(calendars)) {
            bondstream.time.CalendarRegistry.loadDirectory(calendars); // user calendars: <data>/calendars/NAME.txt
        }

        d.loadTermSheets(require(dir, "termsheets.csv"));
        Path curve = dir.resolve("curve.csv");
        if (Files.exists(curve)) d.loadCurve(curve);
        d.loadQuotes(require(dir, "quotes.csv"));
        Path ticks = dir.resolve("ticks.csv");
        if (Files.exists(ticks)) d.loadTicks(ticks);
        Path trades = dir.resolve("trades.csv");
        if (Files.exists(trades)) d.loadTrades(trades);
        return d;
    }

    private static Path require(Path dir, String name) throws IOException {
        Path p = dir.resolve(name);
        if (!Files.exists(p)) throw new IOException("missing required input file " + p);
        return p;
    }

    private void loadTermSheets(Path p) throws IOException {
        for (Csv.Row row : Csv.read(p)) {
            termSheetRows++;
            String id = row.fields().getOrDefault("id", "");
            if (row.fields().containsKey("__extra__")) {
                rejections.add(new Rejection("termsheets.csv", row.line(), id, "E_PARSE", "row", "more cells than header columns"));
                continue;
            }
            try {
                TermSheet ts = TermSheetFactory.fromFields(row.fields());
                if (schedules.containsKey(ts.id())) {
                    rejections.add(new Rejection("termsheets.csv", row.line(), id, "E_DUPLICATE_ID", "id", "bond id already defined"));
                    continue;
                }
                schedules.put(ts.id(), ScheduleBuilder.build(ts));
            } catch (InvalidInputException e) {
                for (Issue i : e.issues()) {
                    rejections.add(new Rejection("termsheets.csv", row.line(), id, i.code(), i.field(), i.message()));
                }
            } catch (RuntimeException e) {
                rejections.add(new Rejection("termsheets.csv", row.line(), id, "E_INTERNAL", "row", String.valueOf(e)));
            }
        }
    }

    private void loadCurve(Path p) throws IOException {
        for (Csv.Row row : Csv.read(p)) {
            Map<String, String> f = row.fields();
            try {
                curveInstruments.add(CurveInstrument.parse(f.getOrDefault("kind", ""), f.getOrDefault("tenor", ""),
                        f.getOrDefault("rate_pct", ""), f.get("frequency")));
            } catch (RuntimeException e) {
                rejections.add(new Rejection("curve.csv", row.line(), f.getOrDefault("tenor", ""), "E_PARSE", "row", String.valueOf(e.getMessage())));
            }
        }
        if (curveInstruments.isEmpty()) return;
        try {
            curve = CurveBootstrapper.bootstrap(valuationDate, curveInstruments);
            List<CurveInstrument> pars = curveInstruments.stream().filter(c -> c.kind() == CurveInstrument.Kind.PAR).toList();
            benchmark = new ParYieldCurve(pars.isEmpty() ? curveInstruments : pars);
        } catch (RuntimeException e) {
            rejections.add(new Rejection("curve.csv", 0, "", "E_CURVE", "curve", String.valueOf(e.getMessage())));
        }
    }

    private void loadQuotes(Path p) throws IOException {
        for (Csv.Row row : Csv.read(p)) {
            Map<String, String> f = row.fields();
            String id = f.getOrDefault("bond_id", "");
            try {
                String sd = f.getOrDefault("settlement_date", "");
                LocalDate settle = sd.isBlank() ? null : LocalDate.parse(sd);
                QuoteType t = QuoteType.parse(f.getOrDefault("quote_type", ""));
                String qs = f.getOrDefault("quote", "").trim();
                double q;
                try {
                    q = Double.parseDouble(qs);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("quote is not a number: '" + qs + "'");
                }
                quotes.add(new QuoteRow(row.line(), id, settle, t, q));
            } catch (RuntimeException e) {
                rejections.add(new Rejection("quotes.csv", row.line(), id, "E_PARSE", "row", String.valueOf(e.getMessage())));
            }
        }
    }

    private void loadTicks(Path p) throws IOException {
        for (Csv.Row row : Csv.read(p)) {
            Map<String, String> f = row.fields();
            try {
                String ty = f.getOrDefault("type", "").trim().toUpperCase();
                Tick.Type type;
                try {
                    type = Tick.Type.valueOf(ty);
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("unknown tick type '" + ty + "' (expected CURVE or QUOTE)");
                }
                ticks.add(new Tick(Long.parseLong(f.get("seq")), Long.parseLong(f.get("ts_millis")), f.getOrDefault("source", "FEED"),
                        type, f.getOrDefault("key", ""), num(f.get("bid")), num(f.get("ask")), num(f.get("value"))));
            } catch (RuntimeException e) {
                rejections.add(new Rejection("ticks.csv", row.line(), f.getOrDefault("key", ""), "E_PARSE", "row", String.valueOf(e.getMessage())));
            }
        }
    }

    private void loadTrades(Path p) throws IOException {
        for (Csv.Row row : Csv.read(p)) {
            Map<String, String> f = row.fields();
            try {
                trades.add(new TradePrint(f.get("trade_id"), f.get("bond_id"), LocalDate.parse(f.get("trade_date")),
                        TradePrint.Side.valueOf(f.get("side").trim().toUpperCase()), Double.parseDouble(f.get("size_cr")),
                        Double.parseDouble(f.get("trade_yield_pct")), Double.parseDouble(f.get("mid_yield_pct"))));
            } catch (RuntimeException e) {
                rejections.add(new Rejection("trades.csv", row.line(), f.getOrDefault("trade_id", ""), "E_PARSE", "row", String.valueOf(e.getMessage())));
            }
        }
    }

    private static double num(String s) {
        return s == null || s.isBlank() ? Double.NaN : Double.parseDouble(s);
    }

    public int intProp(String key, int def) {
        String v = props.getProperty(key);
        return v == null ? def : Integer.parseInt(v.trim());
    }

    public long longProp(String key, long def) {
        String v = props.getProperty(key);
        return v == null ? def : Long.parseLong(v.trim());
    }
}
