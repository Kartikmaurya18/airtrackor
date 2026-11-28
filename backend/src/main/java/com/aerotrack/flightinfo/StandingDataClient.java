package com.aerotrack.flightinfo;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.util.CsvReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads CSV files from Virtual Radar Server's standing-data repository (CC0) by relative path, e.g.
 * {@code routes/schema-01/I/IGO-all.csv}. Files are cached in memory for the configured time; a missing file
 * (404) is cached as empty. The base can be an https URL or a classpath:/file: location (tests).
 */
@Component
public class StandingDataClient {

    private static final Logger log = LoggerFactory.getLogger(StandingDataClient.class);
    private static final Duration FAILURE_RETRY = Duration.ofMinutes(5);

    /** Rows without the header; empty if the file does not exist. */
    public record CsvFile(List<String> header, List<List<String>> rows) {
        static final CsvFile EMPTY = new CsvFile(List.of(), List.of());
    }

    private record Cached(Instant expires, CsvFile file) {
    }

    private final AeroTrackProperties.FlightInfo cfg;
    private final ResourceLoader resources;
    private final Clock clock;
    private final HttpClient http;
    private final ConcurrentHashMap<String, Cached> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    public StandingDataClient(AeroTrackProperties props, ResourceLoader resources, Clock clock) {
        this.cfg = props.flightInfo();
        this.resources = resources;
        this.clock = clock;
        this.http = HttpClient.newBuilder().connectTimeout(cfg.timeout())
                .followRedirects(HttpClient.Redirect.NORMAL).build();
    }

    /**
     * Returns the parsed file, from cache when fresh. Empty if the file does not exist; Optional.empty() if it
     * could not be fetched right now (network error), so callers can say "unavailable" rather than "not found".
     */
    public Optional<CsvFile> get(String path) {
        Cached hit = cache.get(path);
        if (hit != null && hit.expires().isAfter(clock.instant())) {
            return Optional.of(hit.file());
        }
        synchronized (locks.computeIfAbsent(path, p -> new Object())) {
            hit = cache.get(path);
            if (hit != null && hit.expires().isAfter(clock.instant())) {
                return Optional.of(hit.file());
            }
            try {
                CsvFile file = fetch(path);
                cache.put(path, new Cached(clock.instant().plus(cfg.cacheTtl()), file));
                return Optional.of(file);
            } catch (IOException | RuntimeException e) {
                log.warn("Standing data {} unavailable: {}", path, e.toString());
                if (hit != null) { // keep serving the stale copy for a while
                    cache.put(path, new Cached(clock.instant().plus(FAILURE_RETRY), hit.file()));
                    return Optional.of(hit.file());
                }
                return Optional.empty();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
        }
    }

    private CsvFile fetch(String path) throws IOException, InterruptedException {
        String base = cfg.baseUrl().endsWith("/") ? cfg.baseUrl() : cfg.baseUrl() + "/";
        String location = base + path;
        String body;
        if (location.startsWith("http://") || location.startsWith("https://")) {
            HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(location))
                    .timeout(cfg.timeout()).header("User-Agent", "aerotrack-prototype").GET().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() == 404) {
                return CsvFile.EMPTY;
            }
            if (res.statusCode() != 200) {
                throw new IOException("HTTP " + res.statusCode());
            }
            body = res.body();
        } else {
            Resource r = resources.getResource(location);
            if (!r.exists()) {
                return CsvFile.EMPTY;
            }
            try (InputStream in = r.getInputStream()) {
                body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        return parse(body);
    }

    static CsvFile parse(String body) throws IOException {
        try (CsvReader csv = new CsvReader(new StringReader(body))) {
            List<String> header = csv.next();
            if (header == null) {
                return CsvFile.EMPTY;
            }
            List<List<String>> rows = new ArrayList<>();
            List<String> row;
            while ((row = csv.next()) != null) {
                if (!(row.size() == 1 && row.getFirst().isBlank())) {
                    rows.add(row);
                }
            }
            return new CsvFile(header, rows);
        }
    }
}
