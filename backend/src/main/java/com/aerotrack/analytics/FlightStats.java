package com.aerotrack.analytics;

import com.aerotrack.airport.Airport;
import com.aerotrack.history.HistoryRepository.Point;
import com.aerotrack.model.Geo;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * Figures for one aircraft's stored track. Only what the stored positions support:
 * <ul>
 *   <li>Distance, time and speed count only stretches between two stored points that are close in time. Where the
 *       recording has a hole longer than {@link #MAX_STEP}, nothing is added for it and the hole is reported
 *       as lower coverage, never bridged with a straight line.</li>
 *   <li>Altitude figures use airborne points that report an altitude; a missing altitude is skipped, never read as 0.</li>
 *   <li>Departure and arrival are shown only when the track itself starts or ends on the ground close to an airport.
 *       A recording that begins or ends in the air says so instead of guessing where the flight came from or went to.</li>
 * </ul>
 */
public final class FlightStats {

    /** Longest time between two stored points that still counts as one continuous stretch. */
    public static final Duration MAX_STEP = Duration.ofMinutes(5);
    /** How close to an airport a track must start or end (on the ground) to be called a departure or arrival there. */
    public static final double AIRPORT_RADIUS_NM = 3.0;

    private FlightStats() {
    }

    public record Endpoint(Instant time, boolean onGround, String airportCode, String airportName, String note) {
    }

    public record Result(
            int points,
            Instant firstSeen,
            Instant lastSeen,
            long durationSec,
            long coveredSec,
            Integer coveragePct,
            Double distanceNm,
            long airborneSec,
            Integer avgAltitudeFt,
            Integer maxAltitudeFt,
            Integer avgSpeedKt,
            Integer maxSpeedKt,
            Endpoint departure,
            Endpoint arrival,
            List<String> notes) {
    }

    /**
     * @param points   stored positions, oldest first
     * @param airports finds an airport near a position, or empty; takes (lat, lon)
     */
    public static Result compute(List<Point> points, BiFunction<Double, Double, Optional<Airport>> airports) {
        List<String> notes = new ArrayList<>();
        if (points.isEmpty()) {
            return new Result(0, null, null, 0, 0, null, null, 0, null, null, null, null, null, null,
                    List.of("No stored positions in this period."));
        }
        Point first = points.getFirst();
        Point last = points.getLast();
        long durationSec = Duration.between(first.time(), last.time()).toSeconds();

        double distance = 0;
        long covered = 0;
        long airborneSec = 0;
        double airborneDistance = 0;
        double altWeighted = 0;
        long altSeconds = 0;
        for (int i = 1; i < points.size(); i++) {
            Point a = points.get(i - 1);
            Point b = points.get(i);
            Duration step = Duration.between(a.time(), b.time());
            if (step.isNegative() || step.isZero() || step.compareTo(MAX_STEP) > 0) {
                continue;
            }
            long sec = step.toSeconds();
            double d = Geo.distanceNm(a.lat(), a.lon(), b.lat(), b.lon());
            covered += sec;
            distance += d;
            boolean bothAirborne = isAirborne(a) && isAirborne(b);
            if (bothAirborne) {
                airborneSec += sec;
                airborneDistance += d;
                if (a.altitudeBaroFt() != null && b.altitudeBaroFt() != null) {
                    altWeighted += sec * (a.altitudeBaroFt() + b.altitudeBaroFt()) / 2.0;
                    altSeconds += sec;
                }
            }
        }

        Integer maxAlt = null;
        Double maxSpeed = null;
        for (Point p : points) {
            if (isAirborne(p) && p.altitudeBaroFt() != null && (maxAlt == null || p.altitudeBaroFt() > maxAlt)) {
                maxAlt = p.altitudeBaroFt();
            }
            if (isAirborne(p) && p.groundSpeedKt() != null && (maxSpeed == null || p.groundSpeedKt() > maxSpeed)) {
                maxSpeed = p.groundSpeedKt();
            }
        }

        Integer avgSpeed = airborneSec > 0 ? (int) Math.round(airborneDistance / (airborneSec / 3600.0)) : null;
        Integer avgAlt = altSeconds > 0 ? (int) Math.round(altWeighted / altSeconds) : null;
        Integer coverage = durationSec > 0 ? (int) Math.round(100.0 * covered / durationSec) : null;
        if (points.size() < 2) {
            notes.add("Only one stored position: distance, time and speed need at least two.");
        }
        if (coverage != null && coverage < 90) {
            notes.add("The recording has holes (" + coverage + "% of the time is covered), so distance and speed count "
                    + "only the stretches that were recorded and are lower than the real flight.");
        }

        Endpoint departure = endpoint(first, true, airports, notes);
        Endpoint arrival = endpoint(last, false, airports, notes);
        return new Result(points.size(), first.time(), last.time(), durationSec, covered, coverage,
                points.size() < 2 ? null : round1(distance), airborneSec, avgAlt, maxAlt, avgSpeed,
                maxSpeed == null ? null : (int) Math.round(maxSpeed), departure, arrival, notes);
    }

    private static boolean isAirborne(Point p) {
        return !Boolean.TRUE.equals(p.onGround());
    }

    private static Endpoint endpoint(Point p, boolean departure, BiFunction<Double, Double, Optional<Airport>> airports,
                                     List<String> notes) {
        boolean ground = Boolean.TRUE.equals(p.onGround());
        if (!ground) {
            return new Endpoint(p.time(), false, null, null, departure
                    ? "Not observed: the recording starts in the air."
                    : "Not observed: the recording ends in the air (still flying, or the signal was lost).");
        }
        Optional<Airport> near = airports.apply(p.lat(), p.lon());
        if (near.isEmpty()) {
            return new Endpoint(p.time(), true, null, null,
                    "On the ground, but not within " + AIRPORT_RADIUS_NM + " nm of a known airport.");
        }
        Airport a = near.get();
        return new Endpoint(p.time(), true, a.displayCode(), a.name(), null);
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}
