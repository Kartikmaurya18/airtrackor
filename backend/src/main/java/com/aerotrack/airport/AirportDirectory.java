package com.aerotrack.airport;

import com.aerotrack.model.BoundingBox;

import java.util.List;
import java.util.Optional;

/**
 * Airport and runway lookups. Two implementations: {@link AirportRepository} (PostgreSQL/PostGIS, "db" profile)
 * and {@link InMemoryAirportDirectory} (no database, e.g. Render's free plan). Both give the same answers.
 */
public interface AirportDirectory {

    /** Exact code matches first (IATA, ICAO, ident), then name or city matches; bigger airports first. */
    List<Airport> search(String query, int limit);

    /** Airports inside a map area, biggest first (so a limit keeps the important ones). */
    List<Airport> inBox(BoundingBox box, int limit);

    /** By IATA, ICAO or OurAirports ident (case-insensitive); prefers the largest match. */
    Optional<Airport> byCode(String code);

    /** Open runways of an airport, by OurAirports ident (e.g. VABB), longest first. */
    List<Runway> runways(String airportIdent);

    /** Size order used everywhere: large, medium, small, other. */
    static int typeRank(String type) {
        return switch (type) {
            case "large_airport" -> 0;
            case "medium_airport" -> 1;
            case "small_airport" -> 2;
            default -> 3;
        };
    }
}
