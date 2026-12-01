package com.aerotrack.alert;

import com.aerotrack.model.AircraftState;
import com.aerotrack.model.Geo;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Decides which alert rules fire, from what the live state store shows on each check (every few seconds). Pure
 * logic with in-memory memory of the previous checks; no database, so it is easy to test.
 *
 * <ul>
 *   <li><b>takeoff / landing:</b> the aircraft's phase (on ground / airborne) changes, and the new phase is seen
 *       on two checks in a row (ADS-B "on ground" flags can flicker).</li>
 *   <li><b>appears:</b> the aircraft was not tracked for two checks in a row and now has a live position.</li>
 *   <li><b>near_airport:</b> the aircraft enters the radius around the airport. It must leave the radius plus a
 *       2 nm margin before it can fire again.</li>
 * </ul>
 * Nothing fires on the first look at an aircraft (after a restart or a new rule): there is no "before" yet. A rule
 * fires at most once per {@link #COOLDOWN}. Stale positions are ignored.
 */
final class AlertDetector {

    static final Duration COOLDOWN = Duration.ofMinutes(10);
    static final int CONFIRM_CHECKS = 2;
    static final double EXIT_MARGIN_NM = 2;

    enum Phase { GROUND, AIR }

    record Fired(AlertRule rule, String message, Double lat, Double lon) {
    }

    private static final class Track {
        Phase confirmed;
        Phase candidate;
        int candidateChecks;
        Boolean present; // null: unknown yet
        int absentChecks;
    }

    private final Duration liveFor;
    private final Map<String, Track> tracks = new HashMap<>();
    private final Map<Long, Boolean> inside = new HashMap<>();
    private final Map<Long, Instant> lastFired = new HashMap<>();

    AlertDetector(Duration liveFor) {
        this.liveFor = liveFor;
    }

    static Phase phase(AircraftState s) {
        if (Boolean.TRUE.equals(s.onGround())) {
            return Phase.GROUND;
        }
        // Airborne needs an altitude: "not on ground" with no altitude is not enough to call a takeoff.
        return s.altitudeBaroFt() != null ? Phase.AIR : null;
    }

    List<Fired> check(Collection<AlertRule> rules, Function<String, Optional<AircraftState>> lookup, Instant now) {
        Map<String, List<AlertRule>> byAircraft = new HashMap<>();
        for (AlertRule r : rules) {
            byAircraft.computeIfAbsent(r.icao24(), k -> new ArrayList<>()).add(r);
            if (r.lastFiredAt() != null) {
                lastFired.merge(r.id(), r.lastFiredAt(), (a, b) -> a.isAfter(b) ? a : b);
            }
        }
        forgetOthers(byAircraft.keySet(), rules);

        List<Fired> fired = new ArrayList<>();
        for (Map.Entry<String, List<AlertRule>> e : byAircraft.entrySet()) {
            Track t = tracks.computeIfAbsent(e.getKey(), k -> new Track());
            Optional<AircraftState> seen = lookup.apply(e.getKey());
            AircraftState live = seen.filter(s -> !s.positionTime().plus(liveFor).isBefore(now)).orElse(null);

            boolean appeared = false;
            if (seen.isEmpty()) {
                if (++t.absentChecks >= CONFIRM_CHECKS) {
                    t.present = false;
                }
            } else if (live != null) {
                appeared = Boolean.FALSE.equals(t.present);
                t.present = true;
                t.absentChecks = 0;
            }

            Phase from = t.confirmed;
            Phase to = null;
            if (live != null && phase(live) != null) {
                Phase p = phase(live);
                t.candidateChecks = p == t.candidate ? t.candidateChecks + 1 : 1;
                t.candidate = p;
                if (t.candidateChecks >= CONFIRM_CHECKS && p != t.confirmed) {
                    t.confirmed = p;
                    to = from == null ? null : p; // first confirmed phase: no "before", no alert
                }
            }

            for (AlertRule r : e.getValue()) {
                String event = switch (r.kind()) {
                    case "takeoff" -> to == Phase.AIR ? "took off" : null;
                    case "landing" -> to == Phase.GROUND ? "landed" : null;
                    case "appears" -> appeared ? "is being tracked again" : null;
                    case "near_airport" -> live == null ? null : nearAirport(r, live);
                    default -> null;
                };
                if (event == null || coolingDown(r, now)) {
                    continue;
                }
                lastFired.put(r.id(), now);
                fired.add(new Fired(r, name(r, live) + " " + event + (live != null && live.synthetic() ? " (simulated)" : ""),
                        live == null ? null : live.lat(), live == null ? null : live.lon()));
            }
        }
        return fired;
    }

    /** Returns the message part when the aircraft has just entered the radius, else null. */
    private String nearAirport(AlertRule r, AircraftState s) {
        double d = Geo.distanceNm(s.lat(), s.lon(), r.airportLat(), r.airportLon());
        Boolean was = inside.get(r.id());
        if (d <= r.radiusNm()) {
            inside.put(r.id(), true);
            if (Boolean.FALSE.equals(was)) {
                String where = r.airportName() == null ? r.airportCode() : r.airportName() + " (" + r.airportCode() + ")";
                return String.format(Locale.ROOT, "is %.1f nm from %s", d, where);
            }
        } else if (d > r.radiusNm() + EXIT_MARGIN_NM || was == null) {
            inside.put(r.id(), false);
        }
        return null;
    }

    private boolean coolingDown(AlertRule r, Instant now) {
        Instant last = lastFired.get(r.id());
        return last != null && last.plus(COOLDOWN).isAfter(now);
    }

    private static String name(AlertRule r, AircraftState s) {
        if (r.label() != null) {
            return r.label();
        }
        if (s != null && s.callsign() != null && !s.callsign().isBlank()) {
            return s.callsign().strip();
        }
        return r.icao24().toUpperCase(Locale.ROOT);
    }

    /** Drops memory of aircraft and rules that no longer exist. */
    private void forgetOthers(Set<String> aircraft, Collection<AlertRule> rules) {
        tracks.keySet().retainAll(aircraft);
        Set<Long> ids = new HashSet<>();
        rules.forEach(r -> ids.add(r.id()));
        inside.keySet().retainAll(ids);
        lastFired.keySet().retainAll(ids);
    }
}
