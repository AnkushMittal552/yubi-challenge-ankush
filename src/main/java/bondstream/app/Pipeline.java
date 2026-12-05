package bondstream.app;

import bondstream.bench.Bench;
import bondstream.curve.CurveBootstrapper;
import bondstream.curve.CurveInstrument;
import bondstream.curve.ZeroCurve;
import bondstream.io.Csv;
import bondstream.io.Fmt;
import bondstream.io.Json;
import bondstream.liquidity.LiquidityModel;
import bondstream.liquidity.TradePrint;
import bondstream.marketdata.Tick;
import bondstream.marketdata.TickValidator;
import bondstream.pricing.PreparedBond;
import bondstream.pricing.YieldMath;
import bondstream.pricing.YieldSolver;
import bondstream.schedule.BondSchedule;
import bondstream.schedule.ScheduleBuilder;
import bondstream.service.AnalyticsService;
import bondstream.service.MarketContext;
import bondstream.sim.SyntheticData;
import bondstream.stream.BookSnapshot;
import bondstream.stream.StreamingEngine;
import bondstream.termsheet.InvalidInputException;
import bondstream.termsheet.TermSheetFactory;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The end-to-end run behind the one-command demo:
 * load -> validate -> curve -> liquidity model -> price every quote -> stream replay with
 * self-verification -> benchmarks -> write results + manifest. Exit code 0 = all invariants held.
 */
public final class Pipeline {
    public record Options(Path data, Path out, int threads, boolean quick, Map<String, String> overrides) {}

    private final Options o;
    private final PrintStream log;
    private final Map<String, Object> summary = new LinkedHashMap<>();
    private boolean invariantsOk = true;

    public Pipeline(Options o, PrintStream log) {
        this.o = o;
        this.log = log;
    }

    public int run() throws IOException {
        long t0 = System.nanoTime();
        Files.createDirectories(o.out());
        log.println("BondStream | data=" + o.data() + " out=" + o.out());

        DataSet d = DataSet.load(o.data());
        o.overrides().forEach(d.props::setProperty);
        log.printf("  loaded %d term sheets (%d valid), %d quotes, %d curve points, %d ticks, %d trades; valuation date %s%n",
                d.termSheetRows, d.schedules.size(), d.quotes.size(), d.curveInstruments.size(), d.ticks.size(), d.trades.size(), d.valuationDate);

        Map<String, Object> curveReport = curveReport(d);
        Map<String, LiquidityModel.Fit> fits = new LinkedHashMap<>();
        Map<String, Object> liqReport = liquidity(d, fits);
        MarketContext ctx = new MarketContext(d.valuationDate, d.curve, d.benchmark, d.curveCurrency, fits);

        // ---- price every quote ----
        List<Map<String, Object>> rows = new ArrayList<>();
        List<Map<String, Object>> detail = new ArrayList<>();
        Map<String, Double> quotedClean = new LinkedHashMap<>();
        for (DataSet.QuoteRow q : d.quotes) {
            BondSchedule s = d.schedules.get(q.bondId());
            if (s == null) {
                d.rejections.add(new DataSet.Rejection("quotes.csv", q.line(), q.bondId(), "E_UNKNOWN_BOND", "bond_id",
                        "no valid term sheet with this id"));
                continue;
            }
            try {
                rows.add(AnalyticsService.analyze(s, q.settlement(), q.type(), q.quote(), ctx, false));
                Map<String, Object> full = AnalyticsService.analyze(s, q.settlement(), q.type(), q.quote(), ctx, true);
                detail.add(full);
                if (full.get("clean_price") instanceof Double c) quotedClean.putIfAbsent(q.bondId(), c);
            } catch (InvalidInputException e) {
                e.issues().forEach(i -> d.rejections.add(new DataSet.Rejection("quotes.csv", q.line(), q.bondId(), i.code(), i.field(), i.message())));
            } catch (RuntimeException e) {
                d.rejections.add(new DataSet.Rejection("quotes.csv", q.line(), q.bondId(), "E_INTERNAL", "row", String.valueOf(e)));
            }
        }
        log.printf("  priced %d quotes, %d rejections%n", rows.size(), d.rejections.size());

        Map<String, Object> stream = d.curve == null ? Map.of("skipped", "no curve.csv") : stream(d, quotedClean);
        Map<String, Object> perf = benchmarks(d);

        // ---- outputs ----
        Csv.write(o.out().resolve("valuations.csv"), AnalyticsService.COLUMNS, rows);
        List<Map<String, Object>> rej = new ArrayList<>();
        d.rejections.forEach(r -> rej.add(r.toRow()));
        Csv.write(o.out().resolve("rejected_inputs.csv"), List.of("source", "line", "id", "code", "field", "message"), rej);
        writeJson("valuations_detail.json", detail);
        writeJson("curve.json", curveReport);
        writeJson("liquidity_model.json", liqReport);
        writeJson("stream_report.json", stream);
        writeJson("performance.json", perf);

        summary.put("valuation_date", d.valuationDate.toString());
        summary.put("term_sheet_rows", d.termSheetRows);
        summary.put("valid_bonds", d.schedules.size());
        summary.put("quotes_priced", rows.size());
        summary.put("rejections", d.rejections.size());
        summary.put("rejections_by_code", countBy(rej));
        summary.put("invariants_ok", invariantsOk);
        summary.put("deterministic_output_sha256", hashes(List.of("valuations.csv", "rejected_inputs.csv", "valuations_detail.json",
                "curve.json", "liquidity_model.json")));
        summary.put("environment", environment(o.threads()));
        summary.put("elapsed_seconds", (System.nanoTime() - t0) / 1e9);
        writeJson("run_summary.json", summary);

        printTable(rows);
        log.printf("  results written to %s (%.1f s). Invariants: %s%n", o.out().toAbsolutePath(), (System.nanoTime() - t0) / 1e9,
                invariantsOk ? "ALL HELD" : "VIOLATED");
        return invariantsOk ? 0 : 2;
    }

