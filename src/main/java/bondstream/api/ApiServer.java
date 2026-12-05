package bondstream.api;

import bondstream.app.DataSet;
import bondstream.app.Pipeline;
import bondstream.app.Universe;
import bondstream.daycount.DayCounts;
import bondstream.io.Json;
import bondstream.marketdata.Tick;
import bondstream.marketdata.TickValidator;
import bondstream.pricing.BondPricer;
import bondstream.pricing.PreparedBond;
import bondstream.pricing.Valuation;
import bondstream.schedule.BondSchedule;
import bondstream.schedule.ScheduleBuilder;
import bondstream.service.AnalyticsService;
import bondstream.service.MarketContext;
import bondstream.service.QuoteType;
import bondstream.sim.SyntheticData;
import bondstream.stream.BookSnapshot;
import bondstream.stream.StreamingEngine;
import bondstream.termsheet.Compounding;
import bondstream.termsheet.InvalidInputException;
import bondstream.termsheet.Issue;
import bondstream.termsheet.MarketPresets;
import bondstream.termsheet.TermSheetFactory;
import bondstream.time.BusinessDayConvention;
import bondstream.time.CalendarRegistry;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * JSON HTTP API and static web UI on the JDK's built-in HTTP server (no framework, no
 * dependencies). Request bodies are capped at 64 KiB and JSON nesting at 64 levels.
 *
 * GET  /                    web UI
 * GET  /api/health          liveness
 * GET  /api/meta            presets, day counts, calendars, conventions (for UI dropdowns)
 * POST /api/price           {"termsheet":{...}, "settlement_date":"", "quote_type":"YIELD", "quote":7.1}
 * GET  /api/snapshot        live book: curve version, nodes and prices of the input bonds
 * POST /api/ticks           {"type":"CURVE","key":"5Y","value":6.9} or {"type":"QUOTE","key":id,"bid":..,"ask":..}
 * GET  /api/quote?bond=ID&size=25   size-adjusted two-way quote from the liquidity model
 */
public final class ApiServer {
    private static final int MAX_BODY = 64 * 1024;

    private final DataSet data;
    private final MarketContext ctx;
    private final StreamingEngine engine;
    private final int inputBondCount;
    private final Deque<Map<String, Object>> tape = new ArrayDeque<>();
    private long apiSeq = 1_000_000_000L;

    private ApiServer(DataSet data) {
        this.data = data;
        this.ctx = Pipeline.contextFor(data);
        if (data.curve == null) throw new IllegalStateException("serve needs a curve.csv in the data directory");
        Universe u = Universe.build(data.schedules.values(), Map.of(), 2_000, 99, data.curve, data.valuationDate, data.curveCurrency);
        int inputs = 0;
        for (PreparedBond b : u.bonds) if (!b.schedule().termSheet().id().startsWith("SYN-")) inputs++;
        this.inputBondCount = inputs;
        Map<String, Double> curvePct = new LinkedHashMap<>();
        for (int k = 0; k < data.curve.size(); k++) curvePct.put(data.curve.label(k).toUpperCase(), data.curve.zero(k) * 100);
        TickValidator v = new TickValidator(new HashSet<>(curvePct.keySet()), new HashSet<>(u.ids()), 60_000, 100, curvePct);
        this.engine = new StreamingEngine(data.curve, u.bonds, u.spreadArray(), Runtime.getRuntime().availableProcessors(), v);
    }

