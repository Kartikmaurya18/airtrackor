package com.aerotrack.airportstatus;

import com.aerotrack.airport.Airport;
import com.aerotrack.airport.Runway;
import com.aerotrack.airportstatus.TrackHistory.Sample;
import com.aerotrack.airportstatus.TrackHistory.Track;
import com.aerotrack.model.Geo;
import com.aerotrack.weather.Metar;
import com.aerotrack.weather.MetarService;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * "How is this airport doing right now?", estimated from live positions (decision D-019). Not official: there is
 * no schedule or ATC data here, only what aircraft broadcast, plus the airport's weather report.
 *
 * <ul>
 *   <li>Holding: below FL250 within 50 nm, turned through at least 330 degrees in the last 10 minutes while
 *       staying within 10 nm of one spot.</li>
 *   <li>Arrivals / departures in the last 15 minutes: descended / climbed through 2,000 ft above the airport
 *       within 10 nm (or touched down / lifted off within 3 nm).</li>
 *   <li>Go-around: got below 1,200 ft above the airport within 5 nm, then climbed at least 1,000 ft without
 *       landing.</li>
 *   <li>Runway in use: low aircraft and recent arrivals/departures aligned (within 20 degrees and 2 nm of the
 *       centreline) with a runway direction.</li>
 * </ul>
 */
@Service
public class AirportStatusService {

    static final double AREA_NM = 50;
    static final double INBOUND_NM = 40;
    static final Duration HOLD_WINDOW = Duration.ofMinutes(10);
    static final Duration EVENT_WINDOW = Duration.ofMinutes(15);

    public enum Level { NORMAL, BUSY, DELAYS_LIKELY, NO_DATA }

    public record HoldingAircraft(String icao24, String callsign, int minutes, Integer altitudeFt, double distanceNm) {
    }

    public record Holding(int count, Integer longestMinutes, List<HoldingAircraft> aircraft) {
    }

    public record RecentMovements(int arrivals, int departures, int goArounds, int windowMinutes) {
    }

    public record RunwayUse(String runway, int arrivals, int departures) {
        int total() {
            return arrivals + departures;
        }
    }

    public record AirportStatus(Instant serverTime, String airport, Level level, String headline,
                                int aircraftWithin50Nm, int onGround, int inbound, int outbound, Holding holding,
                                RecentMovements last15Minutes, String runwayInUse, List<RunwayUse> runways,
                                Metar weather, List<String> notes, String method) {
    }

    private record Movement(String icao24, Kind kind, Sample at) {
    }

    private enum Kind { ARRIVAL, DEPARTURE, GO_AROUND }

    private final TrackHistory history;
    private final MetarService weather;
    private final Clock clock;

    public AirportStatusService(TrackHistory history, MetarService weather, Clock clock) {
        this.history = history;
        this.weather = weather;
        this.clock = clock;
    }

