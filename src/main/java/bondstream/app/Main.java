package bondstream.app;

import bondstream.api.ApiServer;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Command-line entry point. */
public final class Main {
    private Main() {}

    private static final String USAGE = """
            BondStream - streaming high-precision bond pricing engine

            usage: java -jar bondstream.jar <command> [options]

              run     price the input directory end to end, replay the market-data stream,
                      verify invariants, benchmark, and write results   (default command)
                        --data <dir>     input directory            (default data/sample)
                        --out <dir>      output directory           (default results)
                        --threads <n>    worker threads, 0 = all cores (default 0)
                        --quick          smaller stream/benchmark workloads
              stress  same as run with large synthetic workloads
                        --bonds <n> --ticks <n> --seed <n> (defaults 100000 / 100000 / 7)
              serve   HTTP API + web UI with a live simulated market feed
                        --data <dir> --port <n> (default 8080) --no-live
              help    this text

            Exit code 0 = every runtime invariant held; 2 = an invariant was violated; 1 = bad usage/input.
            """;

    public static void main(String[] args) throws Exception {
        String cmd = args.length > 0 && !args[0].startsWith("--") ? args[0] : "run";
        Map<String, String> opt = parse(args, cmd.equals(args.length > 0 ? args[0] : "") ? 1 : 0);
        int code;
        switch (cmd) {
            case "run" -> code = new Pipeline(new Pipeline.Options(
                    Path.of(opt.getOrDefault("data", "data/sample")), Path.of(opt.getOrDefault("out", "results")),
                    Integer.parseInt(opt.getOrDefault("threads", "0")), opt.containsKey("quick"), Map.of()), System.out).run();
            case "stress" -> {
                Map<String, String> ov = new LinkedHashMap<>();
                ov.put("stream.synthetic_bonds", opt.getOrDefault("bonds", "100000"));
                ov.put("stream.synthetic_ticks", opt.getOrDefault("ticks", "100000"));
                ov.put("bench.bonds", opt.getOrDefault("bonds", "100000"));
                ov.put("seed", opt.getOrDefault("seed", "7"));
                code = new Pipeline(new Pipeline.Options(Path.of(opt.getOrDefault("data", "data/sample")),
                        Path.of(opt.getOrDefault("out", "results/stress")), Integer.parseInt(opt.getOrDefault("threads", "0")),
                        false, ov), System.out).run();
            }
            case "serve" -> {
                ApiServer.start(Path.of(opt.getOrDefault("data", "data/sample")), Integer.parseInt(opt.getOrDefault("port", "8080")),
                        !opt.containsKey("no-live"));
                code = -1; // keep running
            }
            case "help", "-h", "--help" -> {
                System.out.print(USAGE);
                code = 0;
            }
            default -> {
                System.err.print("unknown command: " + cmd + "\n\n" + USAGE);
                code = 1;
            }
        }
        if (code >= 0) System.exit(code);
    }

    static Map<String, String> parse(String[] args, int from) {
        Map<String, String> m = new HashMap<>();
        for (int i = from; i < args.length; i++) {
            String a = args[i];
            if (!a.startsWith("--")) throw new IllegalArgumentException("unexpected argument " + a);
            String k = a.substring(2);
            int eq = k.indexOf('=');
            if (eq > 0) {
                m.put(k.substring(0, eq), k.substring(eq + 1));
            } else if (i + 1 < args.length && !args[i + 1].startsWith("--")) {
                m.put(k, args[++i]);
            } else {
                m.put(k, "true");
            }
        }
        return m;
    }
}
