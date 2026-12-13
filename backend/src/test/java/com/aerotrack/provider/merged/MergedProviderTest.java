package com.aerotrack.provider.merged;

import com.aerotrack.TestProps;
import com.aerotrack.model.PositionReport;
import com.aerotrack.provider.ProviderException;
import com.aerotrack.provider.adsbfi.AdsbFiMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The merge rules, the second source's own slower schedule, and the adsb.lol client against a local stub. */
class MergedProviderTest {

    static final class ManualClock extends Clock {
        Instant now = Instant.parse("2026-12-04T06:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    static PositionReport report(String icao24, String source, Instant at) {
        Double lat = at == null ? null : 19.0;
        return new PositionReport(icao24, "X", null, null, lat, lat == null ? null : 72.0, 1000, null, 200.0, 90.0,
                null, null, at, at, Instant.EPOCH, source, "adsb", false);
    }

    final ManualClock clock = new ManualClock();

    static List<String> describe(List<PositionReport> reports) {
        return reports.stream().map(r -> r.icao24() + ":" + r.source()).toList();
    }

    @Test
    void thePrimaryWinsAndTheSecondOnlyFillsGaps() {
        SourceMerger merger = new SourceMerger(Duration.ofSeconds(15));
        Instant t = clock.now;
        List<PositionReport> out = merger.merge(
                List.of(report("aaaaaa", "adsb.fi", t)),
                List.of(report("aaaaaa", "adsb.lol", t),                    // primary has it now: dropped
                        report("bbbbbb", "adsb.lol", t),                    // only the second sees it: kept
                        report("cccccc", "adsb.lol", null)),                // no position: dropped
                t);
        assertThat(describe(out)).containsExactly("aaaaaa:adsb.fi", "bbbbbb:adsb.lol");
    }

    @Test
    void theSecondTakesOverOnlyAfterThePrimaryHasBeenSilentForTheHoldOff() {
        SourceMerger merger = new SourceMerger(Duration.ofSeconds(15));
        Instant t = clock.now;
        merger.merge(List.of(report("aaaaaa", "adsb.fi", t)), List.of(), t);

        Instant soon = t.plusSeconds(10);
        assertThat(merger.merge(List.of(), List.of(report("aaaaaa", "adsb.lol", soon)), soon)).isEmpty();
        Instant later = t.plusSeconds(15);
        assertThat(describe(merger.merge(List.of(), List.of(report("aaaaaa", "adsb.lol", later)), later)))
                .containsExactly("aaaaaa:adsb.lol");
    }

    @Test
    void oldMemoryIsForgotten() {
        SourceMerger merger = new SourceMerger(Duration.ofSeconds(15));
        Instant t = clock.now;
        merger.merge(List.of(report("aaaaaa", "adsb.fi", t)), List.of(), t);
        assertThat(merger.remembered()).isEqualTo(1);
        merger.merge(List.of(), List.of(), t.plus(Duration.ofMinutes(11)));
        assertThat(merger.remembered()).isZero();
    }

    @Test
    void theSecondSourceIsAskedOnItsOwnSlowerSchedule() throws Exception {
        int[] first = {0};
        int[] second = {0};
        MergedProvider provider = new MergedProvider(() -> { first[0]++; return List.of(); },
                () -> { second[0]++; return List.of(); },
                Duration.ofSeconds(5), Duration.ofMinutes(3), Duration.ofSeconds(15), clock);
        for (int i = 0; i < 72; i++) { // six minutes of 5-second polls
            provider.poll();
            clock.now = clock.now.plusSeconds(5);
        }
        assertThat(first[0]).isEqualTo(72);
        assertThat(second[0]).isEqualTo(2);
    }

    @Test
    void aFailingSecondSourceNeverStopsTheFirstAndItsRetryAfterIsRespected() throws Exception {
        int[] second = {0};
        MergedProvider provider = new MergedProvider(() -> List.of(report("aaaaaa", "adsb.fi", clock.now)),
                () -> {
                    second[0]++;
                    throw new ProviderException("HTTP 429", new RuntimeException(), Duration.ofMinutes(30));
                },
                Duration.ofSeconds(5), Duration.ofMinutes(3), Duration.ofSeconds(15), clock);

        assertThat(describe(provider.poll())).containsExactly("aaaaaa:adsb.fi");
        clock.now = clock.now.plus(Duration.ofMinutes(10));
        provider.poll();
        assertThat(second[0]).as("not asked again before Retry-After").isEqualTo(1);
        clock.now = clock.now.plus(Duration.ofMinutes(21));
        provider.poll();
        assertThat(second[0]).isEqualTo(2);
    }

