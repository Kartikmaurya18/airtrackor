package com.aerotrack.provider.adsbfi;

import com.aerotrack.TestProps;
import com.aerotrack.model.PositionReport;
import com.aerotrack.provider.ProviderException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Several circles asked one after another, against a fake adsb.fi on this computer. */
class AdsbFiProviderRegionsTest {

    private HttpServer server;
    private final List<Long> requestTimes = Collections.synchronizedList(new ArrayList<>());
    private final List<String> paths = Collections.synchronizedList(new ArrayList<>());
    private final Set<String> failingLats = ConcurrentHashMap.newKeySet();

    private static String aircraft(String hex, double lat, double lon) {
        return "{\"hex\":\"" + hex + "\",\"type\":\"adsb_icao\",\"flight\":\"T" + hex + "\",\"alt_baro\":30000,"
                + "\"gs\":400,\"track\":90,\"lat\":" + lat + ",\"lon\":" + lon + ",\"seen_pos\":1.0,\"seen\":1.0}";
    }

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v2/", ex -> {
            requestTimes.add(System.nanoTime());
            String path = ex.getRequestURI().getPath();
            paths.add(path);
            String lat = path.split("/")[4]; // /api/v2/lat/{lat}/lon/...
            if (failingLats.contains(lat)) {
                ex.sendResponseHeaders(503, -1);
                ex.close();
                return;
            }
            // Every region reports "shared" (seen in both circles, so it must appear once) and one aircraft of its own.
            String body = "{\"now\":1795875998.0,\"aircraft\":[" + aircraft("800001", 20, 75) + ","
                    + aircraft("80" + String.format("%04d", Math.abs(lat.hashCode()) % 10000), Double.parseDouble(lat), 75) + "]}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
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

    private AdsbFiProvider provider(String regions) {
        String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/api";
        return new AdsbFiProvider(TestProps.withAdsbFiBaseUrl(base), new AdsbFiMapper(), Clock.systemUTC(), regions);
    }

    @Test
    void asksEveryRegionAndMergesTheAnswers() throws Exception {
        List<PositionReport> reports = provider("A:19.0:72.0:100;B:28.0:77.0:100;C:13.0:77.0:100").poll();

        assertThat(paths).hasSize(3);
        assertThat(paths.get(0)).contains("/lat/19.0/").contains("/dist/100");
        assertThat(paths.get(1)).contains("/lat/28.0/");
        assertThat(paths.get(2)).contains("/lat/13.0/");
        assertThat(reports).extracting(PositionReport::icao24).doesNotHaveDuplicates();
        assertThat(reports).hasSize(4); // the shared aircraft once, plus one per region
    }

    @Test
    void neverAsksFasterThanOneRequestPerSecond() throws Exception {
        provider("A:19.0:72.0:100;B:28.0:77.0:100;C:13.0:77.0:100").poll();
        for (int i = 1; i < requestTimes.size(); i++) {
            long gapMs = (requestTimes.get(i) - requestTimes.get(i - 1)) / 1_000_000;
            assertThat(gapMs).as("gap before request " + (i + 1)).isGreaterThanOrEqualTo(1000);
        }
    }

    @Test
    void oneFailingRegionDoesNotLoseTheOthers() throws Exception {
        failingLats.add("28.0");
        List<PositionReport> reports = provider("A:19.0:72.0:100;B:28.0:77.0:100;C:13.0:77.0:100").poll();
        assertThat(reports).hasSize(3); // shared + A's + C's
    }

    @Test
    void whenEveryRegionFailsThePollFails() {
        failingLats.addAll(List.of("19.0", "28.0"));
        assertThatThrownBy(() -> provider("A:19.0:72.0:100;B:28.0:77.0:100").poll())
                .isInstanceOf(ProviderException.class).hasMessageContaining("503");
    }

    @Test
    void withoutRegionsItAsksTheSingleConfiguredCircle() throws Exception {
        provider("").poll();
        assertThat(paths).hasSize(1);
        assertThat(paths.get(0)).contains("/lat/19.0896/lon/72.8656/dist/100");
    }
}
