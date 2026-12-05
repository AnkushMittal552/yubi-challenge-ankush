package bondstream.api;

import bondstream.io.Json;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ApiServerTest {
    static HttpServer server;
    static String base;
    static final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    static void start() throws Exception {
        server = ApiServer.start(Path.of("data", "sample"), 0, false);
        base = "http://localhost:" + server.getAddress().getPort();
    }

    @AfterAll
    static void stop() {
        server.stop(0);
    }

    static HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(base + path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    static HttpResponse<String> post(String path, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(base + path)).POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void healthAndUi() throws Exception {
        assertEquals(200, get("/api/health").statusCode());
        assertTrue(get("/").body().contains("<html"));
        assertEquals(404, get("/nope").statusCode());
    }

    @Test
    void pricesATermSheetFromJson() throws Exception {
        String body = """
                {"termsheet":{"id":"API-1","preset":"IN_GSEC","face":100,"coupon_pct":7.18,
                 "issue_date":"2023-08-14","maturity_date":"2033-08-14"},
                 "quote_type":"YIELD","quote":6.52}""";
        HttpResponse<String> r = post("/api/price", body);
        assertEquals(200, r.statusCode(), r.body());
        Map<String, Object> m = Json.parseObject(r.body());
        assertEquals("API-1", m.get("bond_id"));
        assertNotNull(m.get("clean_price"));
    }

    @Test
    void invalidRequestsGetTypedErrorsNotServerErrors() throws Exception {
        HttpResponse<String> bad = post("/api/price", "{\"termsheet\":{\"id\":\"X\",\"preset\":\"IN_GSEC\",\"coupon_pct\":150},\"quote\":7}");
        assertEquals(422, bad.statusCode());
        assertTrue(bad.body().contains("E_"));
        assertEquals(400, post("/api/price", "{not json").statusCode());
        assertEquals(405, get("/api/price").statusCode());
        assertEquals(400, post("/api/ticks", "{\"type\":\"BOGUS\"}").statusCode());
        assertEquals(422, post("/api/ticks", "{\"type\":\"CURVE\",\"key\":\"5Y\",\"value\":\"NaN\"}").statusCode());
        for (String path : List.of("/api/quote?bond=SOV-718-2033&size=abc", "/api/quote?bond=NOPE")) {
            int code = get(path).statusCode();
            assertTrue(code == 400 || code == 404, path + " -> " + code);
        }
    }

    @Test
    void tickUpdatesTheLiveBook() throws Exception {
        Map<String, Object> before = Json.parseObject(get("/api/snapshot").body());
        HttpResponse<String> r = post("/api/ticks", "{\"type\":\"CURVE\",\"key\":\"5Y\",\"value\":6.30}");
        assertEquals(200, r.statusCode(), r.body());
        Map<String, Object> after = Json.parseObject(get("/api/snapshot").body());
        assertNotEquals(before.get("version"), after.get("version"));
    }
}
