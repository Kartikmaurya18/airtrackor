package com.aerotrack.analytics;

import com.aerotrack.model.AircraftState;
import com.aerotrack.provider.AircraftProvider;
import com.aerotrack.state.StateStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Counts of the aircraft tracked right now, grouped four ways (type group, altitude band, registration country,
 * 1-degree map cell), plus how the totals moved over the last two hours. Everything is a count of aircraft the server
 * actually holds: nothing is extrapolated, and "unknown" is its own row instead of being spread over the others.
 */
@Component
@ConditionalOnProperty(name = "aerotrack.analytics.enabled", havingValue = "true", matchIfMissing = true)
public class AnalyticsService {

    static final int KEEP = 240;                       // 240 samples of 30 s = 2 hours
    static final Duration CACHE = Duration.ofSeconds(5);
    static final int TOP_COUNTRIES = 8;

    static final String[] ALTITUDE_BANDS = {
            "On the ground", "Below 10,000 ft", "10,000 to 19,999 ft", "20,000 to 29,999 ft", "30,000 to 39,999 ft",
            "40,000 ft and above", "Altitude not reported"};

    private final StateStore store;
    private final AircraftProvider provider;
    private final Clock clock;
    private final ArrayDeque<Activity> activity = new ArrayDeque<>();

    private Instant cachedAt;
    private Map<String, Object> cached;

    public AnalyticsService(StateStore store, AircraftProvider provider, Clock clock) {
        this.store = store;
        this.provider = provider;
        this.clock = clock;
    }

    public record Activity(long time, int total, int onGround) {
    }

    public record Count(String label, int count) {
    }

    @Scheduled(fixedRate = 30_000, initialDelay = 10_000)
    public synchronized void sampleActivity() {
        int total = 0;
        int ground = 0;
        for (AircraftState a : store.query(null, Integer.MAX_VALUE)) {
            total++;
            if (Boolean.TRUE.equals(a.onGround())) {
                ground++;
            }
        }
        activity.addLast(new Activity(clock.millis(), total, ground));
        while (activity.size() > KEEP) {
            activity.removeFirst();
        }
    }

    public synchronized Map<String, Object> overview() {
        Instant now = clock.instant();
        if (cached != null && Duration.between(cachedAt, now).compareTo(CACHE) < 0) {
            return cached;
        }
        cached = compute(store.query(null, Integer.MAX_VALUE), now);
        cachedAt = now;
        return cached;
    }

    Map<String, Object> compute(List<AircraftState> all, Instant now) {
        Map<String, Integer> byType = new LinkedHashMap<>();
        Map<String, Integer> byAltitude = new LinkedHashMap<>();
        for (String band : ALTITUDE_BANDS) {
            byAltitude.put(band, 0);
        }
        Map<String, Integer> byCountry = new LinkedHashMap<>();
        Map<String, int[]> cells = new TreeMap<>();
        int onGround = 0;

        for (AircraftState a : all) {
            byType.merge(AircraftCategories.of(a.typeCode()), 1, Integer::sum);
            byAltitude.merge(altitudeBand(a), 1, Integer::sum);
            byCountry.merge(IcaoCountries.of(a.icao24(), a.synthetic()), 1, Integer::sum);
            if (Boolean.TRUE.equals(a.onGround())) {
                onGround++;
            }
            int lat = (int) Math.floor(a.lat());
            int lon = (int) Math.floor(a.lon());
            cells.computeIfAbsent(lat + "," + lon, k -> new int[]{lat, lon, 0})[2]++;
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("serverTime", now.toString());
        out.put("source", Map.of("id", provider.id(), "synthetic", provider.info().synthetic()));
        out.put("total", all.size());
        out.put("onGround", onGround);
        out.put("airborne", all.size() - onGround);
        out.put("byType", sorted(byType, true));
        out.put("byAltitude", fixedOrder(byAltitude));
        out.put("byCountry", countries(byCountry));
        List<Map<String, Integer>> cellList = new ArrayList<>();
        for (int[] c : cells.values()) {
            cellList.add(Map.of("lat", c[0], "lon", c[1], "count", c[2]));
        }
        out.put("cells", cellList);
        out.put("activity", new ArrayList<>(activity));
        out.put("activityIntervalSec", 30);
        return out;
    }

    static String altitudeBand(AircraftState a) {
        if (Boolean.TRUE.equals(a.onGround())) {
            return ALTITUDE_BANDS[0];
        }
        Integer alt = a.altitudeBaroFt();
        if (alt == null) {
            return ALTITUDE_BANDS[6];
        }
        if (alt < 10_000) return ALTITUDE_BANDS[1];
        if (alt < 20_000) return ALTITUDE_BANDS[2];
        if (alt < 30_000) return ALTITUDE_BANDS[3];
        if (alt < 40_000) return ALTITUDE_BANDS[4];
        return ALTITUDE_BANDS[5];
    }

    /** Biggest first; the "not reported" and "other" rows go last whatever their size, so they never look like a winner. */
    private static List<Count> sorted(Map<String, Integer> counts, boolean unknownLast) {
        List<Count> list = new ArrayList<>();
        counts.forEach((k, v) -> list.add(new Count(k, v)));
        list.sort(Comparator
                .comparingInt((Count c) -> unknownLast && isUnknownRow(c.label()) ? 1 : 0)
                .thenComparing(Comparator.comparingInt(Count::count).reversed())
                .thenComparing(Count::label));
        return list;
    }

    private static boolean isUnknownRow(String label) {
        return label.equals(AircraftCategories.NOT_REPORTED) || label.equals(AircraftCategories.OTHER)
                || label.equals(IcaoCountries.OTHER) || label.equals(IcaoCountries.NON_ICAO)
                || label.equals(IcaoCountries.SIMULATED);
    }

    private static List<Count> fixedOrder(Map<String, Integer> counts) {
        List<Count> list = new ArrayList<>();
        counts.forEach((k, v) -> list.add(new Count(k, v)));
        return list;
    }

    /** The biggest countries, then everything smaller folded into one row. Rows that are not a country stay separate. */
    private static List<Count> countries(Map<String, Integer> counts) {
        List<Count> real = new ArrayList<>();
        List<Count> special = new ArrayList<>();
        counts.forEach((k, v) -> (isUnknownRow(k) ? special : real).add(new Count(k, v)));
        real.sort(Comparator.comparingInt(Count::count).reversed().thenComparing(Count::label));
        List<Count> out = new ArrayList<>(real.subList(0, Math.min(TOP_COUNTRIES, real.size())));
        int rest = real.stream().skip(TOP_COUNTRIES).mapToInt(Count::count).sum();
        if (rest > 0) {
            out.add(new Count("Smaller countries combined", rest));
        }
        special.sort(Comparator.comparingInt(Count::count).reversed());
        out.addAll(special);
        return out;
    }
}
