package com.aerotrack.api;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.flightinfo.FlightInfoService;
import com.aerotrack.model.AircraftState;
import com.aerotrack.model.BoundingBox;
import com.aerotrack.model.TrailPoint;
import com.aerotrack.provider.AircraftProvider;
import com.aerotrack.provider.SourceInfo;
import com.aerotrack.state.StateStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/v1/aircraft")
public class AircraftController {

    private static final Pattern ICAO24 = Pattern.compile("~?[0-9a-f]{6}");
    private static final int MAX_LIMIT = 10_000;
    private static final int MAX_QUERY_LENGTH = 32;

    private final StateStore store;
    private final AircraftProvider provider;
    private final Clock clock;
    private final Duration liveFor;
    private final FlightInfoService flightInfo;

    public AircraftController(StateStore store, AircraftProvider provider, Clock clock, AeroTrackProperties props,
                              FlightInfoService flightInfo) {
        this.store = store;
        this.provider = provider;
        this.clock = clock;
        this.liveFor = props.freshness().liveFor();
        this.flightInfo = flightInfo;
    }

    /**
     * Current aircraft. {@code bbox=west,south,east,north} limits to a map area; {@code q} searches callsign,
     * ICAO24 and registration among current aircraft.
     */
    @GetMapping
    public AircraftListResponse list(@RequestParam(required = false) String bbox,
                                     @RequestParam(required = false) String q,
                                     @RequestParam(defaultValue = "5000") int limit) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT);
        }
        BoundingBox box = bbox == null || bbox.isBlank() ? null : BoundingBox.parse(bbox);
        List<AircraftState> found;
        if (q != null && !q.isBlank()) {
            if (q.length() > MAX_QUERY_LENGTH) {
                throw new IllegalArgumentException("q must be at most " + MAX_QUERY_LENGTH + " characters");
            }
            // A flight number such as "6E 5173" is also searched as its callsign (IGO5173).
            java.util.LinkedHashMap<String, AircraftState> matches = new java.util.LinkedHashMap<>();
            flightInfo.callsignFor(q).ifPresent(cs -> store.search(cs, MAX_LIMIT).forEach(s -> matches.put(s.icao24(), s)));
            store.search(q, MAX_LIMIT).forEach(s -> matches.putIfAbsent(s.icao24(), s));
            found = matches.values().stream()
                    .filter(s -> box == null || box.contains(s.lat(), s.lon()))
                    .limit(limit + 1L)
                    .toList();
        } else {
            found = store.query(box, limit + 1);
        }
        boolean truncated = found.size() > limit;
        Instant now = clock.instant();
        List<AircraftDto> dtos = found.stream().limit(limit).map(s -> AircraftDto.from(s, now, liveFor)).toList();
        return new AircraftListResponse(now, provider.info(), dtos.size(), truncated, dtos);
    }

    /** Live aircraft near a point, nearest first. radius in nautical miles (default 25, at most 250). */
    @GetMapping("/nearby")
    public NearbyResponse nearby(@RequestParam double lat, @RequestParam double lon,
                                 @RequestParam(defaultValue = "25") double radius,
                                 @RequestParam(defaultValue = "100") int limit) {
        if (!Double.isFinite(lat) || lat < -90 || lat > 90 || !Double.isFinite(lon) || lon < -180 || lon > 180) {
            throw new IllegalArgumentException("lat must be -90..90 and lon -180..180");
        }
        if (!(radius > 0 && radius <= 250)) {
            throw new IllegalArgumentException("radius must be greater than 0 and at most 250 nm");
        }
        if (limit < 1 || limit > 1000) {
            throw new IllegalArgumentException("limit must be between 1 and 1000");
        }
        Instant now = clock.instant();
        List<NearbyAircraft> found = store.nearby(lat, lon, radius, limit).stream()
                .map(n -> new NearbyAircraft(AircraftDto.from(n.aircraft(), now, liveFor),
                        Math.round(n.distanceNm() * 10) / 10.0))
                .toList();
        return new NearbyResponse(now, provider.info(), lat, lon, radius, found.size(), found);
    }

    @GetMapping("/{icao24}")
    public AircraftDetailResponse get(@PathVariable String icao24) {
        String key = icao24.toLowerCase(Locale.ROOT);
        if (!ICAO24.matcher(key).matches()) {
            throw new IllegalArgumentException("icao24 must be 6 hex characters, optionally prefixed with ~");
        }
        AircraftState s = store.get(key).orElseThrow(() -> new NotFoundException("Aircraft " + key + " is not currently tracked"));
        Instant now = clock.instant();
        return new AircraftDetailResponse(now, provider.info(), AircraftDto.from(s, now, liveFor), s.trail());
    }

    /**
     * Airline, probable flight number and usual route for the aircraft's current callsign (community data;
     * see {@link FlightInfoService}). Simulated aircraft never get real airline or route data.
     */
    @GetMapping("/{icao24}/flight")
    public FlightResponse flight(@PathVariable String icao24) {
        String key = icao24.toLowerCase(Locale.ROOT);
        if (!ICAO24.matcher(key).matches()) {
            throw new IllegalArgumentException("icao24 must be 6 hex characters, optionally prefixed with ~");
        }
        AircraftState s = store.get(key).orElseThrow(() -> new NotFoundException("Aircraft " + key + " is not currently tracked"));
        return new FlightResponse(clock.instant(), key, flightInfo.lookup(s));
    }

    public record FlightResponse(Instant serverTime, String icao24, FlightInfoService.FlightInfo flight) {
    }

    public record AircraftListResponse(Instant serverTime, SourceInfo source, int count, boolean truncated,
                                       List<AircraftDto> aircraft) {
    }

    public record NearbyAircraft(AircraftDto aircraft, double distanceNm) {
    }

    public record NearbyResponse(Instant serverTime, SourceInfo source, double lat, double lon, double radiusNm,
                                 int count, List<NearbyAircraft> aircraft) {
    }

    public record AircraftDetailResponse(Instant serverTime, SourceInfo source, AircraftDto aircraft,
                                         List<TrailPoint> trail) {
    }
}