    @Test
    void aSlowSecondSourceNeverHoldsUpTheMap() throws Exception {
        List<Runnable> waiting = new ArrayList<>(); // the request is "under way" until the test runs it
        int[] second = {0};
        MergedProvider provider = new MergedProvider(() -> List.of(report("aaaaaa", "adsb.fi", clock.now)),
                Duration.ofSeconds(5), clock,
                List.of(new MergedProvider.Secondary("OpenSky", "aerotrack.opensky.poll-interval",
                        () -> {
                            second[0]++;
                            return List.of(report("bbbbbb", "opensky", clock.now));
                        }, Duration.ofMinutes(4), Duration.ofMinutes(4), Duration.ofSeconds(15))),
                waiting::add);

        assertThat(describe(provider.poll())).containsExactly("aaaaaa:adsb.fi");
        clock.now = clock.now.plus(Duration.ofMinutes(5));
        assertThat(describe(provider.poll())).containsExactly("aaaaaa:adsb.fi");
        assertThat(waiting).as("no second request while one is under way").hasSize(1);

        waiting.getFirst().run();
        assertThat(describe(provider.poll())).containsExactly("aaaaaa:adsb.fi", "bbbbbb:opensky");
        assertThat(second[0]).isEqualTo(1);
    }

    @Test
    void aFailingPrimaryIsStillAFeedFailure() {
        MergedProvider provider = new MergedProvider(() -> { throw new ProviderException("down", new RuntimeException()); },
                List::of, Duration.ofSeconds(5), Duration.ofMinutes(3), Duration.ofSeconds(15), clock);
        assertThatThrownBy(provider::poll).isInstanceOf(ProviderException.class);
    }

    @Test
    void theQuotaIsProtectedByAMinimumInterval() {
        assertThatThrownBy(() -> new MergedProvider(List::of, List::of, Duration.ofSeconds(5), Duration.ofSeconds(30),
                Duration.ofSeconds(15), clock)).hasMessageContaining("at least 3m");
    }

    @Test
    void theClientCallsTheAreaQueryAndLabelsItsReports() throws Exception {
        List<String> requests = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestURI().getPath() + " " + exchange.getRequestHeaders().getFirst("User-Agent"));
            byte[] body = ("{\"ac\":[{\"hex\":\"801432\",\"flight\":\"IGO1440 \",\"lat\":28.5,\"lon\":77.1,\"alt_baro\":32975,"
                    + "\"seen\":0.2,\"seen_pos\":1.0}],\"now\":1}").getBytes(StandardCharsets.UTF_8);
            if (requests.size() > 1) {
                exchange.getResponseHeaders().add("Retry-After", "120");
                exchange.sendResponseHeaders(429, -1);
            } else {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
        try {
            AdsbLolProperties props = new AdsbLolProperties(true, "http://127.0.0.1:" + server.getAddress().getPort(),
                    Duration.ofMinutes(3), Duration.ofSeconds(15));
            var area = TestProps.defaults().adsbfi();
            AdsbLolClient client = new AdsbLolClient(props, area, new AdsbFiMapper(), clock);

            List<PositionReport> reports = client.poll();
            assertThat(describe(reports)).containsExactly("801432:adsb.lol");
            assertThat(reports.getFirst().callsign()).isEqualTo("IGO1440");
            assertThat(reports.getFirst().synthetic()).isFalse();
            assertThat(requests.getFirst()).startsWith("/v2/lat/").contains("/dist/").endsWith(area.userAgent());

            assertThatThrownBy(client::poll).isInstanceOfSatisfying(ProviderException.class,
                    e -> assertThat(e.retryAfter()).contains(Duration.ofSeconds(120)));
        } finally {
            server.stop(0);
        }
    }
}