    public AirportStatus status(Airport airport, List<Runway> runways, boolean simulatedTraffic) {
        Instant now = clock.instant();
        double elevation = airport.elevationFt() == null ? 0 : airport.elevationFt();
        List<Track> tracks = history.near(airport.lat(), airport.lon(), AREA_NM);

        int live = 0;
        int onGround = 0;
        int inbound = 0;
        int outbound = 0;
        List<HoldingAircraft> holders = new ArrayList<>();
        List<Movement> movements = new ArrayList<>();
        Map<String, int[]> runwayVotes = new LinkedHashMap<>(); // runway -> [arrivals, departures]

        for (Track t : tracks) {
            Sample last = t.last();
            boolean current = !last.time().isBefore(now.minusSeconds(60));
            double dist = Geo.distanceNm(airport.lat(), airport.lon(), last.lat(), last.lon());

            movements.addAll(movements(t, airport, elevation, now));

            if (!current || dist > AREA_NM) {
                continue;
            }
            live++;
            if (Boolean.TRUE.equals(last.onGround())) {
                if (dist <= 3) {
                    onGround++;
                }
                continue;
            }
            Integer holdMinutes = holdingMinutes(t, now);
            if (holdMinutes != null) {
                holders.add(new HoldingAircraft(t.icao24(), t.callsign(), holdMinutes, last.altitudeFt(),
                        Math.round(dist * 10) / 10.0));
                continue;
            }
            Double agl = agl(last, elevation);
            boolean low = agl != null && agl < 12_000;
            if (low && dist <= INBOUND_NM && approaching(t, airport, last)) {
                inbound++;
                vote(runwayVotes, runways, last, airport, elevation, Kind.ARRIVAL);
            } else if (low && dist <= 30 && departing(t, airport, last)) {
                outbound++;
                vote(runwayVotes, runways, last, airport, elevation, Kind.DEPARTURE);
            }
        }

        int arrivals = 0;
        int departures = 0;
        int goArounds = 0;
        for (Movement m : movements) {
            switch (m.kind()) {
                case ARRIVAL -> arrivals++;
                case DEPARTURE -> departures++;
                case GO_AROUND -> goArounds++;
            }
            if (m.kind() != Kind.GO_AROUND) {
                vote(runwayVotes, runways, m.at(), airport, elevation, m.kind());
            }
        }

        List<RunwayUse> uses = runwayVotes.entrySet().stream()
                .map(e -> new RunwayUse(e.getKey(), e.getValue()[0], e.getValue()[1]))
                .sorted(Comparator.comparingInt(RunwayUse::total).reversed())
                .toList();
        String inUse = uses.isEmpty() || uses.getFirst().total() < 2 ? null : uses.getFirst().runway();

        holders.sort(Comparator.comparingInt(HoldingAircraft::minutes).reversed());
        Integer longest = holders.isEmpty() ? null : holders.getFirst().minutes();
        Holding holding = new Holding(holders.size(), longest, holders);
        RecentMovements recent = new RecentMovements(arrivals, departures, goArounds, (int) EVENT_WINDOW.toMinutes());

        Metar metar = weather.latest(airport.icaoCode() != null ? airport.icaoCode() : airport.ident()).orElse(null);
        boolean lowVis = metar != null && metar.lowVisibility();

        Level level;
        String headline;
        if (live == 0 && movements.isEmpty()) {
            level = Level.NO_DATA;
            headline = "Not enough data: no aircraft seen within 50 nm in the last 15 minutes. Coverage may be missing here.";
        } else if (holders.size() >= 3 || (longest != null && longest >= 10) || goArounds >= 2
                || (lowVis && inbound + holders.size() >= 3)) {
            level = Level.DELAYS_LIKELY;
            headline = holders.isEmpty()
                    ? "Delays likely: " + (goArounds >= 2 ? goArounds + " go-arounds recently" : "low visibility with arrivals waiting")
                    : "Delays likely: " + holders.size() + " aircraft holding, up to " + longest + " min";
        } else if (!holders.isEmpty() || inbound >= 8) {
            level = Level.BUSY;
            headline = holders.isEmpty() ? "Busy: " + inbound + " arrivals inbound"
                    : "Busy: " + holders.size() + " holding, " + inbound + " arrivals inbound";
        } else {
            level = Level.NORMAL;
            headline = "Normal: no holding seen" + (inbound > 0 ? ", " + inbound + " arrivals inbound" : "");
        }
        if (lowVis) {
            headline += " · Low visibility" + (metar.weather().isEmpty() ? "" : " (" + String.join(", ", metar.weather()) + ")");
        }

        List<String> notes = new ArrayList<>();
        if (simulatedTraffic) {
            notes.add("Traffic is simulated: this status shows how the feature works, not the real airport.");
        }
        if (runways.isEmpty()) {
            notes.add("No runway data for this airport, so the runway in use cannot be estimated.");
        }
        if (longest != null && longest >= TrackHistory.KEEP.toMinutes() - 1) {
            notes.add("Holding times are capped at about 15 minutes (the length of the stored movement history).");
        }
        String method = "Estimated from live aircraft positions within " + (int) AREA_NM
                + " nm; not official. Weather: " + MetarService.SOURCE + ".";
        return new AirportStatus(now, airport.displayCode(), level, headline, live, onGround, inbound, outbound,
                holding, recent, inUse, uses, metar, notes, method);
    }

    // ---------- detection ----------

