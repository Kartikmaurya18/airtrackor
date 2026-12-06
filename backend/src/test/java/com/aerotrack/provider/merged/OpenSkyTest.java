package com.aerotrack.provider.merged;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.PositionReport;
import com.aerotrack.provider.ProviderException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class OpenSkyTest {

    private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final Duration MAX_AGE = Duration.ofSeconds(60);

    /** A state vector: 17 positional fields (see OpenSkyMapper). */
    private static List<Object> state(String hex, String callsign, Object timePosition, Object lon, Object lat, Object altM,
                                      Object onGround, Object velocity, Object track, Object vertical, Object squawk, int src) {
        return new ArrayList<>(java.util.Arrays.asList(hex, callsign, "India", timePosition, timePosition, lon, lat, altM,
                onGround, velocity, track, vertical, null, altM, squawk, false, src, 0));
    }

    private static OpenSkyResponse response(List<Object>... states) {
        return new OpenSkyResponse(NOW.getEpochSecond(), List.of(states));
    }

    // ---------- mapper ----------

    @Test
    void convertsUnitsAndKeepsWhatIsMissingMissing() {
        PositionReport r = OpenSkyMapper.map(response(
                state("801723", "IGO552P ", NOW.minusSeconds(5).getEpochSecond(), 72.85, 19.09, 10_000.0, false, 200.0, 267.4,
                        -5.0, "2425", 0),
                state("8003B1", "", NOW.minusSeconds(5).getEpochSecond(), 73.8, 18.5, null, true, null, null, null, null, 2)),
                NOW, MAX_AGE).get(0);

        assertThat(r.icao24()).isEqualTo("801723");
        assertThat(r.callsign()).isEqualTo("IGO552P");
        assertThat(r.altitudeBaroFt()).isEqualTo(32_808);           // 10,000 m
        assertThat(r.groundSpeedKt()).isCloseTo(388.8, within(0.1)); // 200 m/s
        assertThat(r.verticalRateFpm()).isEqualTo(-984);             // -5 m/s
        assertThat(r.trackDeg()).isEqualTo(267.4);
        assertThat(r.source()).isEqualTo("OpenSky");
        assertThat(r.sourceType()).isEqualTo("adsb_icao");
        assertThat(r.positionTime()).isEqualTo(NOW.minusSeconds(5));
        assertThat(r.synthetic()).isFalse();

        PositionReport b = OpenSkyMapper.map(response(
                state("8003B1", "", NOW.minusSeconds(5).getEpochSecond(), 73.8, 18.5, null, true, null, null, null, null, 2)),
                NOW, MAX_AGE).get(0);
        assertThat(b.icao24()).isEqualTo("8003b1");
        assertThat(b.callsign()).isNull();
        assertThat(b.altitudeBaroFt()).isNull();                     // missing is not zero
        assertThat(b.groundSpeedKt()).isNull();
        assertThat(b.verticalRateFpm()).isNull();
        assertThat(b.onGround()).isTrue();
        assertThat(b.sourceType()).isEqualTo("mlat");
    }

    @Test
    void dropsWhatCouldNotBeTrustedAsLive() {
        long fresh = NOW.minusSeconds(10).getEpochSecond();
        var out = OpenSkyMapper.map(response(
                state("aaaaaa", "A", fresh, 72.0, 19.0, 1000.0, false, 100.0, 90.0, 0.0, null, 0),                 // kept
                state("bbbbbb", "B", NOW.minusSeconds(61).getEpochSecond(), 72.0, 19.0, 1.0, false, 1.0, 1.0, 0.0, null, 0), // too old
                state("cccccc", "C", null, 72.0, 19.0, 1.0, false, 1.0, 1.0, 0.0, null, 0),                         // no position time
                state("dddddd", "D", fresh, null, null, 1.0, false, 1.0, 1.0, 0.0, null, 0),                        // no position
                state("not-hex", "E", fresh, 72.0, 19.0, 1.0, false, 1.0, 1.0, 0.0, null, 0),                       // bad address
                new ArrayList<>(List.of("short"))),                                                                  // malformed
                NOW, MAX_AGE);
        assertThat(out).extracting(PositionReport::icao24).containsExactly("aaaaaa");
        assertThat(OpenSkyMapper.map(null, NOW, MAX_AGE)).isEmpty();
        assertThat(OpenSkyMapper.map(new OpenSkyResponse(1L, null), NOW, MAX_AGE)).isEmpty();
    }

    @Test
    void aPositionTimeInTheFutureIsHeldAtTheReceiveTime() {
        var r = OpenSkyMapper.map(response(
                state("aaaaaa", "A", NOW.plusSeconds(30).getEpochSecond(), 72.0, 19.0, 1.0, false, 1.0, 1.0, 0.0, null, 0)),
                NOW, MAX_AGE).get(0);
        assertThat(r.positionTime()).isEqualTo(NOW);
    }

    // ---------- quota ----------

    private static AeroTrackProperties.AdsbFi circle(int distNm) {
        return new AeroTrackProperties.AdsbFi("http://unused", 19.0896, 72.8656, distNm, Duration.ofSeconds(5),
                Duration.ofSeconds(5), "test");
    }

    private static OpenSkyProperties props(String base, String clientId, String secret, Duration interval) {
        return new OpenSkyProperties(true, base + "/api", base + "/auth/token", clientId, secret, interval,
                Duration.ofSeconds(15), MAX_AGE);
    }

    @Test
    void creditCostFollowsOpenSkysBoxSizes() {
        assertThat(OpenSkyClient.creditCost(25)).isEqualTo(1);
        assertThat(OpenSkyClient.creditCost(25.1)).isEqualTo(2);
        assertThat(OpenSkyClient.creditCost(100)).isEqualTo(2);
        assertThat(OpenSkyClient.creditCost(400)).isEqualTo(3);
        assertThat(OpenSkyClient.creditCost(401)).isEqualTo(4);
    }

    @Test
    void theIntervalProtectsTheDaysCredits() {
        // 250 nm around Mumbai is about 73 square degrees: 2 credits a request.
        var anonymous = new OpenSkyClient(props("http://x", "", "", Duration.ofMinutes(10)), circle(250), CLOCK);
        assertThat(anonymous.minInterval()).isEqualTo(Duration.ofMinutes(8));   // 400 x 0.9 / 2 = 180 requests a day
        var signedIn = new OpenSkyClient(props("http://x", "id", "secret", Duration.ofMinutes(1)), circle(250), CLOCK);
        assertThat(signedIn.minInterval()).isEqualTo(Duration.ofSeconds(48));   // 4,000 x 0.9 / 2 = 1,800 a day
        // A small circle is cheaper (1 credit), so it may be asked twice as often.
        var small = new OpenSkyClient(props("http://x", "", "", Duration.ofMinutes(10)), circle(100), CLOCK);
        assertThat(small.minInterval()).isEqualTo(Duration.ofMinutes(4));
    }

    @Test
    void anIntervalThatWouldRunOutOfCreditsIsRefused() {
        var client = new OpenSkyClient(props("http://x", "", "", Duration.ofMinutes(1)), circle(250), CLOCK);
        var second = new MergedProvider.Secondary("OpenSky", "aerotrack.opensky.poll-interval", client::poll,
                Duration.ofMinutes(1), client.minInterval(), Duration.ofSeconds(15));
        assertThatThrownBy(() -> new MergedProvider(List::of, Duration.ofSeconds(5), CLOCK, List.of(second)))
                .hasMessageContaining("aerotrack.opensky.poll-interval must be at least 8m");
    }

    // ---------- the client against a fake OpenSky ----------

    private HttpServer server;
    private final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    private final List<String> authHeaders = Collections.synchronizedList(new ArrayList<>());
    private volatile int apiStatus = 200;
    private volatile int tokenStatus = 200;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/states/all", ex -> {
            requests.add(ex.getRequestURI().getRawQuery());
            authHeaders.add(String.valueOf(ex.getRequestHeaders().getFirst("Authorization")));
            if (apiStatus != 200) {
                ex.getResponseHeaders().add("X-Rate-Limit-Retry-After-Seconds", "3600");
                ex.sendResponseHeaders(apiStatus, -1);
                ex.close();
                return;
            }
            long t = NOW.minusSeconds(3).getEpochSecond();
            String body = "{\"time\":" + NOW.getEpochSecond() + ",\"states\":[[\"800abc\",\"AIC101  \",\"India\"," + t + "," + t
                    + ",72.9,19.1,9000.0,false,220.0,90.0,0.0,null,9100.0,\"1234\",false,0,0]]}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.getResponseHeaders().add("X-Rate-Limit-Remaining", "358");
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        server.createContext("/auth/token", ex -> {
            requests.add("TOKEN " + new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (tokenStatus != 200) {
                ex.sendResponseHeaders(tokenStatus, -1);
                ex.close();
                return;
            }
            byte[] bytes = "{\"access_token\":\"tok-123\",\"expires_in\":1800}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test
    void anonymousRequestAsksTheBoxAroundTheCircleWithoutSigningIn() throws Exception {
        var client = new OpenSkyClient(props(base(), "", "", Duration.ofMinutes(10)), circle(100), CLOCK);
        List<PositionReport> reports = client.poll();

        assertThat(reports).hasSize(1);
        assertThat(reports.get(0).icao24()).isEqualTo("800abc");
        assertThat(reports.get(0).source()).isEqualTo("OpenSky");
        assertThat(requests).hasSize(1);
        assertThat(requests.get(0)).contains("lamin=17.4229").contains("lamax=20.7563").contains("lomin=").contains("lomax=");
        assertThat(authHeaders).containsExactly("null");
    }

    @Test
    void signedInRequestGetsATokenOnceAndReusesIt() throws Exception {
        var client = new OpenSkyClient(props(base(), "my-id", "my-secret", Duration.ofMinutes(1)), circle(100), CLOCK);
        client.poll();
        client.poll();

        List<String> token = requests.stream().filter(r -> r.startsWith("TOKEN")).toList();
        assertThat(token).hasSize(1);
        assertThat(token.get(0)).contains("grant_type=client_credentials").contains("client_id=my-id");
        assertThat(authHeaders).containsExactly("Bearer tok-123", "Bearer tok-123");
    }

    @Test
    void aRefusalKeepsItsRetryAfter() {
        apiStatus = 429;
        var client = new OpenSkyClient(props(base(), "", "", Duration.ofMinutes(10)), circle(100), CLOCK);
        assertThatThrownBy(client::poll).isInstanceOfSatisfying(ProviderException.class, e -> {
            assertThat(e.getMessage()).contains("OpenSky HTTP 429");
            assertThat(e.retryAfter()).contains(Duration.ofHours(1));
        });
    }

    @Test
    void aFailedSignInNeverRevealsTheSecret() {
        tokenStatus = 401;
        var client = new OpenSkyClient(props(base(), "my-id", "very-secret-value", Duration.ofMinutes(1)), circle(100), CLOCK);
        assertThatThrownBy(client::poll).isInstanceOf(ProviderException.class)
                .hasMessageContaining("sign-in failed: HTTP 401")
                .satisfies(e -> {
                    assertThat(e.getMessage()).doesNotContain("very-secret-value");
                    assertThat(String.valueOf(e.getCause())).doesNotContain("very-secret-value");
                });
    }

    @Test
    void aMumbaiSizedCircleCostsTwoCredits() throws Exception {
        // A Mumbai-sized circle (250 nm) stays inside the 2-credit band.
        var client = new OpenSkyClient(props(base(), "", "", Duration.ofMinutes(10)), circle(250), CLOCK);
        assertThat(client.poll()).hasSize(1);
        assertThat(Map.of("cost", OpenSkyClient.creditCost(OpenSkyClient.boxAround(19.0896, 72.8656, 250).squareDegrees())))
                .containsEntry("cost", 2);
    }

    private static List<OpenSkyClient.Box> fiveCities() {
        return List.of(OpenSkyClient.boxAround(28.5665, 77.1031, 250), OpenSkyClient.boxAround(19.0896, 72.8656, 250),
                OpenSkyClient.boxAround(13.1986, 77.7066, 250), OpenSkyClient.boxAround(12.9941, 80.1709, 250),
                OpenSkyClient.boxAround(22.6547, 88.4467, 250));
    }

    @Test
    void fiveCitiesCostTenCreditsACycleSoTheIntervalGrowsAccordingly() {
        var signedIn = new OpenSkyClient(props("http://x", "id", "secret", Duration.ofMinutes(5)), circle(250), fiveCities(), CLOCK);
        assertThat(signedIn.minInterval()).isEqualTo(Duration.ofMinutes(4));    // 4000 x 0.9 / 10 = 360 cycles a day
        var anonymous = new OpenSkyClient(props("http://x", "", "", Duration.ofMinutes(60)), circle(250), fiveCities(), CLOCK);
        assertThat(anonymous.minInterval()).isEqualTo(Duration.ofMinutes(40));  // 400 x 0.9 / 10 = 36 cycles a day
    }

    @Test
    void severalAreasAreAskedOneByOneAndAnAircraftSeenTwiceAppearsOnce() throws Exception {
        var client = new OpenSkyClient(props(base(), "", "", Duration.ofMinutes(60)), circle(250), fiveCities(), CLOCK);
        List<PositionReport> reports = client.poll();
        assertThat(requests).hasSize(5);
        assertThat(reports).hasSize(1);
    }
}
