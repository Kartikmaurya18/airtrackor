package com.aerotrack;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.config.AeroTrackProperties.AdsbFi;
import com.aerotrack.config.AeroTrackProperties.Freshness;
import com.aerotrack.config.AeroTrackProperties.Realtime;
import com.aerotrack.config.AeroTrackProperties.State;
import com.aerotrack.config.AeroTrackProperties.Synthetic;
import com.aerotrack.model.PositionReport;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** Defaults matching application.yml, for plain unit tests. */
public final class TestProps {

    private TestProps() {
    }

    public static AeroTrackProperties defaults() {
        return synthetic(50, 0.0);
    }

    public static AeroTrackProperties synthetic(int count, double faultRate) {
        return withAdsbFiBaseUrl(count, faultRate, "https://opendata.adsb.fi/api");
    }

    /** Same defaults, with adsb.fi's address replaced (a fake local server in tests). */
    public static AeroTrackProperties withAdsbFiBaseUrl(String baseUrl) {
        return withAdsbFiBaseUrl(50, 0.0, baseUrl);
    }

    private static AeroTrackProperties withAdsbFiBaseUrl(int count, double faultRate, String baseUrl) {
        return new AeroTrackProperties(
                AeroTrackProperties.SourceType.SYNTHETIC,
                new Freshness(Duration.ofSeconds(15), Duration.ofSeconds(60), Duration.ofSeconds(20)),
                new State(5, 1200, Duration.ofSeconds(30)),
                new Synthetic(count, 19.0896, 72.8656, 150, Duration.ofSeconds(1), 42, faultRate, scenario(false)),
                new AdsbFi(baseUrl, 19.0896, 72.8656, 100, Duration.ofSeconds(5),
                        Duration.ofSeconds(10), "test"),
                new Realtime(Duration.ofSeconds(1), Duration.ofSeconds(10), 10, 5, Duration.ofSeconds(10), 60, 10_000, 4096, 30,
                        List.of("http://localhost:5173"), List.of(
                                new AeroTrackProperties.LodTier(5, Duration.ofSeconds(10)),
                                new AeroTrackProperties.LodTier(7, Duration.ofSeconds(3)))),
                new AeroTrackProperties.History(false, Duration.ofSeconds(10), 15, 1000, Duration.ofDays(7),
                        List.of("synthetic"), 200_000, 5000, Duration.ofSeconds(2), Duration.ofHours(24)),
                new AeroTrackProperties.Airports(false, false, false, "classpath:airports/sample.csv",
                        "classpath:airports/runways-sample.csv", List.of("IN"),
                        List.of("large_airport", "medium_airport", "small_airport")),
                new AeroTrackProperties.FlightInfo(true, "classpath:standing-data", Duration.ofHours(24),
                        Duration.ofSeconds(5)),
                new AeroTrackProperties.Weather(false, "http://localhost:1", Duration.ofMinutes(5),
                        Duration.ofSeconds(2)),
                new AeroTrackProperties.RateLimit(true, 60, 3));
    }

    /** Mumbai runway 27 scenario, as in application.yml. */
    public static AeroTrackProperties.Scenario scenario(boolean enabled) {
        return new AeroTrackProperties.Scenario(enabled, 19.0887, 72.8679, 39, 19.0889, 72.881104, 269, 6, 4, 3, 0.1);
    }

    /** A complete, valid report for one aircraft at the given position and time. */
    public static PositionReport report(String icao24, double lat, double lon, Instant positionTime) {
        return new PositionReport(icao24, "IGO552P", "VT-ABC", "A20N", lat, lon, 5000, null, 250.0, 90.0, 0, null,
                positionTime, positionTime, positionTime, "test", "adsb_icao", false);
    }
}