    /** Minutes in the hold, or null if the aircraft is not holding. */
    static Integer holdingMinutes(Track t, Instant now) {
        Sample last = t.last();
        if (last.altitudeFt() == null || last.altitudeFt() < 2_000 || last.altitudeFt() > TrackHistory.MAX_ALTITUDE_FT) {
            return null;
        }
        List<Sample> window = t.samples().stream().filter(s -> !s.time().isBefore(now.minus(HOLD_WINDOW))).toList();
        if (window.size() < 6) {
            return null;
        }
        if (cumulativeTurn(window) < 330) {
            return null;
        }
        double cLat = window.stream().mapToDouble(Sample::lat).average().orElse(0);
        double cLon = window.stream().mapToDouble(Sample::lon).average().orElse(0);
        if (window.stream().anyMatch(s -> Geo.distanceNm(cLat, cLon, s.lat(), s.lon()) > 10)) {
            return null;
        }
        // Walk back through the whole history while the aircraft stayed near the hold.
        Instant start = last.time();
        List<Sample> all = t.samples();
        for (int i = all.size() - 1; i >= 0; i--) {
            Sample s = all.get(i);
            if (Geo.distanceNm(cLat, cLon, s.lat(), s.lon()) > 10) {
                break;
            }
            start = s.time();
        }
        return (int) Math.max(1, Math.round(Duration.between(start, now).toSeconds() / 60.0));
    }

    static double cumulativeTurn(List<Sample> samples) {
        double total = 0;
        Double prev = null;
        for (int i = 0; i < samples.size(); i++) {
            Sample s = samples.get(i);
            Double track = s.trackDeg();
            if (track == null && i > 0) {
                Sample p = samples.get(i - 1);
                if (Geo.distanceNm(p.lat(), p.lon(), s.lat(), s.lon()) > 0.05) {
                    track = Geo.bearingDeg(p.lat(), p.lon(), s.lat(), s.lon());
                }
            }
            if (track != null && prev != null) {
                total += Math.abs(angleDiff(track, prev));
            }
            if (track != null) {
                prev = track;
            }
        }
        return total;
    }

    private static boolean approaching(Track t, Airport a, Sample last) {
        if (last.verticalRateFpm() != null && last.verticalRateFpm() <= -300) {
            return true;
        }
        Sample earlier = sampleBefore(t, last.time().minusSeconds(45));
        return earlier != null && Geo.distanceNm(a.lat(), a.lon(), earlier.lat(), earlier.lon())
                - Geo.distanceNm(a.lat(), a.lon(), last.lat(), last.lon()) >= 0.5;
    }

    private static boolean departing(Track t, Airport a, Sample last) {
        if (last.verticalRateFpm() != null && last.verticalRateFpm() >= 300) {
            return true;
        }
        Sample earlier = sampleBefore(t, last.time().minusSeconds(45));
        return earlier != null && Geo.distanceNm(a.lat(), a.lon(), last.lat(), last.lon())
                - Geo.distanceNm(a.lat(), a.lon(), earlier.lat(), earlier.lon()) >= 0.5;
    }

    private static Sample sampleBefore(Track t, Instant time) {
        Sample found = null;
        for (Sample s : t.samples()) {
            if (s.time().isAfter(time)) {
                break;
            }
            found = s;
        }
        return found;
    }

    /** At most one movement per aircraft in the event window; a go-around replaces the arrival it started as. */
    static List<Movement> movements(Track t, Airport a, double elevation, Instant now) {
        Instant from = now.minus(EVENT_WINDOW);
        List<Sample> s = t.samples();
        Movement arrival = null;
        Movement departure = null;
        Integer lowIndex = null;
        for (int i = 1; i < s.size(); i++) {
            Sample p = s.get(i - 1);
            Sample q = s.get(i);
            if (q.time().isBefore(from)) {
                continue;
            }
            double dq = Geo.distanceNm(a.lat(), a.lon(), q.lat(), q.lon());
            Double ap = agl(p, elevation);
            Double aq = agl(q, elevation);
            boolean pGround = Boolean.TRUE.equals(p.onGround());
            boolean qGround = Boolean.TRUE.equals(q.onGround());
            if (dq <= 10 && ap != null && aq != null && ap >= 2_000 && aq < 2_000 && !pGround && !qGround) {
                arrival = arrival == null ? new Movement(t.icao24(), Kind.ARRIVAL, q) : arrival;
            } else if (dq <= 3 && !pGround && qGround) {
                arrival = arrival == null ? new Movement(t.icao24(), Kind.ARRIVAL, p) : arrival;
            }
            if (dq <= 10 && ap != null && aq != null && ap < 2_000 && aq >= 2_000 && !pGround && !qGround) {
                departure = departure == null ? new Movement(t.icao24(), Kind.DEPARTURE, q) : departure;
            } else if (dq <= 3 && pGround && !qGround) {
                departure = departure == null ? new Movement(t.icao24(), Kind.DEPARTURE, q) : departure;
            }
            if (dq <= 5 && aq != null && aq < 1_200 && !qGround
                    && (lowIndex == null || aq < agl(s.get(lowIndex), elevation))) {
                lowIndex = i;
            }
        }
        if (lowIndex != null && !cameFromAbove(s, lowIndex, elevation)) {
            lowIndex = null; // e.g. a take-off: low near the runway, but not at the end of an approach
        }
        if (lowIndex != null) {
            double lowest = agl(s.get(lowIndex), elevation);
            boolean landed = false;
            for (int j = lowIndex + 1; j < s.size(); j++) {
                Sample q = s.get(j);
                if (Boolean.TRUE.equals(q.onGround())) {
                    landed = true;
                    break;
                }
                Double aq = agl(q, elevation);
                if (aq != null && aq >= lowest + 1_000
                        && Geo.distanceNm(a.lat(), a.lon(), q.lat(), q.lon()) <= 10 && !q.time().isBefore(from)) {
                    return List.of(new Movement(t.icao24(), Kind.GO_AROUND, q));
                }
            }
            if (landed && arrival == null) {
                arrival = new Movement(t.icao24(), Kind.ARRIVAL, s.get(lowIndex));
            }
        }
        List<Movement> out = new ArrayList<>(2);
        if (arrival != null) {
            out.add(arrival);
        }
        if (departure != null && (arrival == null || departure.at().time().isAfter(arrival.at().time()))) {
            out.add(departure);
        }
        return out;
    }

