package com.aerotrack.saved;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** Saved filters and watchlists against a real server and database, signed in with the local test login. */
@Testcontainers
@ActiveProfiles("db")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "aerotrack.ingest.enabled=false",
        "aerotrack.weather.enabled=false",
        "aerotrack.airports.import-on-start=false",
        "aerotrack.history.enabled=false",
        "aerotrack.auth.dev-login=true",
})
class SavedIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer DB = new PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:18-3.6").asCompatibleSubstituteFor("postgres"));

    @LocalServerPort
    int port;
    @Autowired
    JdbcClient jdbc;

    final class Browser {
        final CookieManager cookies = new CookieManager();
        final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).build();

        HttpResponse<String> send(String method, String path, String json) throws Exception {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .header("X-XSRF-TOKEN", cookies.getCookieStore().getCookies().stream()
                            .filter(c -> c.getName().equals("XSRF-TOKEN")).map(HttpCookie::getValue)
                            .findFirst().orElse(""));
            if (json != null) {
                b.header("Content-Type", "application/json");
            }
            b.method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
            return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        }

        Browser signIn(String name) throws Exception {
            send("GET", "/api/v1/me", null);
            assertThat(send("POST", "/api/v1/auth/dev-login", "{\"name\":\"" + name + "\"}").statusCode()).isEqualTo(200);
            return this;
        }
    }

    @BeforeEach
    void clean() {
        jdbc.sql("DELETE FROM app_user").update();
        jdbc.sql("DELETE FROM spring_session").update();
    }

    private static long id(String json) {
        Matcher m = Pattern.compile("\"id\":(\\d+)").matcher(json);
        assertThat(m.find()).isTrue();
        return Long.parseLong(m.group(1));
    }

    private long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    @Test
    void needsASignedInAccount() throws Exception {
        Browser b = new Browser();
        b.send("GET", "/api/v1/me", null);
        assertThat(b.send("GET", "/api/v1/me/filters", null).statusCode()).isEqualTo(401);
        assertThat(b.send("GET", "/api/v1/me/watchlist", null).statusCode()).isEqualTo(401);
        assertThat(b.send("POST", "/api/v1/me/watchlist", "{\"kind\":\"aircraft\",\"ref\":\"800abc\"}").statusCode())
                .isEqualTo(401);
    }

    @Test
    void savesListsReplacesAndDeletesFilters() throws Exception {
        Browser b = new Browser().signIn("Asha");
        HttpResponse<String> r = b.send("POST", "/api/v1/me/filters", """
                {"name":" Low IndiGo ","minAltitudeFt":0,"maxAltitudeFt":10000,"show":"air",
                 "callsignPrefixes":["igo"," igo","AIC"],"watchlistOnly":false}""");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("\"name\":\"Low IndiGo\"", "\"callsignPrefixes\":[\"IGO\",\"AIC\"]",
                "\"show\":\"air\"", "\"maxAltitudeFt\":10000");

        // Same name: replaced, not duplicated. Missing values stay empty.
        r = b.send("POST", "/api/v1/me/filters", "{\"name\":\"Low IndiGo\",\"show\":\"ground\"}");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("\"minAltitudeFt\":null", "\"callsignPrefixes\":[]", "\"show\":\"ground\"");
        assertThat(count("saved_filter")).isEqualTo(1);

        String list = b.send("GET", "/api/v1/me/filters", null).body();
        assertThat(list).contains("Low IndiGo");
        assertThat(b.send("DELETE", "/api/v1/me/filters/" + id(list), null).statusCode()).isEqualTo(204);
        assertThat(b.send("GET", "/api/v1/me/filters", null).body()).isEqualTo("[]");
    }

    @Test
    void rejectsInvalidFilters() throws Exception {
        Browser b = new Browser().signIn("Asha");
        for (String bad : new String[]{
                "{\"name\":\"\"}",
                "{\"name\":\"x\",\"minAltitudeFt\":20000,\"maxAltitudeFt\":1000}",
                "{\"name\":\"x\",\"maxAltitudeFt\":99999}",
                "{\"name\":\"x\",\"show\":\"sideways\"}",
                "{\"name\":\"x\",\"callsignPrefixes\":[\"AI C\"]}",
        }) {
            assertThat(b.send("POST", "/api/v1/me/filters", bad).statusCode()).as(bad).isEqualTo(400);
        }
        assertThat(count("saved_filter")).isZero();
    }

    @Test
    void limitsTheNumberOfFilters() throws Exception {
        Browser b = new Browser().signIn("Asha");
        for (int i = 0; i < SavedRepository.MAX_FILTERS; i++) {
            assertThat(b.send("POST", "/api/v1/me/filters", "{\"name\":\"f" + i + "\"}").statusCode()).isEqualTo(200);
        }
        assertThat(b.send("POST", "/api/v1/me/filters", "{\"name\":\"one too many\"}").statusCode()).isEqualTo(409);
        assertThat(b.send("POST", "/api/v1/me/filters", "{\"name\":\"f0\",\"show\":\"air\"}").statusCode()).isEqualTo(200);
    }

    @Test
    void watchlistAddsOnceAndRemoves() throws Exception {
        Browser b = new Browser().signIn("Asha");
        HttpResponse<String> r = b.send("POST", "/api/v1/me/watchlist", "{\"kind\":\"aircraft\",\"ref\":\"800ABC\",\"label\":\"AIC101\"}");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("\"ref\":\"800abc\"", "\"label\":\"AIC101\"");
        assertThat(b.send("POST", "/api/v1/me/watchlist", "{\"kind\":\"aircraft\",\"ref\":\"800abc\"}").body())
                .contains("\"label\":\"AIC101\""); // already there: kept, label kept
        assertThat(b.send("POST", "/api/v1/me/watchlist", "{\"kind\":\"airport\",\"ref\":\"bom\",\"label\":\"Mumbai\"}").body())
                .contains("\"ref\":\"BOM\"");
        assertThat(count("watch_item")).isEqualTo(2);

        assertThat(b.send("POST", "/api/v1/me/watchlist", "{\"kind\":\"aircraft\",\"ref\":\"xyz\"}").statusCode()).isEqualTo(400);
        assertThat(b.send("POST", "/api/v1/me/watchlist", "{\"kind\":\"ship\",\"ref\":\"800abc\"}").statusCode()).isEqualTo(400);

        assertThat(b.send("DELETE", "/api/v1/me/watchlist/" + id(r.body()), null).statusCode()).isEqualTo(204);
        assertThat(b.send("GET", "/api/v1/me/watchlist", null).body()).doesNotContain("800abc").contains("BOM");
    }

    @Test
    void usersOnlySeeAndChangeTheirOwnItems() throws Exception {
        Browser asha = new Browser().signIn("Asha");
        Browser ravi = new Browser().signIn("Ravi");
        long filter = id(asha.send("POST", "/api/v1/me/filters", "{\"name\":\"Mine\"}").body());
        long watch = id(asha.send("POST", "/api/v1/me/watchlist", "{\"kind\":\"aircraft\",\"ref\":\"800abc\"}").body());

        assertThat(ravi.send("GET", "/api/v1/me/filters", null).body()).isEqualTo("[]");
        assertThat(ravi.send("GET", "/api/v1/me/watchlist", null).body()).isEqualTo("[]");
        assertThat(ravi.send("DELETE", "/api/v1/me/filters/" + filter, null).statusCode()).isEqualTo(404);
        assertThat(ravi.send("DELETE", "/api/v1/me/watchlist/" + watch, null).statusCode()).isEqualTo(404);
        assertThat(count("saved_filter")).isEqualTo(1);
        assertThat(count("watch_item")).isEqualTo(1);
    }

    @Test
    void changesNeedTheCsrfHeader() throws Exception {
        Browser b = new Browser().signIn("Asha");
        HttpResponse<String> r = b.http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/me/watchlist"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"kind\":\"aircraft\",\"ref\":\"800abc\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(403);
        assertThat(count("watch_item")).isZero();
    }

    @Test
    void deletingTheAccountDeletesItsSavedItems() throws Exception {
        Browser b = new Browser().signIn("Asha");
        b.send("POST", "/api/v1/me/filters", "{\"name\":\"Mine\"}");
        b.send("POST", "/api/v1/me/watchlist", "{\"kind\":\"airport\",\"ref\":\"DEL\"}");
        assertThat(b.send("DELETE", "/api/v1/me", null).statusCode()).isEqualTo(204);
        assertThat(count("saved_filter")).isZero();
        assertThat(count("watch_item")).isZero();
    }
}
