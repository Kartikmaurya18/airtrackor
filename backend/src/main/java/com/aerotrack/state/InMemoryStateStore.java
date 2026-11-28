package com.aerotrack.state;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.AircraftState;
import com.aerotrack.model.BoundingBox;
import com.aerotrack.model.Geo;
import com.aerotrack.model.Grid;
import com.aerotrack.model.PositionReport;
import com.aerotrack.model.TrailPoint;
import com.aerotrack.state.ApplyResult.Outcome;
import com.aerotrack.validation.ReportValidator;
import com.aerotrack.validation.ReportValidator.Issue;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Concurrent in-memory state. A restart clears it (and trails); state rebuilds from the feed.
 *
 * <p>Rules (HLD 3.1): key by ICAO24; same position time is a duplicate; an older position never replaces a newer
 * one; newer non-position fields merge on their own time; without coordinates no marker is created.
 */
@Component
public class InMemoryStateStore implements StateStore {

    private final ConcurrentHashMap<String, AircraftState> states = new ConcurrentHashMap<>();
    /** Spatial index: 1-degree grid cell -> aircraft in it (see {@link Grid}). */
    private final ConcurrentHashMap<Integer, Set<String>> cells = new ConcurrentHashMap<>();
    private final Set<String> dirty = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, RemovalReason> removed = new ConcurrentHashMap<>();
    private final AtomicReference<Instant> newestPositionTime = new AtomicReference<>();

    private final ReportValidator validator;
    private final Clock clock;
    private final int trailLength;
    private final Duration removeAfter;

    public InMemoryStateStore(ReportValidator validator, Clock clock, AeroTrackProperties props) {
        this.validator = validator;
        this.clock = clock;
        this.trailLength = props.state().trailLength();
        this.removeAfter = props.freshness().removeAfter();
    }

    @Override
    public ApplyResult apply(PositionReport report) {
        if (report.icao24() == null) {
            return new ApplyResult(Outcome.REJECTED, Set.of(Issue.BAD_IDENTITY));
        }
        Instant now = clock.instant();
        Holder holder = new Holder();

        states.compute(report.icao24(), (key, previous) -> {
            ReportValidator.Result checked = validator.validate(report, previous, now);
            holder.issues = checked.issues();
            if (checked.rejected()) {
                holder.outcome = Outcome.REJECTED;
                return previous;
            }
            PositionReport r = checked.report();
            if (previous == null) {
                if (!r.hasPosition()) {
                    holder.outcome = Outcome.IGNORED_NO_POSITION;
                    return null;
                }
                holder.outcome = Outcome.ADDED;
                AircraftState created = create(r);
                reindex(key, null, created);
                return created;
            }
            AircraftState next = merge(previous, r, holder);
            reindex(key, previous, next);
            return next;
        });

        if (holder.outcome == Outcome.ADDED || holder.outcome == Outcome.UPDATED) {
            dirty.add(report.icao24());
            AircraftState s = states.get(report.icao24());
            if (s != null) {
                newestPositionTime.accumulateAndGet(s.positionTime(),
                        (a, b) -> a == null || b.isAfter(a) ? b : a);
            }
        }
        return new ApplyResult(holder.outcome, holder.issues);
    }

    private AircraftState create(PositionReport r) {
        List<TrailPoint> trail = List.of(new TrailPoint(r.lat(), r.lon(), r.altitudeBaroFt(), r.positionTime()));
        return new AircraftState(r.icao24(), r.callsign(), r.registration(), r.typeCode(), r.lat(), r.lon(),
                r.altitudeBaroFt(), r.onGround(), r.groundSpeedKt(), r.trackDeg(), r.verticalRateFpm(), r.squawk(),
                r.positionTime(), r.fieldsTime(), r.receivedTime(), r.source(), r.sourceType(), r.synthetic(),
                1L, trail);
    }

