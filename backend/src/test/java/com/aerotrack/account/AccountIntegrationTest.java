package com.aerotrack.account;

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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Accounts against a real server and database, with a cookie-keeping HTTP client like a browser: test login,
 * CSRF cookie and header, sessions stored in PostgreSQL, sign-out, deletion, and the redirect to Google.
 */
@Testcontainers
@ActiveProfiles("db")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "aerotrack.ingest.enabled=false",
        "aerotrack.weather.enabled=false",
        "aerotrack.airports.import-on-start=false",
        "aerotrack.history.enabled=false",
        "aerotrack.auth.dev-login=true",
        "aerotrack.auth.google-client-id=test-client-id",
        "aerotrack.auth.google-client-secret=test-secret",
})
class AccountIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer DB = new PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:18-3.6").asCompatibleSubstituteFor("postgres"));

    @LocalServerPort
    int port;
    @Autowired
    JdbcClient jdbc;

    /** One browser: keeps its cookies, sends the CSRF header like the web app does. */
    final class Browser {
        final CookieManager cookies = new CookieManager();
        final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies)
                .followRedirects(HttpClient.Redirect.NEVER).build();

        HttpResponse<String> send(String method, String path, String json, boolean withCsrf) throws Exception {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
            if (withCsrf) {
                b.header("X-XSRF-TOKEN", cookie("XSRF-TOKEN"));
            }
            if (json != null) {
                b.header("Content-Type", "application/json");
            }
            b.method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
            return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        }

        String me() throws Exception {
            return send("GET", "/api/v1/me", null, false).body();
        }

        void signIn(String name) throws Exception {
            me(); // gets the CSRF cookie
            HttpResponse<String> r = send("POST", "/api/v1/auth/dev-login", "{\"name\":\"" + name + "\"}", true);
            assertThat(r.statusCode()).isEqualTo(200);
        }

        String cookie(String name) {
            return cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals(name))
                    .map(HttpCookie::getValue).findFirst().orElse("");
        }
    }

    @BeforeEach
    void clean() {
        jdbc.sql("DELETE FROM app_user").update();
        jdbc.sql("DELETE FROM spring_session").update();
    }

    private long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    @Test
    void visitorsGetSignInOptionsAndACsrfCookieButNoSession() throws Exception {
        Browser b = new Browser();
        HttpResponse<String> r = b.send("GET", "/api/v1/me", null, false);
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("\"accountsAvailable\":true", "\"user\":null", "\"id\":\"google\"", "\"id\":\"dev\"");
        assertThat(b.cookie("XSRF-TOKEN")).isNotEmpty();
        assertThat(b.cookie("AEROTRACK_SESSION")).isEmpty();
        assertThat(count("spring_session")).isZero();
    }

    @Test
    void stateChangingRequestsNeedTheCsrfHeader() throws Exception {
        Browser b = new Browser();
        b.me();
        assertThat(b.send("POST", "/api/v1/auth/dev-login", "{}", false).statusCode()).isEqualTo(403);
        assertThat(b.send("DELETE", "/api/v1/me", null, false).statusCode()).isEqualTo(403);
        assertThat(count("app_user")).isZero();
    }

    @Test
    void sessionIsStoredInTheDatabaseWithSafeCookieSettings() throws Exception {
        Browser b = new Browser();
        b.me();
        HttpResponse<String> r = b.send("POST", "/api/v1/auth/dev-login", "{\"name\":\"Asha\"}", true);
        String setCookie = r.headers().allValues("Set-Cookie").stream()
                .filter(c -> c.startsWith("AEROTRACK_SESSION=")).findFirst().orElseThrow();
        assertThat(setCookie).contains("HttpOnly", "SameSite=Lax", "Max-Age=2592000");
        assertThat(count("spring_session")).isEqualTo(1);
        assertThat(b.me()).contains("\"name\":\"Asha\"", "\"provider\":\"dev\"");
    }

    @Test
    void signOutEndsTheSession() throws Exception {
        Browser b = new Browser();
        b.signIn("Asha");
        assertThat(b.send("POST", "/api/v1/auth/logout", null, true).statusCode()).isEqualTo(204);
        assertThat(b.me()).contains("\"user\":null");
        assertThat(count("app_user")).isEqualTo(1); // signing out keeps the account
    }

    @Test
    void signingInAgainKeepsOneAccount() throws Exception {
        new Browser().signIn("Asha");
        new Browser().signIn("Asha");
        assertThat(count("app_user")).isEqualTo(1);
    }

    @Test
    void deletingTheAccountRemovesItAndEndsEverySession() throws Exception {
        Browser phone = new Browser();
        Browser laptop = new Browser();
        phone.signIn("Ravi");
        laptop.signIn("Ravi");
        assertThat(count("spring_session")).isEqualTo(2);

        assertThat(laptop.send("DELETE", "/api/v1/me", null, true).statusCode()).isEqualTo(204);

        assertThat(count("app_user")).isZero();
        assertThat(count("spring_session")).isZero();
        assertThat(phone.me()).contains("\"user\":null");
        assertThat(phone.send("DELETE", "/api/v1/me", null, true).statusCode()).isEqualTo(401);
    }

    @Test
    void googleSignInRedirectsToGoogleWithOurCallback() throws Exception {
        HttpResponse<String> r = new Browser().send("GET", SecurityConfig.GOOGLE_START, null, false);
        assertThat(r.statusCode()).isEqualTo(302);
        String location = r.headers().firstValue("Location").orElseThrow();
        assertThat(location).startsWith("https://accounts.google.com/o/oauth2/v2/auth")
                .contains("client_id=test-client-id")
                .contains("redirect_uri=http://localhost:" + port + "/api/v1/auth/oauth2/code/google")
                .contains("scope=openid%20profile%20email");
    }

    @Test
    void basicCredentialsOfAPasswordProtectedSiteAreIgnored() throws Exception {
        HttpResponse<String> r = new Browser().http.send(HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/v1/me"))
                .header("Authorization", "Basic YWVyb3RyYWNrOnNlY3JldA==").build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("\"user\":null");
    }
}
