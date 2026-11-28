package com.aerotrack.airportstatus;

import com.aerotrack.model.AircraftState;
import com.aerotrack.model.Geo;
import com.aerotrack.state.ChangeListener;
import com.aerotrack.state.ChangeSet;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Short in-memory movement history for aircraft that could be arriving, departing or holding (below FL250 or on
 * the ground): one sample per aircraft every 5 s, kept for 15 minutes. Histories outlive the aircraft's removal
 * from the live map for those 15 minutes, so a flight that landed and dropped out of coverage still counts as a
 * recent arrival.
 */
@Component
public class TrackHistory implements ChangeListener {

    static final Duration SAMPLE_INTERVAL = Duration.ofSeconds(5);
    static final Duration KEEP = Duration.ofMinutes(15);
    static final int MAX_ALTITUDE_FT = 25_000;

    public record Sample(Instant time, double lat, double lon, Integer altitudeFt, Boolean onGround, Double trackDeg,
                         Integer verticalRateFpm) {
    }

    public record Track(String icao24, String callsign, List<Sample> samples) {
        public Sample last() {
            return samples.getLast();
        }
    }

    private static final class Entry {
        final Deque<Sample> samples = new ArrayDeque<>();
        volatile String callsign;
    }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private volatile Instant latest = Instant.EPOCH;
    private Instant lastCleanup = Instant.EPOCH;

    @Override
    public void onChanges(ChangeSet changes) {
        for (AircraftState s : changes.changed()) {
            record(s);
        }
        if (latest.isAfter(lastCleanup.plusSeconds(60))) {
            lastCleanup = latest;
            Instant cutoff = latest.minus(KEEP);
            entries.entrySet().removeIf(e -> {
                synchronized (e.getValue()) {
                    return e.getValue().samples.isEmpty() || e.getValue().samples.peekLast().time().isBefore(cutoff);
                }
            });
        }
    }

    void record(AircraftState s) {
        boolean high = s.altitudeBaroFt() != null && s.altitudeBaroFt() > MAX_ALTITUDE_FT
                && !Boolean.TRUE.equals(s.onGround());
        if (high) {
            entries.remove(s.icao24()); // cruising overhead: not part of any airport's picture
            return;
        }
        Instant t = s.positionTime();
        if (t.isAfter(latest)) {
            latest = t;
        }
        Entry e = entries.computeIfAbsent(s.icao24(), k -> new Entry());
        e.callsign = s.callsign();
        synchronized (e) {
            Sample last = e.samples.peekLast();
            if (last != null && t.isBefore(last.time().plus(SAMPLE_INTERVAL))) {
                return;
            }
            e.samples.addLast(new Sample(t, s.lat(), s.lon(), s.altitudeBaroFt(), s.onGround(), s.trackDeg(),
                    s.verticalRateFpm()));
            Instant cutoff = t.minus(KEEP);
            while (!e.samples.isEmpty() && e.samples.peekFirst().time().isBefore(cutoff)) {
                e.samples.pollFirst();
            }
        }
    }

    /** Tracks whose latest sample is within radiusNm of the point, including aircraft no longer on the map. */
    public List<Track> near(double lat, double lon, double radiusNm) {
        List<Track> out = new ArrayList<>();
        entries.forEach((id, e) -> {
            List<Sample> copy;
            synchronized (e) {
                if (e.samples.isEmpty()) {
                    return;
                }
                copy = List.copyOf(e.samples);
            }
            // Use the closest approach, so an aircraft that has since flown away still counts.
            boolean close = copy.stream().anyMatch(x -> Geo.distanceNm(lat, lon, x.lat(), x.lon()) <= radiusNm);
            if (close) {
                out.add(new Track(id, e.callsign, copy));
            }
        });
        return out;
    }

    public int size() {
        return entries.size();
    }
}
