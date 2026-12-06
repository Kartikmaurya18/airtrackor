package com.aerotrack.history;

import com.aerotrack.state.ChangeDispatcher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real PostgreSQL 18 + PostGIS in Docker (Testcontainers). Full path: synthetic source -> state -> dispatcher ->
 * sampler -> writer -> partitioned table -> REST. Needs Docker running.
 */
@Testcontainers
@ActiveProfiles("db")
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "aerotrack.synthetic.aircraft-count=20",
        "aerotrack.synthetic.radius-nm=40",
        "aerotrack.airports.csv-url=classpath:airports/sample.csv",
        "aerotrack.airports.runways-csv-url=classpath:airports/runways-sample.csv",
        "aerotrack.weather.enabled=false",
        "aerotrack.history.flush-interval=200ms",
})
class PersistenceIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer DB = new PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:18-3.6").asCompatibleSubstituteFor("postgres"));

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    HistoryWriter writer;
    @Autowired
    ChangeDispatcher dispatcher;
    @Autowired
    com.aerotrack.airport.AirportImporter importer;

    private void awaitTrue(java.util.function.BooleanSupplier condition, int seconds) throws InterruptedException {
        long end = System.nanoTime() + seconds * 1_000_000_000L;
        while (System.nanoTime() < end) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("Condition not met within " + seconds + " s");
    }

    @Test
    void flightAnalyticsAreWorkedOutFromStoredPositions() throws Exception {
        awaitTrue(() -> jdbc.sql("SELECT count(*) FROM airport").query(Long.class).single() > 0, 20);
        Instant now = Instant.now();
        // On the ground at Mumbai (VABB), then climbing north, one stored position every 5 minutes.
        double[][] track = {
                {-30, 19.0887, 72.8679, 0, 1, 0}, {-25, 19.0887, 72.8679, 0, 1, 0},
                {-20, 19.5, 72.9, 20000, 0, 300}, {-15, 20.0, 72.9, 30000, 0, 360}, {-10, 20.5, 72.9, 35000, 0, 420}};
        for (double[] t : track) {
            jdbc.sql("""
                    INSERT INTO aircraft_position (icao24, position_time, lat, lon, location, altitude_baro_ft, on_ground,
                        ground_speed_kt, source, synthetic)
                    VALUES ('f2aaaa', ?, ?, ?, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, ?, ?, ?, 'synthetic', true)""")
                    .params(java.sql.Timestamp.from(now.plus((long) t[0], ChronoUnit.MINUTES)), t[1], t[2], t[2], t[1],
                            (int) t[3], t[4] == 1, t[5])
                    .update();
        }

        mvc.perform(get("/api/v1/aircraft/f2aaaa/analytics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.simulated").value(true))
                .andExpect(jsonPath("$.stats.points").value(5))
                .andExpect(jsonPath("$.stats.coveragePct").value(100))
                .andExpect(jsonPath("$.stats.maxAltitudeFt").value(35000))
                .andExpect(jsonPath("$.stats.distanceNm").value(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.greaterThan(80.0), org.hamcrest.Matchers.lessThan(90.0))))
                .andExpect(jsonPath("$.stats.departure.airportCode").value("BOM"))
                .andExpect(jsonPath("$.stats.arrival.airportCode").doesNotExist())
                .andExpect(jsonPath("$.stats.arrival.note").value(org.hamcrest.Matchers.containsString("ends in the air")));
        mvc.perform(get("/api/v1/aircraft/f2bbbb/analytics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stats.points").value(0))
                .andExpect(jsonPath("$.stats.distanceNm").doesNotExist());
        mvc.perform(get("/api/v1/aircraft/nothex/analytics")).andExpect(status().isBadRequest());
    }

    @Test
    void migrationCreatesDailyPartitionsAroundToday() {
        List<String> parts = jdbc.sql("""
                SELECT c.relname FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid
                JOIN pg_class p ON p.oid = i.inhparent WHERE p.relname = 'aircraft_position' ORDER BY 1""")
                .query(String.class).list();
        assertThat(parts).hasSizeGreaterThanOrEqualTo(4); // yesterday .. today + 2
    }

    @Test
    void retentionDropsOnlyOldPartitions() {
        jdbc.sql("SELECT aerotrack_ensure_position_partitions(20, 0)").query(Integer.class).single();
        int dropped = jdbc.sql("SELECT aerotrack_drop_position_partitions(7)").query(Integer.class).single();
        assertThat(dropped).isEqualTo(13); // days 20 through 8 back; today - 7 onward is kept
        Integer remaining = jdbc.sql("SELECT count(*) FROM pg_class WHERE relname ~ '^aircraft_position_[0-9]{8}$'")
                .query(Integer.class).single();
        assertThat(remaining).isEqualTo(8 + 2); // today-7 .. today, plus two days ahead
    }

    @Test
    void importsOnlyMatchingCountriesAndTypes() throws Exception {
        awaitTrue(() -> jdbc.sql("SELECT count(*) FROM airport").query(Long.class).single() > 0, 20);
        // Of the 7 rows: the heliport, the US airport and the closed strip are skipped.
        assertThat(jdbc.sql("SELECT count(*) FROM airport").query(Long.class).single()).isEqualTo(4);
        assertThat(importer.importFrom("classpath:airports/sample.csv")).isEqualTo(4); // re-import is an upsert
        assertThat(jdbc.sql("SELECT count(*) FROM airport").query(Long.class).single()).isEqualTo(4);

        mvc.perform(get("/api/v1/airports").param("q", "bom"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.airports[0].icaoCode").value("VABB"))
                .andExpect(jsonPath("$.attribution").value("Airport data: OurAirports (public domain)"));
        mvc.perform(get("/api/v1/airports").param("q", "mumbai"))
                .andExpect(jsonPath("$.count").value(2))
                .andExpect(jsonPath("$.airports[0].type").value("large_airport")); // biggest first
        mvc.perform(get("/api/v1/airports").param("q", "old\" field"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/airports").param("bbox", "72,18,74,20"))
                .andExpect(jsonPath("$.count").value(2));
        mvc.perform(get("/api/v1/airports/VABB"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.airport.name").value("Chhatrapati Shivaji Maharaj International Airport"))
                .andExpect(jsonPath("$.live.radiusNm").value(30.0))
                .andExpect(jsonPath("$.live.aircraft").isNumber());
        mvc.perform(get("/api/v1/airports/XXXX")).andExpect(status().isNotFound());

        // Runways: only those of imported airports (the KJFK row in the sample is skipped).
        awaitTrue(() -> jdbc.sql("SELECT count(*) FROM runway").query(Long.class).single() > 0, 20);
        assertThat(jdbc.sql("SELECT count(*) FROM runway").query(Long.class).single()).isEqualTo(2);
        mvc.perform(get("/api/v1/airports/BOM/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.airport").value("BOM"))
                .andExpect(jsonPath("$.level").exists())
                .andExpect(jsonPath("$.method").value(org.hamcrest.Matchers.containsString("not official")));
    }

    @Test
    void recordsSampledHistoryFromTheLivePath() throws Exception {
        awaitTrue(() -> jdbc.sql("SELECT count(*) FROM aircraft_position").query(Long.class).single() >= 20, 30);
        String icao = jdbc.sql("SELECT icao24 FROM aircraft_position ORDER BY position_time LIMIT 1")
                .query(String.class).single();

        mvc.perform(get("/api/v1/aircraft/" + icao + "/history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.icao24").value(icao))
                .andExpect(jsonPath("$.points[0].synthetic").value(true))
                .andExpect(jsonPath("$.storedSources[0]").value("synthetic"));
        mvc.perform(get("/api/v1/aircraft/" + icao + "/history").param("limit", "1"))
                .andExpect(jsonPath("$.count").value(1));
        mvc.perform(get("/api/v1/aircraft/" + icao + "/history")
                        .param("from", "2026-01-01T00:00:00Z").param("to", "2026-01-03T00:00:00Z"))
                .andExpect(status().isBadRequest()); // more than 24 h
    }

    @Test
    void playbackRangeAndAreaReturnRecordedPositions() throws Exception {
        awaitTrue(() -> jdbc.sql("SELECT count(*) FROM aircraft_position").query(Long.class).single() >= 20, 30);
        Instant newest = jdbc.sql("SELECT max(position_time) FROM aircraft_position")
                .query(java.sql.Timestamp.class).single().toInstant();

        mvc.perform(get("/api/v1/history/range"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.oldest").isNotEmpty())
                .andExpect(jsonPath("$.newest").isNotEmpty())
                .andExpect(jsonPath("$.currentSource").value("synthetic"))
                .andExpect(jsonPath("$.recording").value(true));

        String from = newest.minusSeconds(600).toString();
        String to = newest.plusSeconds(1).toString();
        mvc.perform(get("/api/v1/history/area").param("bbox", "70,16,76,22").param("from", from).param("to", to))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fields[0]").value("icao24"))
                .andExpect(jsonPath("$.count").value(org.hamcrest.Matchers.greaterThanOrEqualTo(20)))
                .andExpect(jsonPath("$.rows[0][0]").isString())
                .andExpect(jsonPath("$.rows[0][1]").isNumber());
        // An area with no aircraft, a window over 30 minutes, and an area too large are handled.
        mvc.perform(get("/api/v1/history/area").param("bbox", "0,0,1,1").param("from", from).param("to", to))
                .andExpect(jsonPath("$.count").value(0));
        mvc.perform(get("/api/v1/history/area").param("bbox", "70,16,76,22")
                        .param("from", newest.minusSeconds(3600).toString()).param("to", to))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/history/area").param("bbox", "0,0,90,10").param("from", from).param("to", to))
                .andExpect(status().isBadRequest());
    }

    @Test
    void failedWritesAreRecordedAsAGap() {
        Instant noPartition = Instant.parse("2001-01-01T00:00:00Z"); // no partition exists for this day
        writer.flush(List.of(new HistoryRow("abcdef", noPartition, 19, 72, null, null, null, null, null, null,
                "synthetic", true)));
        writer.flush(List.of(new HistoryRow("abcdef", Instant.now().truncatedTo(ChronoUnit.MILLIS), 19, 72, null,
                null, null, null, null, null, "synthetic", true)));
        Long gaps = jdbc.sql("SELECT count(*) FROM history_gap WHERE gap_start = ?")
                .param(java.sql.Timestamp.from(noPartition)).query(Long.class).single();
        assertThat(gaps).isEqualTo(1);
    }

    @Test
    void nearbyUsesLiveState() throws Exception {
        dispatcher.dispatch();
        mvc.perform(get("/api/v1/aircraft/nearby").param("lat", "19.0896").param("lon", "72.8656").param("radius", "60"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").isNumber());
        mvc.perform(get("/api/v1/aircraft/nearby").param("lat", "19").param("lon", "72").param("radius", "999"))
                .andExpect(status().isBadRequest());
    }
}
