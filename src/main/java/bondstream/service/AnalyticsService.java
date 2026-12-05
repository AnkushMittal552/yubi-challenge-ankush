package bondstream.service;

import bondstream.curve.CurvePricer;
import bondstream.curve.FloatingRatePricer;
import bondstream.curve.ParYieldCurve;
import bondstream.curve.ZeroCurve;
import bondstream.daycount.DayCounts;
import bondstream.liquidity.LiquidityModel;
import bondstream.pricing.BondPricer;
import bondstream.pricing.OptionAnalytics;
import bondstream.pricing.PreparedBond;
import bondstream.pricing.Valuation;
import bondstream.pricing.YieldBasis;
import bondstream.schedule.BondSchedule;
import bondstream.schedule.CashFlowLine;
import bondstream.termsheet.InvalidInputException;
import bondstream.termsheet.TermSheet;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One entry point that turns (term sheet, settlement, quote, market) into the full analytics row.
 * Shared by the batch pipeline, the HTTP API and the benchmarks so every channel computes the
 * same numbers the same way.
 */
public final class AnalyticsService {
    private AnalyticsService() {}

    public static final List<String> COLUMNS = List.of(
            "bond_id", "preset", "coupon_type", "settlement_date", "quote_type", "quote",
            "clean_price", "dirty_price", "accrued", "ytm_pct", "macaulay_duration", "modified_duration",
            "convexity", "dv01", "price_elasticity", "effective_duration", "z_spread_bps", "g_spread_bps",
            "dm_bps", "ytw_pct", "ytw_scenario", "ytw_date", "ex_coupon", "outstanding_factor",
            "face", "currency", "settlement_amount", "accrued_amount",
            "liq_impact_1cr_bps", "liq_impact_25cr_bps", "bid_clean_25cr", "ask_clean_25cr", "solver_iterations");

    public static final double[] LIQUIDITY_SIZES_CR = {1, 5, 25};
    public static final double MIN_PLAUSIBLE_YIELD = -0.20;
    public static final double MAX_PLAUSIBLE_YIELD = 5.00;

