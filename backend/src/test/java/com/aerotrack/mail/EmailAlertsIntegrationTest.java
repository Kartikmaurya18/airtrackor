package com.aerotrack.mail;

import com.aerotrack.alert.AlertEngine;
import com.aerotrack.model.PositionReport;
import com.aerotrack.state.StateStore;
import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetup;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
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
 * E-mail alerts end to end against a real SMTP server (GreenMail): opting in, the alert e-mail with its
 * unsubscribe link and headers, unsubscribing (link, tampered link, one-click POST), and no e-mail without opt-in.
 */
@Testcontainers
@ActiveProfiles("db")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "aerotrack.ingest.enabled=false",
        "aerotrack.weather.enabled=false",
        "aerotrack.airports.import-on-start=false",
        "aerotrack.history.enabled=false",
        "aerotrack.auth.dev-login=true",
        "aerotrack.mail.from=alerts@aerotrack.test",
        "aerotrack.mail.public-url=https://aerotrack.test/",
        "aerotrack.mail.unsubscribe-secret=0123456789abcdef0123456789abcdef-integration",
})
class EmailAlertsIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer DB = new PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:18-3.6").asCompatibleSubstituteFor("postgres"));

    static final GreenMail SMTP = new GreenMail(new ServerSetup(0, "127.0.0.1", ServerSetup.PROTOCOL_SMTP));

    static {
        SMTP.start();
    }

    @DynamicPropertySource
    static void mail(DynamicPropertyRegistry registry) {
        registry.add("spring.mail.host", () -> "127.0.0.1");
        registry.add("spring.mail.port", () -> SMTP.getSmtp().getPort());
    }

    @AfterAll
    static void stopSmtp() {
        SMTP.stop();
    }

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

        Browser signIn(String name, String email) throws Exception {
            send("GET", "/api/v1/me", null);
            String body = "{\"name\":\"" + name + "\"" + (email == null ? "" : ",\"email\":\"" + email + "\"") + "}";
            assertThat(send("POST", "/api/v1/auth/dev-login", body).statusCode()).isEqualTo(200);
            return this;
        }
    }

    @BeforeEach
    void clean() throws Exception {
        jdbc.sql("DELETE FROM app_user").update();
        jdbc.sql("DELETE FROM spring_session").update();
        SMTP.purgeEmailFromAllMailboxes();
    }

    private Instant lastPosition = Instant.EPOCH;

    private void position(String icao24, Boolean onGround, Integer alt) {
        Instant now = Instant.now();
        if (!now.isAfter(lastPosition)) {
            now = lastPosition.plusMillis(1);
        }
        lastPosition = now;
        store.apply(new PositionReport(icao24, "TST123", null, null, 19.09, 72.87, alt, onGround, 150.0, 90.0, null, null,
                now, now, now, "test", "adsb", false));
    }

    /** Ground, then airborne, as the alert checks would see it: a take-off alert fires. */
    private void takeOff(String icao24) {
        position(icao24, true, null);
        engine.check();
        engine.check();
        position(icao24, null, 1200);
        engine.check();
        engine.check();
    }

    private void land(String icao24) {
        position(icao24, true, null);
        engine.check();
        engine.check();
    }

    private boolean emailAlerts(String name) {
        return jdbc.sql("SELECT email_alerts FROM app_user WHERE display_name = ?").param(name).query(Boolean.class).single();
    }

    private MimeMessage onlyMail() throws Exception {
        assertThat(SMTP.waitForIncomingEmail(10_000, 1)).as("an e-mail arrives").isTrue();
        assertThat(SMTP.getReceivedMessages()).hasSize(1);
        return SMTP.getReceivedMessages()[0];
    }

    private String link(MimeMessage m) throws Exception {
        Matcher match = Pattern.compile("https://aerotrack\\.test(/api/v1/unsubscribe\\?u=\\d+&t=[A-Za-z0-9_-]+)")
                .matcher(m.getContent().toString());
        assertThat(match.find()).as("unsubscribe link in the body").isTrue();
        return match.group(1);
    }

    @Test
    void theAppKnowsThatEmailAlertsExistAndWhoHasThemOn() throws Exception {
        Browser b = new Browser().signIn("Asha", "asha@example.test");
        assertThat(b.send("GET", "/api/v1/me", null).body()).contains("\"emailAlertsAvailable\":true", "\"emailAlerts\":false");
        assertThat(b.send("PUT", "/api/v1/me/email-alerts", "{\"enabled\":true}").body()).contains("\"enabled\":true");
        assertThat(b.send("GET", "/api/v1/me", null).body()).contains("\"emailAlerts\":true");
        assertThat(b.send("PUT", "/api/v1/me/email-alerts", "{\"enabled\":false}").statusCode()).isEqualTo(200);
        assertThat(b.send("GET", "/api/v1/me", null).body()).contains("\"emailAlerts\":false");
    }

    @Test
    void optInNeedsASignInAnAddressAndTheCsrfHeader() throws Exception {
        Browser anonymous = new Browser();
        anonymous.send("GET", "/api/v1/me", null);
        assertThat(anonymous.send("PUT", "/api/v1/me/email-alerts", "{\"enabled\":true}").statusCode()).isEqualTo(401);

        Browser noAddress = new Browser().signIn("Ravi", null);
        assertThat(noAddress.send("PUT", "/api/v1/me/email-alerts", "{\"enabled\":true}").statusCode()).isEqualTo(400);
        assertThat(noAddress.send("PUT", "/api/v1/me/email-alerts", "{}").statusCode()).isEqualTo(400);

        Browser b = new Browser().signIn("Asha", "asha@example.test");
        HttpResponse<String> noCsrf = b.http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/me/email-alerts"))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString("{\"enabled\":true}")).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(noCsrf.statusCode()).isEqualTo(403);
        assertThat(emailAlerts("Asha")).isFalse();
    }

    @Test
    void anAlertIsEmailedToAnAccountThatOptedIn() throws Exception {
        Browser b = new Browser().signIn("Asha", "asha@example.test");
        b.send("PUT", "/api/v1/me/email-alerts", "{\"enabled\":true}");
        b.send("POST", "/api/v1/me/alerts", "{\"kind\":\"takeoff\",\"icao24\":\"8b0001\",\"label\":\"My flight\"}");
        takeOff("8b0001");

        MimeMessage mail = onlyMail();
        assertThat(mail.getSubject()).isEqualTo("AeroTrack alert: My flight took off");
        assertThat(mail.getAllRecipients()[0].toString()).isEqualTo("asha@example.test");
        assertThat(mail.getFrom()[0].toString()).contains("alerts@aerotrack.test");
        String body = mail.getContent().toString();
        assertThat(body).contains("My flight took off", "https://aerotrack.test", "IST");
        assertThat(mail.getHeader("List-Unsubscribe")[0]).startsWith("<https://aerotrack.test/api/v1/unsubscribe?u=");
        assertThat(mail.getHeader("List-Unsubscribe-Post")[0]).isEqualTo("List-Unsubscribe=One-Click");
        // The same alert is in the app too.
        assertThat(b.send("GET", "/api/v1/me/alerts/events", null).body()).contains("My flight took off");
    }

    @Test
    void noEmailWithoutOptIn() throws Exception {
        Browser b = new Browser().signIn("Asha", "asha@example.test"); // never turned e-mail alerts on
        b.send("POST", "/api/v1/me/alerts", "{\"kind\":\"takeoff\",\"icao24\":\"8b0002\"}");
        takeOff("8b0002");
        assertThat(b.send("GET", "/api/v1/me/alerts/events", null).body()).contains("took off"); // in the app
        assertThat(SMTP.waitForIncomingEmail(2_000, 1)).isFalse();
    }

    @Test
    void theUnsubscribeLinkTurnsEmailOffAndATamperedOneDoesNot() throws Exception {
        Browser b = new Browser().signIn("Asha", "asha@example.test");
        b.send("PUT", "/api/v1/me/email-alerts", "{\"enabled\":true}");
        b.send("POST", "/api/v1/me/alerts", "{\"kind\":\"takeoff\",\"icao24\":\"8b0003\"}");
        b.send("POST", "/api/v1/me/alerts", "{\"kind\":\"landing\",\"icao24\":\"8b0003\"}");
        takeOff("8b0003");
        String link = link(onlyMail());

        // Someone else's or altered link does nothing.
        Browser stranger = new Browser();
        String tampered = link.substring(0, link.length() - 3) + "abc";
        assertThat(stranger.send("GET", tampered, null).statusCode()).isEqualTo(400);
        assertThat(stranger.send("GET", link.replaceFirst("u=\\d+", "u=999999"), null).statusCode()).isEqualTo(400);
        assertThat(emailAlerts("Asha")).isTrue();

        // The real link works without signing in.
        HttpResponse<String> ok = stranger.send("GET", link, null);
        assertThat(ok.statusCode()).isEqualTo(200);
        assertThat(ok.headers().firstValue("Content-Type").orElse("")).contains("text/html");
        assertThat(ok.body()).contains("You are unsubscribed");
        assertThat(emailAlerts("Asha")).isFalse();

        // From now on a landing alert reaches the app but not the mailbox.
        SMTP.purgeEmailFromAllMailboxes();
        land("8b0003");
        assertThat(b.send("GET", "/api/v1/me/alerts/events", null).body()).contains("landed");
        assertThat(SMTP.waitForIncomingEmail(2_000, 1)).isFalse();
    }

    @Test
    void oneClickUnsubscribeFromTheMailAppWorksWithoutOurCsrfToken() throws Exception {
        Browser b = new Browser().signIn("Asha", "asha@example.test");
        b.send("PUT", "/api/v1/me/email-alerts", "{\"enabled\":true}");
        b.send("POST", "/api/v1/me/alerts", "{\"kind\":\"takeoff\",\"icao24\":\"8b0004\"}");
        takeOff("8b0004");
        String link = link(onlyMail());

        HttpResponse<String> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + link))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("List-Unsubscribe=One-Click")).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(emailAlerts("Asha")).isFalse();
    }

    @Test
    void anAliceCannotUnsubscribeBobWithHerOwnToken() throws Exception {
        Browser alice = new Browser().signIn("Alice", "alice@example.test");
        Browser bob = new Browser().signIn("Bob", "bob@example.test");
        alice.send("PUT", "/api/v1/me/email-alerts", "{\"enabled\":true}");
        bob.send("PUT", "/api/v1/me/email-alerts", "{\"enabled\":true}");
        long aliceId = jdbc.sql("SELECT id FROM app_user WHERE display_name = 'Alice'").query(Long.class).single();
        long bobId = jdbc.sql("SELECT id FROM app_user WHERE display_name = 'Bob'").query(Long.class).single();
        String aliceToken = UnsubscribeToken.sign("0123456789abcdef0123456789abcdef-integration", aliceId);

        assertThat(new Browser().send("GET", "/api/v1/unsubscribe?u=" + bobId + "&t=" + aliceToken, null).statusCode())
                .isEqualTo(400);
        assertThat(emailAlerts("Bob")).isTrue();
    }
}