    private AircraftState merge(AircraftState prev, PositionReport r, Holder holder) {
        boolean positionNewer = r.hasPosition() && r.positionTime().isAfter(prev.positionTime());
        boolean positionOlder = r.hasPosition() && r.positionTime().isBefore(prev.positionTime());
        boolean fieldsNewer = r.fieldsTime() != null
                && (prev.fieldsTime() == null || r.fieldsTime().isAfter(prev.fieldsTime()));

        if (!positionNewer && !fieldsNewer) {
            holder.outcome = positionOlder ? Outcome.OUT_OF_ORDER : Outcome.DUPLICATE;
            return prev;
        }

        double lat = positionNewer ? r.lat() : prev.lat();
        double lon = positionNewer ? r.lon() : prev.lon();
        Instant positionTime = positionNewer ? r.positionTime() : prev.positionTime();

        String callsign = prev.callsign();
        String registration = prev.registration();
        String typeCode = prev.typeCode();
        Integer altitude = prev.altitudeBaroFt();
        Boolean onGround = prev.onGround();
        Double speed = prev.groundSpeedKt();
        Double track = prev.trackDeg();
        Integer verticalRate = prev.verticalRateFpm();
        String squawk = prev.squawk();
        Instant fieldsTime = prev.fieldsTime();
        if (fieldsNewer) {
            callsign = coalesce(r.callsign(), callsign);
            registration = coalesce(r.registration(), registration);
            typeCode = coalesce(r.typeCode(), typeCode);
            // Altitude and on-ground travel together: "ground" arrives as onGround=true with no altitude.
            if (r.altitudeBaroFt() != null || r.onGround() != null) {
                altitude = r.altitudeBaroFt();
                onGround = r.onGround();
            }
            speed = coalesce(r.groundSpeedKt(), speed);
            track = coalesce(r.trackDeg(), track);
            verticalRate = coalesce(r.verticalRateFpm(), verticalRate);
            squawk = coalesce(r.squawk(), squawk);
            fieldsTime = r.fieldsTime();
        }

        boolean moved = positionNewer && (lat != prev.lat() || lon != prev.lon());
        boolean visibleChange = positionNewer
                || !Objects.equals(callsign, prev.callsign())
                || !Objects.equals(registration, prev.registration())
                || !Objects.equals(typeCode, prev.typeCode())
                || !Objects.equals(altitude, prev.altitudeBaroFt())
                || !Objects.equals(onGround, prev.onGround())
                || !Objects.equals(speed, prev.groundSpeedKt())
                || !Objects.equals(track, prev.trackDeg())
                || !Objects.equals(verticalRate, prev.verticalRateFpm())
                || !Objects.equals(squawk, prev.squawk());

        List<TrailPoint> trail = moved ? appendTrail(prev.trail(), new TrailPoint(lat, lon, altitude, positionTime))
                : prev.trail();
        holder.outcome = visibleChange ? Outcome.UPDATED : Outcome.DUPLICATE;

        return new AircraftState(prev.icao24(), callsign, registration, typeCode, lat, lon, altitude, onGround, speed,
                track, verticalRate, squawk, positionTime, fieldsTime, r.receivedTime(), r.source(), r.sourceType(),
                r.synthetic(), visibleChange ? prev.version() + 1 : prev.version(), trail);
    }

    /** Moves an aircraft between grid cells when it crosses a cell boundary. Runs inside compute(). */
    private void reindex(String key, AircraftState previous, AircraftState next) {
        int to = Grid.cell(next.lat(), next.lon());
        if (previous != null) {
            int from = Grid.cell(previous.lat(), previous.lon());
            if (from == to) {
                return;
            }
            Set<String> old = cells.get(from);
            if (old != null) {
                old.remove(key);
            }
        }
        cells.computeIfAbsent(to, c -> ConcurrentHashMap.newKeySet()).add(key);
    }

    /** Carries the outcome out of the compute() lambda. */
    private static final class Holder {
        Outcome outcome;
        Set<Issue> issues = Set.of();
    }

    private List<TrailPoint> appendTrail(List<TrailPoint> trail, TrailPoint point) {
        int keep = Math.min(trail.size(), trailLength - 1);
        List<TrailPoint> next = new ArrayList<>(keep + 1);
        next.addAll(trail.subList(trail.size() - keep, trail.size()));
        next.add(point);
        return List.copyOf(next);
    }

    private static <T> T coalesce(T newer, T older) {
        return newer != null ? newer : older;
    }

    @Override
    public Optional<AircraftState> get(String icao24) {
        return Optional.ofNullable(states.get(icao24));
    }

