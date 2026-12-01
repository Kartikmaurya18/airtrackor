package com.aerotrack.alert;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * "Tell me when this aircraft ...": takes off, lands, appears (starts being tracked again after being out of
 * coverage), or comes within radiusNm of an airport.
 *
 * @param userId owner; never sent to the browser (see {@link #view()})
 */
public record AlertRule(Long id, Long userId, String kind, String icao24, String label, String airportCode,
                        String airportName, Double airportLat, Double airportLon, Double radiusNm,
                        Instant createdAt, Instant lastFiredAt) {

    public static final List<String> KINDS = List.of("takeoff", "landing", "appears", "near_airport");
    static final double MIN_RADIUS_NM = 2;
    static final double MAX_RADIUS_NM = 100;
    static final int MAX_LABEL = 80;
    private static final Pattern ICAO24 = Pattern.compile("~?[0-9a-f]{6}");
    private static final Pattern AIRPORT = Pattern.compile("[A-Z0-9-]{2,16}");

    /** What the app sends to create a rule. */
    public record New(String kind, String icao24, String label, String airportCode, Double radiusNm) {
    }

    /** What the API returns: the rule without its owner. */
    public record View(long id, String kind, String icao24, String label, String airportCode, String airportName,
                       Double radiusNm, Instant createdAt, Instant lastFiredAt) {
    }

    View view() {
        return new View(id, kind, icao24, label, airportCode, airportName, radiusNm, createdAt, lastFiredAt);
    }

    /** Checks and normalises a new rule (airport position is filled in by the controller). */
    static New validated(New in) {
        if (in == null || in.kind() == null || !KINDS.contains(in.kind())) {
            throw new IllegalArgumentException("kind must be one of " + KINDS);
        }
        String icao24 = in.icao24() == null ? "" : in.icao24().strip().toLowerCase(Locale.ROOT);
        if (!ICAO24.matcher(icao24).matches()) {
            throw new IllegalArgumentException("icao24 must be an ICAO 24-bit address (6 hex characters)");
        }
        String label = in.label() == null || in.label().isBlank() ? null : in.label().strip();
        if (label != null && label.length() > MAX_LABEL) {
            label = label.substring(0, MAX_LABEL);
        }
        String airport = null;
        Double radius = null;
        if (in.kind().equals("near_airport")) {
            airport = in.airportCode() == null ? "" : in.airportCode().strip().toUpperCase(Locale.ROOT);
            if (!AIRPORT.matcher(airport).matches()) {
                throw new IllegalArgumentException("airportCode is required for near_airport");
            }
            radius = in.radiusNm() == null ? 10.0 : in.radiusNm();
            if (radius.isNaN() || radius < MIN_RADIUS_NM || radius > MAX_RADIUS_NM) {
                throw new IllegalArgumentException("radiusNm must be between " + (int) MIN_RADIUS_NM + " and " + (int) MAX_RADIUS_NM);
            }
        }
        return new New(in.kind(), icao24, label, airport, radius);
    }
}
