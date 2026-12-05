package bondstream.sim;

import bondstream.curve.ZeroCurve;
import bondstream.liquidity.TradePrint;
import bondstream.marketdata.Tick;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * Seeded, deterministic generators for stress tests, benchmarks and the stream demo.
 * Nothing here is used to price real inputs; it only produces unseen workloads, so the engine
 * is exercised far outside the hand-written sample files.
 */
public final class SyntheticData {
    private SyntheticData() {}

    private static final String[] PRESETS = {"IN_GSEC", "IN_SDL", "IN_CORP_NCD", "US_TREASURY", "EUR_CORP", "UK_GILT", "IN_TBILL"};
    private static final String[] DAYCOUNTS = {"30/360", "30E/360", "ACT/360", "ACT/365F", "ACT/364", "NL/365",
            "ACT/ACT-ICMA", "ACT/ACT-ISDA", "ACT/ACT-AFB"};
    private static final String[] BDCS = {"UNADJUSTED", "FOLLOWING", "MODIFIED_FOLLOWING", "PRECEDING"};
    private static final int[] FREQS = {1, 2, 4, 12};

    /** Random but valid term-sheet field maps (as they would arrive from CSV/JSON). */
    public static List<Map<String, String>> termSheets(int count, long seed, LocalDate valuationDate) {
        SplittableRandom r = new SplittableRandom(seed);
        List<Map<String, String>> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Map<String, String> m = new LinkedHashMap<>();
            String preset = PRESETS[r.nextInt(PRESETS.length)];
            m.put("id", String.format("SYN-%06d", i));
            m.put("preset", preset);
            boolean tbill = preset.equals("IN_TBILL");
            LocalDate issue = valuationDate.minusDays(1 + r.nextInt(tbill ? 300 : 3650));
            int tenorDays = tbill ? 91 + r.nextInt(300) : 400 + r.nextInt(365 * 30);
            LocalDate maturity = issue.plusDays(tenorDays);
            if (!maturity.isAfter(valuationDate.plusDays(10))) maturity = valuationDate.plusDays(30 + r.nextInt(3000));
            m.put("issue_date", issue.toString());
            m.put("maturity_date", maturity.toString());
            if (!tbill) {
                m.put("coupon_pct", String.format("%.3f", 0.5 + r.nextDouble() * 12));
                if (r.nextInt(4) == 0) {
                    m.put("day_count", DAYCOUNTS[r.nextInt(DAYCOUNTS.length)]);
                    m.put("frequency", String.valueOf(FREQS[r.nextInt(FREQS.length)]));
                    m.put("accrual_bdc", BDCS[r.nextInt(BDCS.length)]);
                }
            }
            out.add(m);
        }
        return out;
    }

    /**
     * A random walk of curve ticks (plus a small share of quote ticks and deliberately bad ticks
     * when {@code adversarialShare > 0}). Moves are a few bps, nodes chosen uniformly.
     */
    public static List<Tick> ticks(ZeroCurve curve, List<String> bondIds, int count, long seed, double adversarialShare, long startMillis) {
        SplittableRandom r = new SplittableRandom(seed);
        double[] z = curve.zeros();
        for (int i = 0; i < z.length; i++) z[i] *= 100;
        List<Tick> out = new ArrayList<>(count);
        long seq = 0;
        long ts = startMillis;
        for (int i = 0; i < count; i++) {
            ts += 1 + r.nextInt(5);
            if (adversarialShare > 0 && r.nextDouble() < adversarialShare) {
                out.add(badTick(r, curve, bondIds, seq, ts));
                continue;
            }
            seq++;
            if (!bondIds.isEmpty() && r.nextInt(10) == 0) {
                String id = bondIds.get(r.nextInt(bondIds.size()));
                double mid = 90 + r.nextDouble() * 20;
                out.add(Tick.quote(seq, ts, "FEED", id, mid - 0.05, mid + 0.05));
            } else {
                int k = r.nextInt(z.length);
                z[k] += (r.nextDouble() - 0.5) * 0.04; // +-2 bps
                out.add(Tick.curve(seq, ts, "FEED", curve.label(k), z[k]));
            }
        }
        return out;
    }

    private static Tick badTick(SplittableRandom r, ZeroCurve curve, List<String> ids, long seq, long ts) {
        String node = curve.label(r.nextInt(curve.size()));
        return switch (r.nextInt(7)) {
            case 0 -> Tick.curve(seq, ts, "FEED", node, Double.NaN);                 // non-finite
            case 1 -> Tick.curve(Math.max(0, seq - 3), ts, "FEED", node, 7.0);       // out of order
            case 2 -> Tick.curve(seq, ts, "FEED", node, 7.0);                        // duplicate seq
            case 3 -> Tick.curve(seq + 1_000_000, ts - 3_600_000, "FEED", node, 7.0); // stale
            case 4 -> Tick.curve(seq + 2_000_000, ts, "FEED", "99Y", 7.0);           // unknown node
            case 5 -> ids.isEmpty() ? Tick.curve(seq + 3_000_000, ts, "FEED", node, 90.0)
                    : Tick.quote(seq + 3_000_000, ts, "FEED", ids.get(0), 101, 99);  // crossed
            default -> Tick.curve(seq + 4_000_000, ts, "FEED", node, 45.0);          // fat-finger jump
        };
    }

    /**
     * Trade prints from a known impact law impact = lambda * Q^beta * exp(noise), so tests can
     * check that the fit recovers lambda and beta inside its confidence interval.
     */
    public static List<TradePrint> trades(List<String> bondIds, int count, long seed, double lambdaBps, double beta,
                                          double noiseSigma, LocalDate start) {
        SplittableRandom r = new SplittableRandom(seed);
        List<TradePrint> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String id = bondIds.get(r.nextInt(bondIds.size()));
            double size = Math.exp(Math.log(0.5) + r.nextDouble() * (Math.log(100) - Math.log(0.5))); // 0.5 .. 100 Cr, log-uniform
            double eps = gaussian(r) * noiseSigma;
            double impact = lambdaBps * Math.pow(size, beta) * Math.exp(eps);
            double mid = 6.5 + r.nextDouble() * 3;
            TradePrint.Side side = r.nextBoolean() ? TradePrint.Side.CLIENT_BUY : TradePrint.Side.CLIENT_SELL;
            double trade = side == TradePrint.Side.CLIENT_SELL ? mid + impact / 100 : mid - impact / 100;
            out.add(new TradePrint(String.format("T%06d", i), id, start.plusDays(i * 180L / count), side,
                    Math.round(size * 100) / 100.0, Math.round(trade * 1e6) / 1e6, Math.round(mid * 1e6) / 1e6));
        }
        return out;
    }

    static double gaussian(SplittableRandom r) {
        double u1 = r.nextDouble(), u2 = r.nextDouble();
        if (u1 < 1e-300) u1 = 1e-300;
        return Math.sqrt(-2 * Math.log(u1)) * Math.cos(2 * Math.PI * u2);
    }
}