    // ------------------------------------------------------------------ curve

    private Map<String, Object> curveReport(DataSet d) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (d.curve == null) {
            m.put("status", "no curve");
            return m;
        }
        ZeroCurve c = d.curve;
        List<Map<String, Object>> nodes = new ArrayList<>();
        double maxErr = 0;
        for (CurveInstrument ci : d.curveInstruments) {
            double err = Math.abs(CurveBootstrapper.parBondPv(c, ci) - 1.0);
            maxErr = Math.max(maxErr, err);
            int k = c.indexOf(ci.label());
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("tenor", ci.label());
            n.put("kind", ci.kind().name());
            n.put("quote_pct", ci.rate() * 100);
            n.put("zero_rate_cont_pct", c.zero(k) * 100);
            n.put("discount_factor", c.df(c.time(k)));
            n.put("reprice_error", err);
            nodes.add(n);
        }
        m.put("reference_date", c.referenceDate().toString());
        m.put("interpolation", "linear in log discount factor (piecewise-flat forwards)");
        m.put("nodes", nodes);
        m.put("max_reprice_error", maxErr);
        boolean ok = maxErr < 1e-10;
        m.put("invariant_inputs_reprice_exactly", ok);
        invariantsOk &= ok;
        log.printf("  curve: %d nodes bootstrapped, max input reprice error %.2e%n", nodes.size(), maxErr);
        return m;
    }

    // ------------------------------------------------------------------ liquidity

    private Map<String, Object> liquidity(DataSet d, Map<String, LiquidityModel.Fit> fits) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (d.trades.isEmpty()) {
            m.put("status", "no trades.csv");
            return m;
        }
        Map<String, List<TradePrint>> bySeg = new TreeMap<>();
        for (TradePrint t : d.trades) {
            BondSchedule s = d.schedules.get(t.bondId());
            String seg = s == null ? "CREDIT" : MarketContext.segmentOf(s.termSheet().preset());
            bySeg.computeIfAbsent(seg, k -> new ArrayList<>()).add(t);
        }
        List<Map<String, Object>> segs = new ArrayList<>();
        for (Map.Entry<String, List<TradePrint>> e : bySeg.entrySet()) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("segment", e.getKey());
            try {
                LiquidityModel.Fit f = LiquidityModel.fit(e.getKey(), e.getValue());
                fits.put(e.getKey(), f);
                r.put("model", "impact_bps = lambda * size_cr^beta ; demand elasticity = 1/beta");
                r.put("n_train", f.nTrain());
                r.put("n_test", f.nTest());
                r.put("dropped_non_positive_impact", f.droppedNonPositive());
                r.put("lambda_bps", f.lambdaBps());
                r.put("lambda_ci95", List.of(f.lambdaLo95(), f.lambdaHi95()));
                r.put("beta", f.beta());
                r.put("beta_se", f.seBeta());
                r.put("beta_ci95", List.of(f.betaLo95(), f.betaHi95()));
                r.put("r2_in_sample_log", f.r2());
                r.put("oos_r2_log", f.oosR2Log());
                r.put("oos_mae_bps", f.oosMaeBps());
                r.put("demand_elasticity", f.demandElasticity());
                r.put("demand_elasticity_ci95", List.of(f.elasticityLo95(), f.elasticityHi95()));
                Map<String, Object> curve = new LinkedHashMap<>();
                for (double q : new double[]{1, 5, 10, 25, 50, 100}) curve.put(Fmt.num(q, 0) + "cr", f.impactBps(q));
                r.put("impact_curve_bps", curve);
                log.printf("  liquidity %-9s beta=%.3f [%.3f, %.3f]  elasticity=%.2f  OOS MAE=%.2f bps (n=%d/%d)%n", e.getKey(),
                        f.beta(), f.betaLo95(), f.betaHi95(), f.demandElasticity(), f.oosMaeBps(), f.nTrain(), f.nTest());
            } catch (IllegalArgumentException ex) {
                r.put("status", ex.getMessage());
            }
            segs.add(r);
        }
        m.put("segments", segs);
        return m;
    }

    // ------------------------------------------------------------------ streaming

    private Map<String, Object> stream(DataSet d, Map<String, Double> quotedClean) {
        int synthBonds = o.quick() ? 2_000 : d.intProp("stream.synthetic_bonds", 20_000);
        int synthTicks = o.quick() ? 2_000 : d.intProp("stream.synthetic_ticks", 8_000);
        long seed = d.longProp("seed", 20261206L);
        int threads = o.threads() > 0 ? o.threads() : Runtime.getRuntime().availableProcessors();

        Universe u = Universe.build(d.schedules.values(), quotedClean, synthBonds, seed, d.curve, d.valuationDate, d.curveCurrency);
        List<String> ids = u.ids();
        long start = d.ticks.stream().mapToLong(Tick::tsMillis).max().orElse(1_765_000_000_000L) + 1;
        List<Tick> ticks = new ArrayList<>(d.ticks);
        ticks.addAll(SyntheticData.ticks(d.curve, ids, synthTicks, seed + 1, 0.02, start));

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bonds", u.bonds.size());
        m.put("bonds_skipped_not_live", u.skipped);
        m.put("ticks_offered", ticks.size());
        m.put("threads", threads);

        long[] lat = new long[ticks.size()];
        int nLat = 0;
        BookSnapshot finalMulti;
        double[] fullMulti;
        long t0;
        double wall;
        try (StreamingEngine e = engine(d, u, threads)) {
            t0 = System.nanoTime();
            for (Tick t : ticks) {
                StreamingEngine.TickResult r = e.apply(t);
                if (r.accepted()) lat[nLat++] = r.nanos();
            }
            wall = (System.nanoTime() - t0) / 1e9;
            finalMulti = e.snapshot();
            fullMulti = e.fullReprice(finalMulti);

            long full0 = System.nanoTime();
            int reps = 5;
            for (int i = 0; i < reps; i++) e.fullReprice(finalMulti);
            double fullMs = (System.nanoTime() - full0) / 1e6 / reps;
            double incrMs = e.acceptedCount() == 0 ? Double.NaN : e.applyNanosTotal() / 1e6 / e.acceptedCount();

            int mismatches = 0;
            for (int i = 0; i < fullMulti.length; i++) {
                if (Double.doubleToLongBits(fullMulti[i]) != Double.doubleToLongBits(finalMulti.dirty(i))) mismatches++;
            }
            Map<String, Object> fan = new LinkedHashMap<>();
            for (int k = 0; k < d.curve.size(); k++) fan.put(d.curve.label(k), e.dependents(k));

            m.put("ticks_accepted", e.acceptedCount());
            m.put("ticks_rejected_by_reason", e.rejectionCounts());
            m.put("final_snapshot_version", finalMulti.version());
            m.put("wall_seconds", wall);
            m.put("ticks_per_second", e.acceptedCount() / wall);
            m.put("avg_bonds_repriced_per_tick", e.acceptedCount() == 0 ? 0 : (double) e.repricedTotal() / e.acceptedCount());
            m.put("tick_latency", Bench.latency("apply(tick) incl. validation + incremental reprice + publish",
                    java.util.Arrays.copyOf(lat, nLat)).toMap());
            m.put("full_reprice_ms", fullMs);
            m.put("incremental_avg_ms_per_tick", incrMs);
            m.put("incremental_speedup_vs_full", fullMs / incrMs);
            m.put("dependents_per_curve_node", fan);
            m.put("invariant_incremental_equals_full_reprice_bitwise", mismatches == 0);
            m.put("mismatched_bonds", mismatches);
            invariantsOk &= mismatches == 0;
            log.printf("  stream: %d bonds, %d ticks accepted, %s rejected; %.0f ticks/s, p99 %.1f us; incremental %.1fx faster than full; incremental==full: %s%n",
                    u.bonds.size(), e.acceptedCount(), e.rejectionCounts(), e.acceptedCount() / wall,
                    Bench.latency("x", java.util.Arrays.copyOf(lat, nLat)).p99us(), fullMs / incrMs, mismatches == 0);
        }

        // determinism across thread counts: replay the same ticks with 1 thread and with N threads
        // on a sub-universe and compare every price bit for bit
        int subBonds = Math.min(u.bonds.size(), 5_000);
        int subTicks = Math.min(ticks.size(), 3_000);
        List<Tick> prefix = ticks.subList(0, subTicks);
        BookSnapshot s1, sN;
        try (StreamingEngine single = engine(d, u.bonds.subList(0, subBonds), u.spreadArray(), 1)) {
            for (Tick t : prefix) single.apply(t);
            s1 = single.snapshot();
        }
        try (StreamingEngine multi = engine(d, u.bonds.subList(0, subBonds), u.spreadArray(), threads)) {
            for (Tick t : prefix) multi.apply(t);
            sN = multi.snapshot();
        }
        boolean same = s1.version() == sN.version();
        for (int i = 0; same && i < s1.size(); i++) {
            same = Double.doubleToLongBits(s1.dirty(i)) == Double.doubleToLongBits(sN.dirty(i));
        }
        m.put("determinism_check", Map.of("bonds", subBonds, "ticks", subTicks, "threads_compared", List.of(1, threads)));
        m.put("invariant_deterministic_across_thread_counts", same);
        invariantsOk &= same;
        return m;
    }

    private static StreamingEngine engine(DataSet d, Universe u, int threads) {
        return engine(d, u.bonds, u.spreadArray(), threads);
    }

    private static StreamingEngine engine(DataSet d, List<PreparedBond> bonds, double[] z, int threads) {
        Map<String, Double> curvePct = new LinkedHashMap<>();
        for (int k = 0; k < d.curve.size(); k++) curvePct.put(d.curve.label(k).toUpperCase(), d.curve.zero(k) * 100);
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (PreparedBond b : bonds) ids.add(b.schedule().termSheet().id());
        TickValidator v = new TickValidator(new java.util.HashSet<>(curvePct.keySet()), ids, 60_000, 100, curvePct);
        return new StreamingEngine(d.curve, bonds, java.util.Arrays.copyOf(z, bonds.size()), threads, v);
    }

    // ------------------------------------------------------------------ benchmarks

    private Map<String, Object> benchmarks(DataSet d) {
        int n = o.quick() ? 5_000 : d.intProp("bench.bonds", 50_000);
        int trials = o.quick() ? 3 : d.intProp("bench.trials", 7);
        long seed = d.longProp("seed", 20261206L) + 7;
        List<Map<String, String>> sheets = SyntheticData.termSheets(n, seed, d.valuationDate);
        List<PreparedBond> bonds = new ArrayList<>(n);
        for (Map<String, String> f : sheets) {
            try {
                BondSchedule s = ScheduleBuilder.build(TermSheetFactory.fromFields(f));
                bonds.add(PreparedBond.prepare(s, d.valuationDate));
            } catch (InvalidInputException ignored) {
                // not live on the valuation date
            }
        }
        double[] target = new double[bonds.size()];
        for (int i = 0; i < target.length; i++) target[i] = YieldMath.price(bonds.get(i), 0.0725);

        List<Map<String, Object>> results = new ArrayList<>();
        results.add(Bench.throughput("price_from_yield", 3, trials, () -> {
            double s = 0;
            for (PreparedBond b : bonds) s += YieldMath.price(b, 0.07);
            return s > 0 ? bonds.size() : 0;
        }).toMap());
        long[] iters = new long[1];
        long[] brent = new long[1];
        results.add(Bench.throughput("yield_from_price", 3, trials, () -> {
            long it = 0, br = 0;
            for (int i = 0; i < bonds.size(); i++) {
                try {
                    YieldSolver.Result r = YieldSolver.solve(bonds.get(i), target[i]);
                    it += r.iterations();
                    if (r.usedBrent()) br++;
                } catch (InvalidInputException e) {
                    throw new IllegalStateException(e);
                }
            }
            iters[0] = it;
            brent[0] = br;
            return bonds.size();
        }).toMap());
        int sub = Math.min(sheets.size(), 10_000);
        results.add(Bench.throughput("termsheet_to_prepared_bond", 1, trials, () -> {
            long ok = 0;
            for (int i = 0; i < sub; i++) {
                try {
                    PreparedBond.prepare(ScheduleBuilder.build(TermSheetFactory.fromFields(sheets.get(i))), d.valuationDate);
                    ok++;
                } catch (InvalidInputException ignored) {
                    ok++;
                }
            }
            return ok;
        }).toMap());

        int samples = Math.min(bonds.size(), 20_000);
        long[] lat = new long[samples];
        for (int i = 0; i < samples; i++) {
            long a = System.nanoTime();
            try {
                YieldSolver.solve(bonds.get(i), target[i]);
            } catch (InvalidInputException e) {
                throw new IllegalStateException(e);
            }
            lat[i] = System.nanoTime() - a;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dataset", Map.of("synthetic_bonds", bonds.size(), "seed", seed, "valuation_date", d.valuationDate.toString(),
                "mix", "7 market presets, random day counts/frequencies/BDCs on 25% of bonds, tenors 3M-30Y"));
        m.put("throughput", results);
        m.put("yield_solver_avg_iterations", (double) iters[0] / Math.max(1, bonds.size()));
        m.put("yield_solver_brent_fallback_share", (double) brent[0] / Math.max(1, bonds.size()));
        m.put("yield_solve_latency", Bench.latency("single yield solve (warm)", lat).toMap());
        m.put("environment", environment(o.threads()));
        Map<String, Object> y = results.get(1);
        Map<String, Object> p = results.get(0);
        log.printf("  bench: %.0f yield solves/s (+-%.1f%%), %.0f prices/s (+-%.1f%%), %.2f iterations/solve on %d bonds%n",
                (double) y.get("mean_ops_per_sec"), (double) y.get("relative_ci95_pct"),
                (double) p.get("mean_ops_per_sec"), (double) p.get("relative_ci95_pct"), (double) iters[0] / Math.max(1, bonds.size()), bonds.size());
        return m;
    }

    // ------------------------------------------------------------------ helpers

    static Map<String, Object> environment(int threads) {
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("java_version", System.getProperty("java.version"));
        env.put("java_vm", System.getProperty("java.vm.name"));
        env.put("os", System.getProperty("os.name") + " " + System.getProperty("os.arch"));
        env.put("available_processors", Runtime.getRuntime().availableProcessors());
        env.put("max_heap_mb", Runtime.getRuntime().maxMemory() / (1024 * 1024));
        env.put("threads_requested", threads);
        return env;
    }

    private void writeJson(String name, Object o2) throws IOException {
        Files.writeString(o.out().resolve(name), Json.pretty(o2), StandardCharsets.UTF_8);
    }

    private Map<String, String> hashes(List<String> files) throws IOException {
        Map<String, String> m = new LinkedHashMap<>();
        try {
            for (String f : files) {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                m.put(f, HexFormat.of().formatHex(md.digest(Files.readAllBytes(o.out().resolve(f)))));
            }
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        return m;
    }

    private static Map<String, Integer> countBy(List<Map<String, Object>> rej) {
        Map<String, Integer> m = new TreeMap<>();
        for (Map<String, Object> r : rej) m.merge(String.valueOf(r.get("code")), 1, Integer::sum);
        return m;
    }

    private void printTable(List<Map<String, Object>> rows) {
        log.println();
        log.printf("  %-24s %-11s %-11s %10s %10s %9s %8s %8s %9s %9s%n", "BOND", "PRESET", "SETTLE", "CLEAN", "DIRTY", "YTM%", "MODDUR",
                "CONVX", "ZSPR bp", "YTW%");
        for (Map<String, Object> r : rows) {
            log.printf("  %-24s %-11s %-11s %10s %10s %9s %8s %8s %9s %9s%n", trunc(r.get("bond_id"), 24), trunc(r.get("preset"), 11),
                    r.get("settlement_date"), f(r.get("clean_price"), 4), f(r.get("dirty_price"), 4), f(r.get("ytm_pct"), 4),
                    f(r.get("modified_duration"), 3), f(r.get("convexity"), 2), f(r.get("z_spread_bps"), 1), f(r.get("ytw_pct"), 4));
        }
        log.println();
    }

    private static String trunc(Object o, int n) {
        String s = String.valueOf(o);
        return s.length() <= n ? s : s.substring(0, n - 1) + "~";
    }

    private static String f(Object o, int dp) {
        return o instanceof Double d ? Fmt.num(Fmt.round(d, dp), dp) : "-";
    }

    /** Used by the API to price ad-hoc requests with the same market context. */
    public static MarketContext contextFor(DataSet d) {
        Map<String, LiquidityModel.Fit> fits = new LinkedHashMap<>();
        Map<String, List<TradePrint>> bySeg = new TreeMap<>();
        for (TradePrint t : d.trades) {
            BondSchedule s = d.schedules.get(t.bondId());
            bySeg.computeIfAbsent(s == null ? "CREDIT" : MarketContext.segmentOf(s.termSheet().preset()), k -> new ArrayList<>()).add(t);
        }
        bySeg.forEach((k, v) -> {
            try {
                fits.put(k, LiquidityModel.fit(k, v));
            } catch (IllegalArgumentException ignored) {
                // not enough data for this segment
            }
        });
        return new MarketContext(d.valuationDate, d.curve, d.benchmark, d.curveCurrency, fits);
    }
}
