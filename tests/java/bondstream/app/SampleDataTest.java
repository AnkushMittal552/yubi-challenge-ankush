package bondstream.app;

import bondstream.io.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** The shipped sample: every adversarial row is rejected with the right code, and the pipeline is deterministic. */
class SampleDataTest {
    static final Path SAMPLE = Path.of("data", "sample");
    static DataSet data;

    @BeforeAll
    static void load() throws Exception {
        data = DataSet.load(SAMPLE);
    }

    static Set<String> codes(String source, String id) {
        return data.rejections.stream().filter(r -> r.source().equals(source) && r.id().equals(id))
                .map(DataSet.Rejection::code).collect(Collectors.toSet());
    }

    @Test
    void validTermSheetsLoad() {
        assertEquals(15, data.schedules.size());
        assertTrue(data.schedules.containsKey("SOV-726-2042"));
        assertTrue(data.schedules.containsKey("CUSTOM-QTR-ACT360"));
    }

    @Test
    void everyInvalidTermSheetIsRejectedWithItsCode() {
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("X-BAD-01", "E_DATES");
        expected.put("X-BAD-02", "E_RANGE");
        expected.put("X-BAD-03", "E_PARSE");
        expected.put("X-BAD-04", "E_PARSE");
        expected.put("X-BAD-05", "E_RANGE");
        expected.put("X-BAD-06", "E_AMORT_SUM");
        expected.put("X-BAD-07", "E_UNKNOWN_PRESET");
        expected.put("X-BAD-08", "E_RANGE");
        expected.put("SOV-718-2033", "E_DUPLICATE_ID");
        expected.put("", "E_MISSING");
        expected.put("X-BAD-11", "E_DATES");
        expected.put("DROP TABLE bonds;--", "E_BAD_ID");
        expected.put("X-BAD-13", "E_AMORT_NOT_ON_SCHEDULE");
        expected.put("X-BAD-14", "E_PARSE");
        expected.put("X-BAD-15", "E_PARSE");
        expected.put("X-BAD-16", "E_DATES");
        expected.put("X-BAD-17", "E_PARSE");
        expected.forEach((id, code) -> assertTrue(codes("termsheets.csv", id).contains(code), id + " -> " + codes("termsheets.csv", id)));
        assertEquals(data.termSheetRows, data.schedules.size() + expected.size(), "no row silently dropped");
    }

    @Test
    void badCurveRowsAndTicksAreRejected() {
        assertTrue(codes("curve.csv", "0M").contains("E_PARSE"));
        assertFalse(data.rejections.stream().filter(r -> r.source().equals("ticks.csv")).toList().isEmpty());
    }

    @Test
    void endToEndRunHoldsAllInvariantsAndIsDeterministic(@TempDir Path tmp) throws Exception {
        Map<String, Object> first = run(tmp.resolve("a"));
        Map<String, Object> second = run(tmp.resolve("b"));
        assertEquals(Boolean.TRUE, first.get("invariants_ok"));
        assertEquals(first.get("deterministic_output_sha256"), second.get("deterministic_output_sha256"));
        for (String f : List.of("valuations.csv", "rejected_inputs.csv", "valuations_detail.json", "curve.json",
                "liquidity_model.json", "stream_report.json", "performance.json", "run_summary.json")) {
            assertTrue(Files.size(tmp.resolve("a").resolve(f)) > 0, f);
        }
        String valuations = Files.readString(tmp.resolve("a").resolve("valuations.csv"));
        assertTrue(valuations.contains("CUSTOM-QTR-ACT360"));
        assertTrue(valuations.contains("ORION-NCD-875-2029"));
        String rejected = Files.readString(tmp.resolve("a").resolve("rejected_inputs.csv"));
        for (String code : List.of("E_IMPLAUSIBLE_YIELD", "E_NAN", "E_UNKNOWN_BOND", "E_MATURED", "E_QUOTE_TYPE", "E_NO_YIELD_SOLUTION")) {
            assertTrue(rejected.contains(code), code);
        }
    }

    static Map<String, Object> run(Path out) throws Exception {
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        int exit = new Pipeline(new Pipeline.Options(SAMPLE, out, 2, true, Map.of()),
                new PrintStream(log, true, StandardCharsets.UTF_8)).run();
        assertEquals(0, exit, log.toString(StandardCharsets.UTF_8));
        return Json.parseObject(Files.readString(out.resolve("run_summary.json")));
    }
}
