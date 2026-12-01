package com.aerotrack.alert;

import com.aerotrack.model.PositionReport;
import com.aerotrack.state.StateStore;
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
import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Alerts end to end: rules through the API, the engine checking the live state store, alerts stored and polled,
 * read marks, ownership, and deletion with the account.
 */
@Testcontainers
@ActiveProfiles("db")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "aerotrack.ingest.enabled=false",
        "aerotrack.weather.enabled=false",
        "aerotrack.airports.import-on-start=false",
        "aerotrack.history.enabled=false",
        "aerotrack.auth.dev-login=true",
})
class AlertIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer DB = new PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:18-3.6").asCompatibleSubstituteFor("postgres"));

    @LocalServerPort
    int port;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    AlertEngine engine;
    @Autowired
    StateStore store;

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
        jdbc.sql("DELETE FROM airport").update();
        jdbc.sql("""
                INSERT INTO airport (id, ident, type, name, icao_code, iata_code, iso_country, lat, lon, location)
                VALUES (1, 'VABB', 'large_airport', 'Mumbai Airport', 'VABB', 'BOM', 'IN', 19.0887, 72.8679,
                        ST_MakePoint(72.8679, 19.0887)::geography)""").update();
    }

    private static long id(String json) {
        Matcher m = Pattern.compile("\"id\":(\\d+)").matcher(json);
        assertThat(m.find()).isTrue();
        return Long.parseLong(m.group(1));
    }

    private long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    private Instant lastPosition = Instant.EPOCH;

    /** A live position. Times strictly increase: two quick calls can get the same clock reading on Windows. */
    private void position(String icao24, Boolean onGround, Integer alt, double lat, double lon) {
        Instant now = Instant.now();
        if (!now.isAfter(lastPosition)) {
            now = lastPosition.plusMillis(1);
        }
        lastPosition = now;
        store.apply(new PositionReport(icao24, "TST123", null, null, lat, lon, alt, onGround, 150.0, 90.0, null, null,
                now, now, now, "test", "adsb", false));
    }

    @Test
    void needsASignedInAccount() throws Exception {
        Browser b = new Browser();
        b.send("GET", "/api/v1/me", null);
        assertThat(b.send("GET", "/api/v1/me/alerts", null).statusCode()).isEqualTo(401);
        assertThat(b.send("GET", "/api/v1/me/alerts/events", null).statusCode()).isEqualTo(401);
        assertThat(b.send("POST", "/api/v1/me/alerts", "{\"kind\":\"takeoff\",\"icao24\":\"800abc\"}").statusCode())
                .isEqualTo(401);
    }

    @Test
    void createsListsAndDeletesRules() throws Exception {
        Browser b = new Browser().signIn("Asha");
        int rulesBefore = engine.ruleCount(); // rules of earlier tests may still be in memory
        HttpResponse<String> r = b.send("POST", "/api/v1/me/alerts",
                "{\"kind\":\"near_airport\",\"icao24\":\"800ABC\",\"label\":\"AIC101\",\"airportCode\":\"bom\",\"radiusNm\":15}");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("\"icao24\":\"800abc\"", "\"airportCode\":\"BOM\"", "\"airportName\":\"Mumbai Airport\"",
                "\"radiusNm\":15.0").doesNotContain("userId", "airportLat");
        // The same rule again: one rule.
        assertThat(b.send("POST", "/api/v1/me/alerts",
                "{\"kind\":\"near_airport\",\"icao24\":\"800abc\",\"airportCode\":\"BOM\",\"radiusNm\":20}").statusCode()).isEqualTo(200);
        assertThat(b.send("POST", "/api/v1/me/alerts", "{\"kind\":\"takeoff\",\"icao24\":\"800abc\"}").statusCode()).isEqualTo(200);
        assertThat(count("alert_rule")).isEqualTo(2);
        assertThat(engine.ruleCount()).isEqualTo(rulesBefore + 2);

        assertThat(b.send("DELETE", "/api/v1/me/alerts/" + id(r.body()), null).statusCode()).isEqualTo(204);
        assertThat(b.send("GET", "/api/v1/me/alerts", null).body()).contains("takeoff").doesNotContain("near_airport");
        assertThat(engine.ruleCount()).isEqualTo(rulesBefore + 1);
    }

    @Test
    void rejectsInvalidRules() throws Exception {
        Browser b = new Browser().signIn("Asha");
        for (String bad : new String[]{
                "{\"kind\":\"explodes\",\"icao24\":\"800abc\"}",
                "{\"kind\":\"takeoff\",\"icao24\":\"nope\"}",
                "{\"kind\":\"near_airport\",\"icao24\":\"800abc\"}",
                "{\"kind\":\"near_airport\",\"icao24\":\"800abc\",\"airportCode\":\"BOM\",\"radiusNm\":500}",
                "{\"kind\":\"near_airport\",\"icao24\":\"800abc\",\"airportCode\":\"XXX\"}",
        }) {
            assertThat(b.send("POST", "/api/v1/me/alerts", bad).statusCode()).as(bad).isEqualTo(400);
        }
        assertThat(count("alert_rule")).isZero();
    }

    @Test
    void aTakeoffBecomesAnAlertTheAppCanPollAndMarkRead() throws Exception {
        Browser b = new Browser().signIn("Asha");
        b.send("POST", "/api/v1/me/alerts", "{\"kind\":\"takeoff\",\"icao24\":\"8a0001\",\"label\":\"My flight\"}");
        HttpResponse<String> first = b.send("GET", "/api/v1/me/alerts/events", null);
        assertThat(first.body()).isEqualTo("{\"events\":[],\"unread\":0}");

        position("8a0001", true, null, 19.09, 72.87);
        engine.check();
        engine.check();
        position("8a0001", null, 1200, 19.09, 72.87);
        engine.check();
        engine.check();

        // Polling with nothing newer is answered without the database: unread null = unchanged.
        String events = b.send("GET", "/api/v1/me/alerts/events?after=0", null).body();
        assertThat(events).contains("\"message\":\"My flight took off\"", "\"kind\":\"takeoff\"", "\"read\":false",
                "\"unread\":1");
        long eventId = id(events);
        assertThat(b.send("GET", "/api/v1/me/alerts/events?after=" + eventId, null).body())
                .isEqualTo("{\"events\":[],\"unread\":null}");

        assertThat(b.send("POST", "/api/v1/me/alerts/events/read", "{\"upTo\":" + eventId + "}").statusCode()).isEqualTo(204);
        assertThat(b.send("GET", "/api/v1/me/alerts/events", null).body()).contains("\"read\":true", "\"unread\":0");
    }

    @Test
    void usersOnlySeeAndChangeTheirOwnAlerts() throws Exception {
        Browser asha = new Browser().signIn("Asha");
        Browser ravi = new Browser().signIn("Ravi");
        long rule = id(asha.send("POST", "/api/v1/me/alerts", "{\"kind\":\"landing\",\"icao24\":\"8a0002\"}").body());
        position("8a0002", null, 900, 19.1, 72.9);
        engine.check();
        engine.check();
        position("8a0002", true, null, 19.1, 72.9);
        engine.check();
        engine.check();

        assertThat(ravi.send("GET", "/api/v1/me/alerts", null).body()).isEqualTo("[]");
        assertThat(ravi.send("GET", "/api/v1/me/alerts/events", null).body()).isEqualTo("{\"events\":[],\"unread\":0}");
        assertThat(ravi.send("DELETE", "/api/v1/me/alerts/" + rule, null).statusCode()).isEqualTo(404);
        assertThat(asha.send("GET", "/api/v1/me/alerts/events", null).body()).contains("landed");
    }

    @Test
    void deletingTheAccountDeletesRulesAndAlerts() throws Exception {
        Browser b = new Browser().signIn("Asha");
        b.send("POST", "/api/v1/me/alerts", "{\"kind\":\"appears\",\"icao24\":\"8a0003\"}");
        jdbc.sql("""
                INSERT INTO alert_event (user_id, rule_id, kind, icao24, message)
                SELECT user_id, id, kind, icao24, 'test' FROM alert_rule""").update();
        int before = engine.ruleCount();
        assertThat(b.send("DELETE", "/api/v1/me", null).statusCode()).isEqualTo(204);
        assertThat(count("alert_rule")).isZero();
        assertThat(count("alert_event")).isZero();
        assertThat(engine.ruleCount()).isEqualTo(before - 1);
    }

    @Test
    void changesNeedTheCsrfHeader() throws Exception {
        Browser b = new Browser().signIn("Asha");
        HttpResponse<String> r = b.http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/me/alerts"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"kind\":\"takeoff\",\"icao24\":\"800abc\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(403);
    }
}
