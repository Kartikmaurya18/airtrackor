package com.aerotrack.api;

import com.aerotrack.airport.Airport;
import com.aerotrack.airport.AirportDirectory;
import com.aerotrack.airportstatus.AirportStatusService;
import com.aerotrack.provider.AircraftProvider;
import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.BoundingBox;
import com.aerotrack.state.StateStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** Airport search and airport pages (HLD: Phase 3). Airport data: OurAirports, public domain. */
@RestController
@RequestMapping("/api/v1/airports")
public class AirportController {

    public static final String ATTRIBUTION = "Airport data: OurAirports (public domain)";
    private static final double AREA_RADIUS_NM = 30;
    private static final int MAX_LIMIT = 500;

    private final ObjectProvider<AirportDirectory> repository;
    private final StateStore store;
    private final Clock clock;
    private final Duration liveFor;
    private final AirportStatusService statusService;
    private final AircraftProvider provider;

    public AirportController(ObjectProvider<AirportDirectory> repository, StateStore store, Clock clock,
                             AeroTrackProperties props, AirportStatusService statusService,
                             AircraftProvider provider) {
        this.repository = repository;
        this.store = store;
        this.clock = clock;
        this.liveFor = props.freshness().liveFor();
        this.statusService = statusService;
        this.provider = provider;
    }

    /**
     * "How is this airport doing right now?": holding, arrivals and departures, go-arounds, runway in use and the
     * weather report. Estimated from live positions; not official.
     */
    @GetMapping("/{code}/status")
    public AirportStatusService.AirportStatus status(@PathVariable String code) {
        if (code.length() > 16) {
            throw new IllegalArgumentException("code is too long");
        }
        AirportDirectory repo = repo();
        Airport a = repo.byCode(code).orElseThrow(() -> new NotFoundException("No airport with code " + code));
        return statusService.status(a, repo.runways(a.ident()), provider.info().synthetic());
    }

    /** Search by code, name or city ({@code q}), or list airports in a map area ({@code bbox=west,south,east,north}). */
    @GetMapping
    public AirportListResponse list(@RequestParam(required = false) String q,
                                    @RequestParam(required = false) String bbox,
                                    @RequestParam(defaultValue = "50") int limit) {
        AirportDirectory repo = repo();
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT);
        }
        List<Airport> airports;
        if (q != null && !q.isBlank()) {
            if (q.length() > 64) {
                throw new IllegalArgumentException("q must be at most 64 characters");
            }
            airports = repo.search(q, limit);
        } else if (bbox != null && !bbox.isBlank()) {
            airports = repo.inBox(BoundingBox.parse(bbox), limit);
        } else {
            throw new IllegalArgumentException("Give q (search) or bbox (map area)");
        }
        return new AirportListResponse(airports.size(), ATTRIBUTION, airports);
    }

    /** One airport plus the live aircraft within 30 nm. */
    @GetMapping("/{code}")
    public AirportDetailResponse get(@PathVariable String code) {
        if (code.length() > 16) {
            throw new IllegalArgumentException("code is too long");
        }
        Airport a = repo().byCode(code).orElseThrow(() -> new NotFoundException("No airport with code " + code));
        Instant now = clock.instant();
        List<StateStore.Nearby> near = store.nearby(a.lat(), a.lon(), AREA_RADIUS_NM, Integer.MAX_VALUE);
        long onGround = near.stream().filter(n -> Boolean.TRUE.equals(n.aircraft().onGround())).count();
        List<AircraftController.NearbyAircraft> closest = near.stream().limit(25)
                .map(n -> new AircraftController.NearbyAircraft(AircraftDto.from(n.aircraft(), now, liveFor),
                        Math.round(n.distanceNm() * 10) / 10.0))
                .toList();
        return new AirportDetailResponse(now, ATTRIBUTION, a,
                new LiveArea(AREA_RADIUS_NM, near.size(), onGround, near.size() - onGround, closest));
    }

    private AirportDirectory repo() {
        AirportDirectory repo = repository.getIfAvailable();
        if (repo == null) {
            throw new FeatureDisabledException("Airports are not enabled on this server (start it with the db profile, or set aerotrack.airports.in-memory=true).");
        }
        return repo;
    }

    public record AirportListResponse(int count, String attribution, List<Airport> airports) {
    }

    public record LiveArea(double radiusNm, int aircraft, long onGround, long airborne,
                           List<AircraftController.NearbyAircraft> closest) {
    }

    public record AirportDetailResponse(Instant serverTime, String attribution, Airport airport, LiveArea live) {
    }
}
