package com.aerotrack.airport;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.util.CsvReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ResourceLoader;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Imports airports from OurAirports (public domain; credit requested) once, when the airport table is empty.
 * Runs on a background thread after startup so a slow or failed download never blocks the app; on failure
 * the map simply has no airports until the next start.
 */
@Component
@ConditionalOnProperty(name = "aerotrack.airports.enabled", havingValue = "true")
public class AirportImporter {

    private static final Logger log = LoggerFactory.getLogger(AirportImporter.class);
    private static final int BATCH = 500;
    private static final String UPSERT = """
            INSERT INTO airport (id, ident, type, name, icao_code, iata_code, municipality, iso_country, iso_region,
                elevation_ft, scheduled_service, lat, lon, location, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, now())
            ON CONFLICT (id) DO UPDATE SET ident = excluded.ident, type = excluded.type, name = excluded.name,
                icao_code = excluded.icao_code, iata_code = excluded.iata_code, municipality = excluded.municipality,
                iso_country = excluded.iso_country, iso_region = excluded.iso_region,
                elevation_ft = excluded.elevation_ft, scheduled_service = excluded.scheduled_service,
                lat = excluded.lat, lon = excluded.lon, location = excluded.location, updated_at = now()""";

    private final AirportRepository repository;
    private final JdbcTemplate jdbc;
    private final ResourceLoader resources;
    private final AeroTrackProperties.Airports cfg;

    public AirportImporter(AirportRepository repository, JdbcTemplate jdbc, ResourceLoader resources,
                           AeroTrackProperties props) {
        this.repository = repository;
        this.jdbc = jdbc;
        this.resources = resources;
        this.cfg = props.airports();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void importIfEmpty() {
        if (!cfg.importOnStart()) {
            return;
        }
        Thread.ofVirtual().name("airport-import").start(() -> {
            try {
                if (repository.count() > 0) {
                    return;
                }
                int n = importFrom(cfg.csvUrl());
                log.info("Imported {} airports ({}) from {}", n, cfg.countries(), cfg.csvUrl());
            } catch (Exception e) {
                log.warn("Airport import failed; the map will have no airports until the next start: {}", e.toString());
            }
        });
    }

    /** Imports matching rows from a CSV at an http(s), file: or classpath: location. Returns rows imported. */
    public int importFrom(String location) throws IOException, InterruptedException {
        try (InputStream in = open(location);
             CsvReader csv = new CsvReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            return importCsv(csv);
        }
    }

    int importCsv(CsvReader csv) throws IOException {
        List<String> header = csv.next();
        if (header == null) {
            return 0;
        }
        Map<String, Integer> col = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            col.put(header.get(i).trim().toLowerCase(Locale.ROOT), i);
        }
        Set<String> countries = Set.copyOf(cfg.countries());
        Set<String> types = Set.copyOf(cfg.types());
        List<Airport> batch = new ArrayList<>(BATCH);
        int total = 0;
        List<String> row;
        while ((row = csv.next()) != null) {
            Airport a = parse(row, col);
            if (a != null && countries.contains(a.isoCountry()) && types.contains(a.type())) {
                batch.add(a);
                if (batch.size() == BATCH) {
                    total += write(batch);
                    batch.clear();
                }
            }
        }
        return total + write(batch);
    }

    public static Airport parse(List<String> row, Map<String, Integer> col) {
        try {
            String icao = blankToNull(get(row, col, "icao_code"));
            if (icao == null) {
                String gps = blankToNull(get(row, col, "gps_code"));
                icao = gps != null && gps.matches("[A-Z]{4}") ? gps : null; // older files: gps_code holds the ICAO code
            }
            String elevation = blankToNull(get(row, col, "elevation_ft"));
            return new Airport(
                    Long.parseLong(get(row, col, "id").trim()),
                    get(row, col, "ident").trim(),
                    get(row, col, "type").trim(),
                    get(row, col, "name").trim(),
                    icao,
                    blankToNull(get(row, col, "iata_code")),
                    blankToNull(get(row, col, "municipality")),
                    get(row, col, "iso_country").trim(),
                    blankToNull(get(row, col, "iso_region")),
                    elevation == null ? null : (int) Math.round(Double.parseDouble(elevation)),
                    "yes".equalsIgnoreCase(get(row, col, "scheduled_service").trim()),
                    Double.parseDouble(get(row, col, "latitude_deg").trim()),
                    Double.parseDouble(get(row, col, "longitude_deg").trim()));
        } catch (RuntimeException e) {
            return null; // malformed row: skip it
        }
    }

    private int write(List<Airport> batch) {
        if (batch.isEmpty()) {
            return 0;
        }
        jdbc.batchUpdate(UPSERT, batch, batch.size(), (ps, a) -> {
            ps.setLong(1, a.id());
            ps.setString(2, a.ident());
            ps.setString(3, a.type());
            ps.setString(4, a.name());
            ps.setString(5, a.icaoCode());
            ps.setString(6, a.iataCode());
            ps.setString(7, a.municipality());
            ps.setString(8, a.isoCountry());
            ps.setString(9, a.isoRegion());
            ps.setObject(10, a.elevationFt(), java.sql.Types.INTEGER);
            ps.setBoolean(11, a.scheduledService());
            ps.setDouble(12, a.lat());
            ps.setDouble(13, a.lon());
            ps.setDouble(14, a.lon());
            ps.setDouble(15, a.lat());
        });
        return batch.size();
    }

    private InputStream open(String location) throws IOException, InterruptedException {
        if (location.startsWith("http://") || location.startsWith("https://")) {
            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
                    .followRedirects(HttpClient.Redirect.NORMAL).build();
            HttpResponse<InputStream> res = http.send(HttpRequest.newBuilder(URI.create(location))
                    .timeout(Duration.ofSeconds(60)).header("User-Agent", "aerotrack-prototype").GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            if (res.statusCode() != 200) {
                res.body().close();
                throw new IOException("HTTP " + res.statusCode() + " from " + location);
            }
            return res.body();
        }
        return resources.getResource(location).getInputStream();
    }

    private static String get(List<String> row, Map<String, Integer> col, String name) {
        Integer i = col.get(name);
        return i == null || i >= row.size() ? "" : row.get(i);
    }

    private static String blankToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
