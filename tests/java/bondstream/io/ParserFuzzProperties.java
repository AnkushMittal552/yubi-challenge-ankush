package bondstream.io;

import bondstream.termsheet.InvalidInputException;
import bondstream.termsheet.TermSheetFactory;
import bondstream.support.Bonds;
import net.jqwik.api.*;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Hostile input never escapes as an unchecked exception: it is either parsed or rejected with a typed error. */
class ParserFuzzProperties {

    @Property(tries = 500)
    void csvReaderNeverThrowsUnchecked(@ForAll("csvish") String text) {
        try {
            for (Csv.Row r : Csv.read(new StringReader(text))) assertNotNull(r.fields());
        } catch (IOException expected) {
            // typed rejection
        }
    }

    @Property(tries = 500)
    void jsonParserNeverThrowsUnchecked(@ForAll("jsonish") String text) {
        try {
            Json.parse(text);
        } catch (Json.JsonException expected) {
            // typed rejection
        }
    }

    @Property(tries = 500)
    void termSheetFactoryRejectsGarbageWithCodes(@ForAll("field") String field, @ForAll("garbage") String value) {
        Map<String, String> m = Bonds.custom();
        m.put(field, value);
        try {
            TermSheetFactory.fromFields(m);
        } catch (InvalidInputException e) {
            assertFalse(e.issues().isEmpty());
            assertTrue(e.primaryCode().startsWith("E_"));
        }
    }

    @Provide
    Arbitrary<String> csvish() {
        return Arbitraries.strings().withChars("abc,\"\n\r#=1.;-\u0000é").ofMaxLength(200);
    }

    @Provide
    Arbitrary<String> jsonish() {
        Arbitrary<String> random = Arbitraries.strings().withChars("{}[]\":,0123456789.eE+-truefalsnul \\u").ofMaxLength(120);
        Arbitrary<String> deep = Arbitraries.integers().between(1, 5000).map(n -> "[".repeat(n) + "]".repeat(n));
        return Arbitraries.oneOf(random, deep);
    }

    @Provide
    Arbitrary<String> field() {
        return Arbitraries.of(TermSheetFactory.FIELDS);
    }

    @Provide
    Arbitrary<String> garbage() {
        return Arbitraries.oneOf(
                Arbitraries.of("", " ", "NaN", "Infinity", "-1", "0", "1e400", "=1+1", "2024-02-30", "9999-99-99",
                        "99999999999999999999", "ACT/999", "\u0000", "<script>", "DROP TABLE x;--", "2024-01-15:999|bad"),
                Arbitraries.strings().ofMaxLength(30));
    }

    @Test
    void jsonDepthIsCapped() {
        String deep = "[".repeat(Json.MAX_DEPTH + 5) + "]".repeat(Json.MAX_DEPTH + 5);
        assertThrows(Json.JsonException.class, () -> Json.parse(deep));
    }

    @Test
    void jsonRoundTrip() {
        Object o = Json.parse("{\"a\":[1,2.5,\"x\\n\",true,null],\"b\":{\"c\":-3e2}}");
        assertEquals(Json.write(o), Json.write(Json.parse(Json.write(o))));
    }

    @Test
    void csvHandlesQuotesCommentsAndExtraCells() throws IOException {
        List<Csv.Row> rows = Csv.read(new StringReader("# comment\na,b\n\"x,1\",\"he said \"\"hi\"\"\"\n1,2,3\n"));
        assertEquals("x,1", rows.get(0).fields().get("a"));
        assertEquals("he said \"hi\"", rows.get(0).fields().get("b"));
        assertTrue(rows.get(1).fields().containsKey("__extra__"));
        assertEquals(4, rows.get(1).line());
    }
}
