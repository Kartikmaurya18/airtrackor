package com.aerotrack.saved;

import java.time.Instant;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * An aircraft (by its ICAO 24-bit address, i.e. the airframe) or an airport (by code) on the user's watchlist.
 *
 * @param label what the user sees, e.g. the callsign or registration when added, or the airport name
 */
public record WatchItem(Long id, String kind, String ref, String label, Instant createdAt) {

    static final int MAX_LABEL = 80;
    private static final Pattern ICAO24 = Pattern.compile("~?[0-9a-f]{6}");
    private static final Pattern AIRPORT = Pattern.compile("[A-Z0-9-]{2,16}");

    /** Checks and normalises an item sent by the app. Throws IllegalArgumentException (400) when invalid. */
    static WatchItem validated(WatchItem in) {
        if (in == null || in.kind() == null || in.ref() == null) {
            throw new IllegalArgumentException("kind and ref are required");
        }
        String ref = in.ref().strip();
        switch (in.kind()) {
            case "aircraft" -> {
                ref = ref.toLowerCase(Locale.ROOT);
                if (!ICAO24.matcher(ref).matches()) {
                    throw new IllegalArgumentException("aircraft ref must be an ICAO 24-bit address (6 hex characters)");
                }
            }
            case "airport" -> {
                ref = ref.toUpperCase(Locale.ROOT);
                if (!AIRPORT.matcher(ref).matches()) {
                    throw new IllegalArgumentException("airport ref must be an airport code");
                }
            }
            default -> throw new IllegalArgumentException("kind must be 'aircraft' or 'airport'");
        }
        String label = in.label() == null ? null : in.label().strip();
        if (label != null && label.isEmpty()) {
            label = null;
        }
        if (label != null && label.length() > MAX_LABEL) {
            label = label.substring(0, MAX_LABEL);
        }
        return new WatchItem(null, in.kind(), ref, label, null);
    }
}