    @Override
    public List<AircraftState> query(BoundingBox bbox, int limit) {
        List<AircraftState> result = new ArrayList<>();
        if (bbox == null) {
            for (AircraftState s : states.values()) {
                result.add(s);
                if (result.size() >= limit) {
                    break;
                }
            }
            return result;
        }
        // Visit only the grid cells the box overlaps. An aircraft moving between cells at this instant could be
        // seen twice, so de-duplicate.
        Set<String> seen = new HashSet<>();
        Grid.forEachCell(bbox, cell -> {
            Set<String> ids = cells.get(cell);
            if (ids == null || result.size() >= limit) {
                return;
            }
            for (String id : ids) {
                AircraftState s = states.get(id);
                if (s != null && bbox.contains(s.lat(), s.lon()) && seen.add(id)) {
                    result.add(s);
                    if (result.size() >= limit) {
                        return;
                    }
                }
            }
        });
        return result;
    }

    @Override
    public List<Nearby> nearby(double lat, double lon, double radiusNm, int limit) {
        double dLat = radiusNm / 60.0;
        double dLon = radiusNm / (60.0 * Math.max(0.01, Math.cos(Math.toRadians(lat))));
        BoundingBox box = new BoundingBox(Math.min(90, lat + dLat), Math.max(-90, lat - dLat),
                Math.min(180, lon + dLon), Math.max(-180, lon - dLon));
        return query(box, Integer.MAX_VALUE).stream()
                .map(s -> new Nearby(s, Geo.distanceNm(lat, lon, s.lat(), s.lon())))
                .filter(n -> n.distanceNm() <= radiusNm)
                .sorted(Comparator.comparingDouble(Nearby::distanceNm))
                .limit(limit)
                .toList();
    }

    @Override
    public List<AircraftState> search(String query, int limit) {
        String q = query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            return List.of();
        }
        String qNoDash = q.replace("-", "");
        return states.values().stream()
                .filter(s -> s.icao24().startsWith(q)
                        || (s.callsign() != null && s.callsign().toLowerCase(Locale.ROOT).contains(q))
                        || (s.registration() != null
                        && s.registration().toLowerCase(Locale.ROOT).replace("-", "").contains(qNoDash)))
                .sorted(Comparator.comparing((AircraftState s) -> rank(s, q))
                        .thenComparing(s -> s.callsign() == null ? "~" : s.callsign()))
                .limit(limit)
                .toList();
    }

    private static int rank(AircraftState s, String q) {
        if (s.icao24().equals(q) || (s.callsign() != null && s.callsign().equalsIgnoreCase(q))) {
            return 0;
        }
        if (s.callsign() != null && s.callsign().toLowerCase(Locale.ROOT).startsWith(q)) {
            return 1;
        }
        return 2;
    }

    @Override
    public int size() {
        return states.size();
    }

    @Override
    public Optional<Instant> newestPositionTime() {
        return Optional.ofNullable(newestPositionTime.get());
    }

    @Override
    public int evictExpired(Instant now) {
        Instant cutoff = now.minus(removeAfter);
        int count = 0;
        for (Map.Entry<String, AircraftState> e : states.entrySet()) {
            AircraftState s = e.getValue();
            if (s.positionTime().isBefore(cutoff) && states.remove(e.getKey(), s)) {
                Set<String> cell = cells.get(Grid.cell(s.lat(), s.lon()));
                if (cell != null) {
                    cell.remove(e.getKey());
                }
                removed.put(e.getKey(), RemovalReason.STALE);
                count++;
            }
        }
        return count;
    }

    @Override
    public ChangeSet drainChanges() {
        List<AircraftState> changed = new ArrayList<>();
        for (Iterator<String> it = dirty.iterator(); it.hasNext(); ) {
            String key = it.next();
            it.remove();
            AircraftState s = states.get(key); // read after removing the flag, so the newest state is sent
            if (s != null) {
                changed.add(s);
            }
        }
        Map<String, RemovalReason> gone = new HashMap<>();
        for (Iterator<Map.Entry<String, RemovalReason>> it = removed.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, RemovalReason> e = it.next();
            it.remove();
            if (!states.containsKey(e.getKey())) { // evicted then re-added: the upsert wins
                gone.put(e.getKey(), e.getValue());
            }
        }
        return new ChangeSet(changed, gone);
    }
}
