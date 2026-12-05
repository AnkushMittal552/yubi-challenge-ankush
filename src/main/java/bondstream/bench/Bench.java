package bondstream.bench;

import bondstream.liquidity.StudentT;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * A small, honest benchmark harness: warm-up runs (JIT), then K timed trials; reports the mean
 * throughput with a Student-t 95% confidence interval across trials, plus latency percentiles
 * from individually timed calls. JMH was considered and rejected only because its build
 * plugins would push the cold one-command build past the 3-minute limit.
 */
public final class Bench {
    private Bench() {}

    public record Throughput(String name, long opsPerTrial, int trials, double meanOpsPerSec, double ci95, double minOpsPerSec,
                             double maxOpsPerSec, double relCi) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name);
            m.put("ops_per_trial", opsPerTrial);
            m.put("trials", trials);
            m.put("mean_ops_per_sec", meanOpsPerSec);
            m.put("ci95_ops_per_sec", ci95);
            m.put("relative_ci95_pct", relCi * 100);
            m.put("min_ops_per_sec", minOpsPerSec);
            m.put("max_ops_per_sec", maxOpsPerSec);
            return m;
        }
    }

    public record Latency(String name, int samples, double p50us, double p90us, double p99us, double p999us, double maxUs, double meanUs) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name);
            m.put("samples", samples);
            m.put("p50_us", p50us);
            m.put("p90_us", p90us);
            m.put("p99_us", p99us);
            m.put("p999_us", p999us);
            m.put("max_us", maxUs);
            m.put("mean_us", meanUs);
            return m;
        }
    }

    /** One trial = one call of work, which returns the number of operations it performed. */
    public static Throughput throughput(String name, int warmups, int trials, LongSupplier work) {
        long sink = 0;
        for (int i = 0; i < warmups; i++) sink += work.getAsLong();
        double[] rates = new double[trials];
        long ops = 0;
        for (int i = 0; i < trials; i++) {
            long t0 = System.nanoTime();
            ops = work.getAsLong();
            long dt = System.nanoTime() - t0;
            rates[i] = ops / (dt / 1e9);
            sink += ops;
        }
        if (sink == Long.MIN_VALUE) System.out.print("");
        double mean = Arrays.stream(rates).average().orElse(Double.NaN);
        double sd = 0;
        for (double r : rates) sd += (r - mean) * (r - mean);
        sd = trials > 1 ? Math.sqrt(sd / (trials - 1)) : 0;
        double ci = trials > 1 ? StudentT.critical(0.95, trials - 1) * sd / Math.sqrt(trials) : Double.NaN;
        return new Throughput(name, ops, trials, mean, ci, Arrays.stream(rates).min().orElse(0), Arrays.stream(rates).max().orElse(0), ci / mean);
    }

    public static Latency latency(String name, long[] nanos) {
        long[] s = nanos.clone();
        Arrays.sort(s);
        double mean = Arrays.stream(s).average().orElse(Double.NaN) / 1e3;
        return new Latency(name, s.length, pct(s, 0.50), pct(s, 0.90), pct(s, 0.99), pct(s, 0.999), s.length == 0 ? Double.NaN : s[s.length - 1] / 1e3, mean);
    }

    private static double pct(long[] sorted, double q) {
        if (sorted.length == 0) return Double.NaN;
        int i = (int) Math.ceil(q * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, i))] / 1e3;
    }
}
