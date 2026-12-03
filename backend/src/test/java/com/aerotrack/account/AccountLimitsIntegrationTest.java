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

/** Per-account change limit and the cap on the number of accounts, against a real server and database. */
@Testcontainers
@ActiveProfiles("db")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "aerotrack.ingest.enabled=false",
        "aerotrack.weather.enabled=false",
        "aerotrack.airports.import-on-start=false",
        "aerotrack.history.enabled=false",
        "aerotrack.auth.dev-login=true",
        "aerotrack.rate-limit.enabled=true",
        "aerotrack.rate-limit.requests-per-minute=6000",   // the per-address limit is not what is tested here
        "aerotrack.rate-limit.burst=1000",
        "aerotrack.accounts.writes-per-minute=60",
        "aerotrack.accounts.write-burst=3",
        "aerotrack.accounts.max-users=2",
})
class AccountLimitsIntegrationTest {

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

        HttpResponse<String> signIn(String name) throws Exception {
            send("GET", "/api/v1/me", null);
            return send("POST", "/api/v1/auth/dev-login", "{\"name\":\"" + name + "\"}");
        }
    }

    @BeforeEach
    void clean() {
        jdbc.sql("DELETE FROM app_user").update();
        jdbc.sql("DELETE FROM spring_session").update();
    }

    @Test
    void anAccountCanOnlyMakeSoManyChangesAtOnce() throws Exception {
        Browser asha = new Browser();
        assertThat(asha.signIn("Asha").statusCode()).isEqualTo(200);
        for (int i = 0; i < 3; i++) {
            assertThat(asha.send("POST", "/api/v1/me/filters", "{\"name\":\"f" + i + "\"}").statusCode()).isEqualTo(200);
        }
        HttpResponse<String> limited = asha.send("POST", "/api/v1/me/filters", "{\"name\":\"one too many\"}");
        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.headers().firstValue("Retry-After")).isPresent();
        assertThat(limited.body()).contains("this account");

        // Reading is not limited, and the other account has its own allowance.
        for (int i = 0; i < 10; i++) {
            assertThat(asha.send("GET", "/api/v1/me/filters", null).statusCode()).isEqualTo(200);
        }
        Browser ravi = new Browser();
        assertThat(ravi.signIn("Ravi").statusCode()).isEqualTo(200);
        assertThat(ravi.send("POST", "/api/v1/me/filters", "{\"name\":\"mine\"}").statusCode()).isEqualTo(200);
        assertThat(jdbc.sql("SELECT count(*) FROM saved_filter").query(Long.class).single()).isEqualTo(4);
    }

    @Test
    void noNewAccountsBeyondTheLimitButExistingOnesStillSignIn() throws Exception {
        assertThat(new Browser().signIn("Asha").statusCode()).isEqualTo(200);
        assertThat(new Browser().signIn("Ravi").statusCode()).isEqualTo(200);

        HttpResponse<String> third = new Browser().signIn("Meera");
        assertThat(third.statusCode()).isEqualTo(409);
        assertThat(third.body()).contains("limit of accounts");
        assertThat(jdbc.sql("SELECT count(*) FROM app_user").query(Long.class).single()).isEqualTo(2);

        assertThat(new Browser().signIn("Asha").statusCode()).isEqualTo(200); // a returning user
    }
}
