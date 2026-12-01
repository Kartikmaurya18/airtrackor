package com.aerotrack.saved;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A named map filter. Every condition is optional; the map applies them together (AND).
 *
 * @param show             "all", "air" (airborne only) or "ground" (on the ground only)
 * @param callsignPrefixes callsign starts with any of these, e.g. AIC (Air India) or IGO (IndiGo)
 * @param watchlistOnly    only aircraft on the user's watchlist
 */
public record SavedFilter(Long id, String name, Integer minAltitudeFt, Integer maxAltitudeFt, String show,
                          List<String> callsignPrefixes, Boolean watchlistOnly, Instant createdAt) {

    static final int MAX_NAME = 40;
    static final int MAX_PREFIXES = 10;
    static final int MIN_ALT = -2_000;
    static final int MAX_ALT = 60_000;
    private static final Pattern PREFIX = Pattern.compile("[A-Z0-9]{1,8}");
    private static final List<String> SHOW = List.of("all", "air", "ground");

    /** Checks and normalises a filter sent by the app. Throws IllegalArgumentException (400) when invalid. */
    static SavedFilter validated(SavedFilter in) {
        if (in == null) {
            throw new IllegalArgumentException("filter is required");
        }
        String name = in.name() == null ? "" : in.name().strip();
        if (name.isEmpty() || name.length() > MAX_NAME) {
            throw new IllegalArgumentException("name must be 1 to " + MAX_NAME + " characters");
        }
        checkAltitude("minAltitudeFt", in.minAltitudeFt());
        checkAltitude("maxAltitudeFt", in.maxAltitudeFt());
        if (in.minAltitudeFt() != null && in.maxAltitudeFt() != null && in.minAltitudeFt() > in.maxAltitudeFt()) {
            throw new IllegalArgumentException("minAltitudeFt must not be above maxAltitudeFt");
        }
        String show = in.show() == null ? "all" : in.show();
        if (!SHOW.contains(show)) {
            throw new IllegalArgumentException("show must be one of " + SHOW);
        }
        List<String> prefixes = new ArrayList<>();
        for (String p : in.callsignPrefixes() == null ? List.<String>of() : in.callsignPrefixes()) {
            String s = p == null ? "" : p.strip().toUpperCase(Locale.ROOT);
            if (!PREFIX.matcher(s).matches()) {
                throw new IllegalArgumentException("callsign prefixes must be 1 to 8 letters or digits");
            }
            if (!prefixes.contains(s)) {
                prefixes.add(s);
            }
        }
        if (prefixes.size() > MAX_PREFIXES) {
            throw new IllegalArgumentException("at most " + MAX_PREFIXES + " callsign prefixes");
        }
        return new SavedFilter(null, name, in.minAltitudeFt(), in.maxAltitudeFt(), show, List.copyOf(prefixes),
                Boolean.TRUE.equals(in.watchlistOnly()), null);
    }

    private static void checkAltitude(String field, Integer ft) {
        if (ft != null && (ft < MIN_ALT || ft > MAX_ALT)) {
            throw new IllegalArgumentException(field + " must be between " + MIN_ALT + " and " + MAX_ALT);
        }
    }
}
