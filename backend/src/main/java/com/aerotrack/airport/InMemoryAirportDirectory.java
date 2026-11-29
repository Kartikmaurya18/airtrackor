package com.aerotrack.airport;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.BoundingBox;
import com.aerotrack.util.CsvReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Airports and runways held in memory, for servers without a database (Render's free plan). Loaded from
 * OurAirports (public domain) on a background thread after startup; until then, or if the download fails, there
 * are simply no airports. India has a few hundred airports, so plain list scans are fast enough.
 */
@Component
@ConditionalOnExpression("${aerotrack.airports.in-memory:false} and !${aerotrack.airports.enabled:false}")
public class InMemoryAirportDirectory implements AirportDirectory {

    private static final Logger log = LoggerFactory.getLogger(InMemoryAirportDirectory.class);
    private static final Comparator<Airport> BIGGEST_FIRST =
            Comparator.comparingInt((Airport a) -> AirportDirectory.typeRank(a.type())).thenComparing(Airport::name);

    private final AeroTrackProperties.Airports cfg;
    private final ResourceLoader resources;
    private volatile Data data = new Data(List.of(), Map.of());

    private record Data(List<Airport> airports, Map<String, List<Runway>> runwaysByAirport) {
    }

    public InMemoryAirportDirectory(AeroTrackProperties props, ResourceLoader resources) {
        this.cfg = props.airports();
        this.resources = resources;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void loadInBackground() {
        Thread.ofVirtual().name("airport-load").start(() -> {
            try {
                load();
                log.info("Loaded {} airports ({}) into memory", data.airports().size(), cfg.countries());
            } catch (Exception e) {
                log.warn("Airport load failed; no airports until the next start: {}", e.toString());
            }
        });
    }

    /** Loads airports, then their runways, from the configured locations; replaces what was loaded before. */
    public void load() throws IOException, InterruptedException {
        Set<String> countries = Set.copyOf(cfg.countries());
        Set<String> types = Set.copyOf(cfg.types());
        List<Airport> airports = new ArrayList<>();
        try (InputStream in = AirportImporter.open(cfg.csvUrl(), resources);
             CsvReader csv = new CsvReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            Map<String, Integer> col = header(csv);
            List<String> row;
            while (col != null && (row = csv.next()) != null) {
                Airport a = AirportImporter.parse(row, col);
                if (a != null && countries.contains(a.isoCountry()) && types.contains(a.type())) {
                    airports.add(a);
                }
            }
        }
        airports.sort(BIGGEST_FIRST);
        Set<String> idents = new java.util.HashSet<>();
        airports.forEach(a -> idents.add(a.ident()));

        Map<String, List<Runway>> runways = new HashMap<>();
        try (InputStream in = AirportImporter.open(cfg.runwaysCsvUrl(), resources);
             CsvReader csv = new CsvReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            Map<String, Integer> col = header(csv);
            List<String> row;
            while (col != null && (row = csv.next()) != null) {
                Runway r = AirportImporter.parseRunway(row, col);
                if (r != null && !r.closed() && idents.contains(r.airportIdent())) {
                    runways.computeIfAbsent(r.airportIdent(), k -> new ArrayList<>()).add(r);
                }
            }
        }
        Comparator<Runway> longestFirst = Comparator.comparing(Runway::lengthFt,
                Comparator.nullsLast(Comparator.reverseOrder()));
        runways.replaceAll((k, list) -> list.stream().sorted(longestFirst).toList());
        data = new Data(List.copyOf(airports), Map.copyOf(runways));
    }

    @Override
    public List<Airport> search(String query, int limit) {
        String q = query.trim().toUpperCase(Locale.ROOT);
        // Airports are already biggest-first, so a stable sort on "exact code match" keeps that order within groups.
        return data.airports().stream()
                .filter(a -> isCode(a, q) || contains(a.name(), q) || contains(a.municipality(), q))
                .sorted(Comparator.comparingInt(a -> isCode(a, q) ? 0 : 1))
                .limit(limit)
                .toList();
    }

    @Override
    public List<Airport> inBox(BoundingBox b, int limit) {
        return data.airports().stream()
                .filter(a -> a.lat() >= b.south() && a.lat() <= b.north() && a.lon() >= b.west() && a.lon() <= b.east())
                .limit(limit)
                .toList();
    }

    @Override
    public Optional<Airport> byCode(String code) {
        String c = code.trim().toUpperCase(Locale.ROOT);
        return data.airports().stream().filter(a -> isCode(a, c)).findFirst();
    }

    @Override
    public List<Runway> runways(String airportIdent) {
        return data.runwaysByAirport().getOrDefault(airportIdent, List.of());
    }

    private static boolean isCode(Airport a, String c) {
        return c.equals(a.iataCode()) || c.equals(a.icaoCode()) || c.equals(a.ident());
    }

    private static boolean contains(String field, String upperQuery) {
        return field != null && field.toUpperCase(Locale.ROOT).contains(upperQuery);
    }

    private static Map<String, Integer> header(CsvReader csv) throws IOException {
        List<String> header = csv.next();
        if (header == null) {
            return null;
        }
        Map<String, Integer> col = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            col.put(header.get(i).trim().toLowerCase(Locale.ROOT), i);
        }
        return col;
    }

    /** For tests. */
    Stream<Airport> all() {
        return data.airports().stream();
    }
}