    /** True if the aircraft descended (airborne all the way) to the low point from at least 500 ft higher. */
    private static boolean cameFromAbove(List<Sample> s, int lowIndex, double elevation) {
        double lowest = agl(s.get(lowIndex), elevation);
        for (int j = lowIndex - 1; j >= 0; j--) {
            Sample p = s.get(j);
            if (Boolean.TRUE.equals(p.onGround())) {
                return false;
            }
            Double a = agl(p, elevation);
            if (a != null && a >= lowest + 500) {
                return true;
            }
        }
        return false;
    }

    /** Votes for the runway direction this sample is aligned with, if any. */
    static void vote(Map<String, int[]> votes, List<Runway> runways, Sample s, Airport a, double elevation, Kind kind) {
        Double agl = agl(s, elevation);
        if (s.trackDeg() == null || agl == null || agl > 3_000
                || Geo.distanceNm(a.lat(), a.lon(), s.lat(), s.lon()) > 12) {
            return;
        }
        String best = null;
        double bestDiff = 20;
        for (Runway r : runways) {
            if (!r.hasGeometry() || crossTrackNm(r, s.lat(), s.lon()) > 2) {
                continue;
            }
            Double le = Runway.headingOf(r.leIdent(), r.leHeadingDeg());
            Double he = Runway.headingOf(r.heIdent(), r.heHeadingDeg());
            if (le != null && Math.abs(angleDiff(s.trackDeg(), le)) < bestDiff) {
                bestDiff = Math.abs(angleDiff(s.trackDeg(), le));
                best = r.leIdent();
            }
            if (he != null && Math.abs(angleDiff(s.trackDeg(), he)) < bestDiff) {
                bestDiff = Math.abs(angleDiff(s.trackDeg(), he));
                best = r.heIdent();
            }
        }
        if (best != null) {
            int[] v = votes.computeIfAbsent(best, k -> new int[2]);
            v[kind == Kind.ARRIVAL ? 0 : 1]++;
        }
    }

    /** Distance from the runway's extended centreline, nm (flat-earth, fine within a few tens of nm). */
    static double crossTrackNm(Runway r, double lat, double lon) {
        double k = Math.cos(Math.toRadians(r.leLat()));
        double ax = r.leLon() * 60 * k;
        double ay = r.leLat() * 60;
        double bx = r.heLon() * 60 * k;
        double by = r.heLat() * 60;
        double px = lon * 60 * k;
        double py = lat * 60;
        double dx = bx - ax;
        double dy = by - ay;
        double len = Math.hypot(dx, dy);
        return len == 0 ? Math.hypot(px - ax, py - ay) : Math.abs(dx * (ay - py) - dy * (ax - px)) / len;
    }

    private static Double agl(Sample s, double elevation) {
        if (Boolean.TRUE.equals(s.onGround())) {
            return 0.0;
        }
        return s.altitudeFt() == null ? null : s.altitudeFt() - elevation;
    }

    static double angleDiff(double a, double b) {
        return ((a - b + 540) % 360) - 180;
    }
}