    /** Starts the server (port 0 = any free port) and returns it so callers can stop it. */
    public static HttpServer start(Path dataDir, int port, boolean live) throws IOException {
        ApiServer api = new ApiServer(DataSet.load(dataDir));
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 64);
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.createContext("/", api::handle);
        server.start();
        if (live) api.startFeed();
        System.out.println("BondStream API on http://localhost:" + server.getAddress().getPort() + "  (UI at /, live feed " + (live ? "on" : "off") + ")");
        return server;
    }

    private void startFeed() {
        ScheduledExecutorService ex = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "simulated-feed");
            t.setDaemon(true);
            return t;
        });
        List<Tick> script = new ArrayList<>(SyntheticData.ticks(data.curve, List.of(), 100_000, 4242, 0.03, System.currentTimeMillis()));
        int[] i = {0};
        ex.scheduleAtFixedRate(() -> {
            if (i[0] >= script.size()) return;
            Tick t = script.get(i[0]++);
            Tick stamped = new Tick(t.seq(), System.currentTimeMillis(), "SIM", t.type(), t.key(), t.bid(), t.ask(), t.value());
            record(stamped, engine.apply(stamped));
        }, 500, 400, TimeUnit.MILLISECONDS);
    }

    private synchronized void record(Tick t, StreamingEngine.TickResult r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", t.source());
        m.put("type", t.type().name());
        m.put("key", t.key());
        m.put("value", t.type() == Tick.Type.CURVE ? t.value() : t.mid());
        m.put("accepted", r.accepted());
        m.put("reason", r.reason() == null ? null : r.reason().name());
        m.put("repriced", r.repriced());
        m.put("latency_us", r.nanos() / 1e3);
        m.put("version", r.version());
        tape.addFirst(m);
        while (tape.size() > 30) tape.removeLast();
    }

    // ------------------------------------------------------------------ routing

    private void handle(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            switch (path) {
                case "/", "/index.html" -> serveUi(ex);
                case "/api/health" -> json(ex, 200, Map.of("status", "ok", "valuation_date", data.valuationDate.toString(),
                        "bonds_live", engine.bondCount()));
                case "/api/meta" -> json(ex, 200, meta());
                case "/api/price" -> {
                    if (!method.equals("POST")) {
                        json(ex, 405, error("E_METHOD", "method", "use POST"));
                        return;
                    }
                    price(ex);
                }
                case "/api/snapshot" -> json(ex, 200, snapshot());
                case "/api/ticks" -> {
                    if (!method.equals("POST")) {
                        json(ex, 405, error("E_METHOD", "method", "use POST"));
                        return;
                    }
                    tick(ex);
                }
                case "/api/quote" -> sizeQuote(ex);
                default -> json(ex, 404, error("E_NOT_FOUND", "path", path));
            }
        } catch (Json.JsonException e) {
            json(ex, 400, error("E_BAD_JSON", "body", e.getMessage()));
        } catch (IllegalArgumentException e) { // includes NumberFormatException: malformed parameter
            json(ex, 400, error("E_BAD_REQUEST", "request", String.valueOf(e.getMessage())));
        } catch (RuntimeException e) {
            json(ex, 500, error("E_INTERNAL", "server", e.getClass().getSimpleName()));
        }
    }

    private void price(HttpExchange ex) throws IOException {
        Map<String, Object> body = Json.parseObject(readBody(ex));
        Object tsObj = body.get("termsheet");
        if (!(tsObj instanceof Map<?, ?> tsMap)) {
            json(ex, 422, error("E_MISSING", "termsheet", "termsheet object is required"));
            return;
        }
        Map<String, String> fields = new HashMap<>();
        tsMap.forEach((k, v) -> fields.put(String.valueOf(k), v == null ? null : v instanceof BigDecimal b ? b.toPlainString() : String.valueOf(v)));
        try {
            BondSchedule s = ScheduleBuilder.build(TermSheetFactory.fromFields(fields));
            Object sd = body.get("settlement_date");
            LocalDate settle = sd == null || String.valueOf(sd).isBlank() ? null : LocalDate.parse(String.valueOf(sd));
            QuoteType qt = QuoteType.parse(String.valueOf(body.getOrDefault("quote_type", "YIELD")));
            Object q = body.get("quote");
            if (!(q instanceof BigDecimal qd)) throw new InvalidInputException("E_MISSING", "quote", "numeric quote is required");
            json(ex, 200, AnalyticsService.analyze(s, settle, qt, qd.doubleValue(), ctx, true));
        } catch (InvalidInputException e) {
            List<Map<String, Object>> errs = new ArrayList<>();
            for (Issue i : e.issues()) errs.add(Map.of("code", i.code(), "field", i.field(), "message", i.message()));
            json(ex, 422, Map.of("errors", errs));
        } catch (RuntimeException e) {
            json(ex, 422, error("E_PARSE", "request", String.valueOf(e.getMessage())));
        }
    }

    private void tick(HttpExchange ex) throws IOException {
        Map<String, Object> b = Json.parseObject(readBody(ex));
        Tick.Type type = Tick.Type.valueOf(String.valueOf(b.getOrDefault("type", "CURVE")).toUpperCase());
        long seq;
        synchronized (this) {
            seq = ++apiSeq;
        }
        Tick t = new Tick(seq, System.currentTimeMillis(), "API", type, String.valueOf(b.get("key")),
                num(b.get("bid")), num(b.get("ask")), num(b.get("value")));
        StreamingEngine.TickResult r = engine.apply(t);
        record(t, r);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("accepted", r.accepted());
        m.put("reason", r.reason() == null ? null : r.reason().name());
        m.put("detail", r.detail());
        m.put("bonds_repriced", r.repriced());
        m.put("snapshot_version", r.version());
        m.put("latency_us", r.nanos() / 1e3);
        json(ex, r.accepted() ? 200 : 422, m);
    }

    private void sizeQuote(HttpExchange ex) throws IOException {
        Map<String, String> q = query(ex.getRequestURI());
        String id = q.get("bond");
        Integer idx = id == null ? null : engine.indexOf(id);
        if (idx == null) {
            json(ex, 404, error("E_UNKNOWN_BOND", "bond", String.valueOf(id)));
            return;
        }
        double size = Double.parseDouble(q.getOrDefault("size", "5"));
        PreparedBond b = engine.bond(idx);
        BookSnapshot s = engine.snapshot();
        var fit = ctx.liquidityBySegment().get(MarketContext.segmentOf(b.schedule().termSheet().preset()));
        try {
            Valuation v = BondPricer.fromDirtyPrice(b, s.dirty(idx));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("bond_id", id);
            m.put("snapshot_version", s.version());
            m.put("mid_clean", v.cleanPrice());
            m.put("mid_yield_pct", v.yield() * 100);
            if (fit != null && size > 0 && Double.isFinite(size)) {
                AnalyticsService.SizeQuote sq = AnalyticsService.sizeQuote(b, v.yield(), fit, size);
                m.put("size_cr", size);
                m.put("impact_bps", sq.impactBps());
                m.put("bid_clean", sq.bidClean());
                m.put("ask_clean", sq.askClean());
                m.put("bid_yield_pct", sq.bidYield() * 100);
                m.put("ask_yield_pct", sq.askYield() * 100);
                m.put("demand_elasticity", fit.demandElasticity());
            }
            json(ex, 200, m);
        } catch (InvalidInputException e) {
            json(ex, 422, error(e.primaryCode(), "bond", e.getMessage()));
        }
    }

    private Map<String, Object> snapshot() {
        BookSnapshot s = engine.snapshot();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("version", s.version());
        m.put("curve_version", s.curve().version());
        List<Map<String, Object>> nodes = new ArrayList<>();
        for (int k = 0; k < s.curve().size(); k++) {
            nodes.add(Map.of("tenor", s.curve().label(k), "t", s.curve().time(k), "zero_pct", s.curve().zero(k) * 100));
        }
        m.put("curve", nodes);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < Math.min(inputBondCount, s.size()); i++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", s.id(i));
            r.put("clean", s.clean(i));
            r.put("dirty", s.dirty(i));
            r.put("z_spread_bps", s.zSpread(i) * 1e4);
            r.put("computed_at", s.computedAt(i));
            rows.add(r);
        }
        m.put("bonds", rows);
        m.put("total_bonds_in_engine", s.size());
        m.put("rejections", engine.rejectionCounts());
        synchronized (this) {
            m.put("tape", new ArrayList<>(tape));
        }
        return m;
    }

    private static Map<String, Object> meta() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("presets", MarketPresets.all());
        m.put("day_counts", DayCounts.codes());
        m.put("calendars", CalendarRegistry.names());
        m.put("business_day_conventions", Arrays.stream(BusinessDayConvention.values()).map(Enum::name).toList());
        m.put("compounding", Arrays.stream(Compounding.values()).map(Enum::name).toList());
        m.put("quote_types", Arrays.stream(QuoteType.values()).map(Enum::name).toList());
        m.put("termsheet_fields", TermSheetFactory.FIELDS);
        return m;
    }

    // ------------------------------------------------------------------ plumbing

    private static void serveUi(HttpExchange ex) throws IOException {
        try (InputStream in = ApiServer.class.getResourceAsStream("/ui/index.html")) {
            if (in == null) {
                json(ex, 404, error("E_NOT_FOUND", "ui", "index.html missing"));
                return;
            }
            byte[] b = in.readAllBytes();
            ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(b);
            }
        }
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            byte[] b = in.readNBytes(MAX_BODY + 1);
            if (b.length > MAX_BODY) throw new Json.JsonException("request body larger than " + MAX_BODY + " bytes");
            return new String(b, StandardCharsets.UTF_8);
        }
    }

    private static void json(HttpExchange ex, int status, Object body) throws IOException {
        byte[] b = Json.write(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, b.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(b);
        }
    }

    private static Map<String, Object> error(String code, String field, String message) {
        return Map.of("errors", List.of(Map.of("code", code, "field", field, "message", message == null ? "" : message)));
    }

    private static Map<String, String> query(URI uri) {
        Map<String, String> m = new HashMap<>();
        String q = uri.getRawQuery();
        if (q == null) return m;
        for (String p : q.split("&")) {
            int eq = p.indexOf('=');
            if (eq > 0) m.put(URLDecoder.decode(p.substring(0, eq), StandardCharsets.UTF_8), URLDecoder.decode(p.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return m;
    }

    private static double num(Object o) {
        return o instanceof BigDecimal b ? b.doubleValue() : Double.NaN;
    }
}