    public static Map<String, Object> analyze(BondSchedule s, LocalDate settlement, QuoteType type, double quote,
                                              MarketContext ctx, boolean detail) throws InvalidInputException {
        TermSheet ts = s.termSheet();
        ZeroCurve curve = ctx.curveFor(ts);
        ParYieldCurve bench = ctx.benchmarkFor(ts);
        if (!Double.isFinite(quote)) throw new InvalidInputException("E_NAN", "quote", "quote must be a finite number");
        LocalDate settle = settlement != null ? settlement : ts.settlementFor(ctx.valuationDate());
        if (settle.isAfter(ts.maturityDate()) || !s.finalPaymentDate().isAfter(settle)) {
            throw new InvalidInputException("E_MATURED", "settlement_date", "settlement " + settle + " is on/after final payment " + s.finalPaymentDate());
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("bond_id", ts.id());
        row.put("preset", ts.preset());
        row.put("coupon_type", ts.couponType().name());
        row.put("settlement_date", settle.toString());
        row.put("quote_type", type.name());
        row.put("quote", quote);
        row.put("face", ts.face());
        row.put("currency", ts.currency());

        if (ts.isFloating()) {
            analyzeFloating(s, settle, type, quote, ctx, row, detail);
            return row;
        }

        LocalDate curveDate = curve != null ? curve.referenceDate() : settle;
        if (curve != null && settle.isBefore(curveDate)) curveDate = settle;
        PreparedBond b = PreparedBond.prepare(s, settle, YieldBasis.of(ts), curveDate, null, null);
        Valuation v = switch (type) {
            case CLEAN_PRICE -> BondPricer.fromCleanPrice(b, quote);
            case DIRTY_PRICE -> BondPricer.fromDirtyPrice(b, quote);
            case YIELD -> BondPricer.fromYield(b, quote / 100.0);
            case ZSPREAD_BPS -> {
                if (curve == null) throw new InvalidInputException("E_NO_CURVE", "quote_type", "Z-spread quotes need a curve");
                yield BondPricer.fromDirtyPrice(b, CurvePricer.dirty(b, curve, quote / 1e4));
            }
            case DM_BPS -> throw new InvalidInputException("E_QUOTE_TYPE", "quote_type", "DM quotes apply to floating-rate notes only");
        };
        // Safety boundary: the maths can solve almost any price, but a yield outside this band is
        // a data error (wrong quote convention, fat finger), not a tradeable level.
        if (v.yield() < MIN_PLAUSIBLE_YIELD || v.yield() > MAX_PLAUSIBLE_YIELD) {
            throw new InvalidInputException("E_IMPLAUSIBLE_YIELD", "quote", String.format(java.util.Locale.ROOT,
                    "implied yield %.4f%% outside the plausible band [%.0f%%, %.0f%%]", v.yield() * 100,
                    MIN_PLAUSIBLE_YIELD * 100, MAX_PLAUSIBLE_YIELD * 100));
        }

        row.put("clean_price", v.cleanPrice());
        row.put("dirty_price", v.dirtyPrice());
        row.put("accrued", v.accrued());
        row.put("ytm_pct", v.yield() * 100);
        row.put("macaulay_duration", v.macaulayDuration());
        row.put("modified_duration", v.modifiedDuration());
        row.put("convexity", v.convexity());
        row.put("dv01", v.dv01());
        row.put("price_elasticity", v.priceElasticity());
        row.put("ex_coupon", v.exCoupon());
        row.put("outstanding_factor", v.outstandingFraction());
        row.put("solver_iterations", v.solverIterations());
        putMoney(row, ts, b, v.cleanPrice());

        if (ts.isCallable() || ts.isPutable()) {
            OptionAnalytics.Result o = type == QuoteType.YIELD
                    ? OptionAnalytics.fromYield(b, v.yield())
                    : OptionAnalytics.fromDirtyPrice(b, v.dirtyPrice());
            row.put("ytw_pct", o.yieldToWorst() * 100);
            row.put("ytw_scenario", o.worst().kind().name());
            row.put("ytw_date", o.worst().date().toString());
            if (detail) {
                List<Map<String, Object>> sc = new ArrayList<>();
                for (OptionAnalytics.Scenario x : o.scenarios()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("kind", x.kind().name());
                    m.put("date", x.date().toString());
                    m.put("exercise_price", x.exercisePrice());
                    m.put("yield_pct", x.yield() * 100);
                    m.put("dirty_price", x.dirtyPrice());
                    sc.add(m);
                }
                row.put("scenarios", sc);
            }
        } else {
            row.put("ytw_pct", v.yield() * 100);
            row.put("ytw_scenario", "MATURITY");
            row.put("ytw_date", ts.maturityDate().toString());
        }

        if (curve != null) {
            double z = CurvePricer.zSpread(b, curve, v.dirtyPrice());
            row.put("z_spread_bps", z * 1e4);
            row.put("effective_duration", CurvePricer.effectiveDuration(b, curve, z));
            if (detail) {
                double[] krd = CurvePricer.keyRateDurations(b, curve, z);
                Map<String, Object> k = new LinkedHashMap<>();
                for (int i = 0; i < krd.length; i++) k.put(curve.label(i), krd[i]);
                row.put("key_rate_durations", k);
            }
        }
        if (bench != null) {
            double tenor = DayCounts.ACT_365F.yearFraction(settle, ts.maturityDate());
            row.put("g_spread_bps", (v.yield() - bench.yieldAt(tenor)) * 1e4);
        }
        putLiquidity(row, ts, b, v, ctx, detail);
        if (detail) row.put("cash_flows", cashFlows(s, b, v.yield()));
        return row;
    }

    private static void analyzeFloating(BondSchedule s, LocalDate settle, QuoteType type, double quote, MarketContext ctx,
                                        Map<String, Object> row, boolean detail) throws InvalidInputException {
        ZeroCurve curve = ctx.curveFor(s.termSheet());
        if (curve == null) throw new InvalidInputException("E_NO_CURVE", "curve", "floating-rate notes need a curve to project coupons");
        FloatingRatePricer.Result r = switch (type) {
            case CLEAN_PRICE -> FloatingRatePricer.marginFromCleanPrice(s, curve, settle, quote);
            case DIRTY_PRICE -> {
                PreparedBond pb = FloatingRatePricer.prepare(s, curve, settle);
                yield FloatingRatePricer.marginFromCleanPrice(s, curve, settle, quote - pb.accrued());
            }
            case DM_BPS -> FloatingRatePricer.priceFromMargin(s, curve, settle, quote);
            default -> throw new InvalidInputException("E_QUOTE_TYPE", "quote_type", "floating-rate notes take CLEAN_PRICE, DIRTY_PRICE or DM_BPS");
        };
        row.put("clean_price", r.clean());
        row.put("dirty_price", r.dirty());
        row.put("accrued", r.accrued());
        row.put("dm_bps", r.discountMarginBps());
        row.put("z_spread_bps", r.discountMarginBps());
        row.put("ex_coupon", r.prepared().exCoupon());
        row.put("outstanding_factor", r.prepared().outstandingFraction());
        double h = 1e-5;
        double up = FloatingRatePricer.priceFromMargin(s, curve.shifted(h), settle, r.discountMarginBps()).dirty();
        double dn = FloatingRatePricer.priceFromMargin(s, curve.shifted(-h), settle, r.discountMarginBps()).dirty();
        row.put("effective_duration", -(up - dn) / (2 * h * r.dirty()));
        putMoney(row, s.termSheet(), r.prepared(), r.clean());
        if (detail) {
            row.put("running_coupon_pct", r.runningCouponPct());
            row.put("cash_flows", cashFlows(s, r.prepared(), Double.NaN));
        }
    }

    /** Settlement consideration: clean rounded to 4 dp (market quote precision) + exact accrued, money to 2 dp half-even. */
    private static void putMoney(Map<String, Object> row, TermSheet ts, PreparedBond b, double clean) {
        BigDecimal outstanding = BigDecimal.valueOf(b.outstandingNanos()).divide(BigDecimal.valueOf(CashFlowLine.HUNDRED_NANOS));
        BigDecimal clean4 = BigDecimal.valueOf(clean).setScale(4, RoundingMode.HALF_EVEN);
        BigDecimal principal = ts.face().multiply(outstanding).multiply(clean4).movePointLeft(2);
        BigDecimal accrued = ts.face().multiply(BigDecimal.valueOf(b.accruedNanosOriginal()))
                .divide(BigDecimal.valueOf(CashFlowLine.HUNDRED_NANOS));
        row.put("accrued_amount", accrued.setScale(2, RoundingMode.HALF_EVEN));
        row.put("settlement_amount", principal.add(accrued).setScale(2, RoundingMode.HALF_EVEN));
    }

    private static void putLiquidity(Map<String, Object> row, TermSheet ts, PreparedBond b, Valuation v, MarketContext ctx, boolean detail)
            throws InvalidInputException {
        if (ctx.liquidityBySegment() == null) return;
        LiquidityModel.Fit fit = ctx.liquidityBySegment().get(MarketContext.segmentOf(ts.preset()));
        if (fit == null) return;
        row.put("liq_impact_1cr_bps", fit.impactBps(1));
        row.put("liq_impact_25cr_bps", fit.impactBps(25));
        SizeQuote q25 = sizeQuote(b, v.yield(), fit, 25);
        row.put("bid_clean_25cr", q25.bidClean());
        row.put("ask_clean_25cr", q25.askClean());
        if (detail) {
            List<Map<String, Object>> qs = new ArrayList<>();
            for (double size : LIQUIDITY_SIZES_CR) {
                SizeQuote q = sizeQuote(b, v.yield(), fit, size);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("size_cr", size);
                m.put("impact_bps", q.impactBps());
                m.put("bid_yield_pct", q.bidYield() * 100);
                m.put("ask_yield_pct", q.askYield() * 100);
                m.put("bid_clean", q.bidClean());
                m.put("ask_clean", q.askClean());
                qs.add(m);
            }
            row.put("size_quotes", qs);
            row.put("liquidity_segment", fit.segment());
        }
    }

    public record SizeQuote(double sizeCr, double impactBps, double bidYield, double askYield, double bidClean, double askClean) {}

    /** Dealer two-way quote for a given size: yields move away from mid by the fitted impact. */
    public static SizeQuote sizeQuote(PreparedBond b, double midYield, LiquidityModel.Fit fit, double sizeCr) throws InvalidInputException {
        double imp = fit.impactBps(sizeCr);
        double bidY = midYield + imp / 1e4;
        double askY = midYield - imp / 1e4;
        double bid = BondPricer.fromYield(b, bidY).cleanPrice();
        double ask = BondPricer.fromYield(b, askY).cleanPrice();
        return new SizeQuote(sizeCr, imp, bidY, askY, bid, ask);
    }

    public static List<Map<String, Object>> cashFlows(BondSchedule s, PreparedBond b, double ytm) {
        List<Map<String, Object>> out = new ArrayList<>();
        int liveFirst = s.firstLiveLine(b.settlement());
        for (CashFlowLine l : s.lines()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("n", l.index() + 1);
            m.put("accrual_start", l.accrualStart().toString());
            m.put("accrual_end", l.accrualEnd().toString());
            m.put("payment_date", l.paymentDate().toString());
            m.put("ex_date", l.exDate() == null ? null : l.exDate().toString());
            m.put("year_fraction", l.accrualFraction().value());
            m.put("rate_pct", l.ratePct());
            m.put("coupon", l.coupon());
            m.put("principal", l.principal());
            m.put("regular", l.regular());
            int k = l.index() - liveFirst;
            boolean live = liveFirst >= 0 && k >= 0 && k < b.size();
            m.put("status", live ? (k == 0 && b.exCoupon() ? "EX_COUPON" : "LIVE") : "PAID");
            if (live) {
                m.put("amount_per_100", b.amount(k));
                m.put("t_years", b.yieldTime(k));
            }
            out.add(m);
        }
        return out;
    }
}
