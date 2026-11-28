package com.aerotrack.realtime;

import com.aerotrack.model.AircraftState;
import com.aerotrack.model.BoundingBox;
import com.aerotrack.state.ChangeSet;
import com.aerotrack.state.RemovalReason;
import com.aerotrack.state.StateStore;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What one browser should see, without any I/O (unit-tested directly).
 *
 * <p>Keeps only the newest pending state per aircraft, so a client that cannot keep up receives the latest
 * picture rather than a growing queue: pending data is bounded by the number of aircraft, not by time.
 * {@code known} is the set of aircraft this client currently has, used to send REMOVE for aircraft that went
 * stale or left the viewport.
 *
 * <p>Level of detail: a zoomed-out client gets UPDATEs at most every {@code updateIntervalMs}; in between,
 * changes keep coalescing, so it still receives the newest state, just less often (bandwidth).
 */
final class ClientView {

    record Subscription(String subId, BoundingBox bbox, long updateIntervalMs) {
    }

    sealed interface Outbound permits Snapshot, Update {
    }

    record Snapshot(String subId, long seq, List<AircraftState> aircraft, boolean truncated) implements Outbound {
    }

    record Update(String subId, long seq, List<AircraftState> upserts, Map<String, RemovalReason> removes)
            implements Outbound {
    }

    private Subscription subscription;
    private boolean snapshotPending;
    private final Map<String, AircraftState> pendingUpserts = new LinkedHashMap<>();
    private final Map<String, RemovalReason> pendingRemoves = new LinkedHashMap<>();
    private final Set<String> known = new HashSet<>();
    private long seq;
    private long superseded;
    private long lastUpdateAtMs = Long.MIN_VALUE;

    synchronized void subscribe(String subId, BoundingBox bbox) {
        subscribe(subId, bbox, 0);
    }

    /** Replaces the subscription; the next message will be a fresh SNAPSHOT for the new area. */
    synchronized void subscribe(String subId, BoundingBox bbox, long updateIntervalMs) {
        subscription = new Subscription(subId, bbox, Math.max(0, updateIntervalMs));
        snapshotPending = true;
        pendingUpserts.clear();
        pendingRemoves.clear();
    }

    synchronized boolean merge(ChangeSet changes) {
        return merge(TickIndex.of(changes));
    }

    /** Folds a batch of changes into the pending state. Returns true if there is something to send. */
    synchronized boolean merge(TickIndex tick) {
        if (subscription == null) {
            return false;
        }
        if (snapshotPending) {
            return true; // the snapshot reads current state, which already includes these changes
        }
        BoundingBox bbox = subscription.bbox();

        // Inside the viewport: only the cells it covers.
        tick.forEachInBox(bbox, s -> {
            if (pendingUpserts.put(s.icao24(), s) != null) {
                superseded++;
            }
            pendingRemoves.remove(s.icao24());
        });

        // Known aircraft that moved out of the viewport: walk whichever is smaller.
        if (!known.isEmpty() && !tick.byId.isEmpty()) {
            if (known.size() <= tick.byId.size()) {
                for (String id : known) {
                    AircraftState s = tick.byId.get(id);
                    if (s != null && !bbox.contains(s.lat(), s.lon())) {
                        leftViewport(id);
                    }
                }
            } else {
                for (AircraftState s : tick.byId.values()) {
                    if (known.contains(s.icao24()) && !bbox.contains(s.lat(), s.lon())) {
                        leftViewport(s.icao24());
                    }
                }
            }
        }

        for (Map.Entry<String, RemovalReason> e : tick.changes.removed().entrySet()) {
            pendingUpserts.remove(e.getKey());
            if (known.contains(e.getKey())) {
                pendingRemoves.put(e.getKey(), e.getValue());
            }
        }
        return !pendingUpserts.isEmpty() || !pendingRemoves.isEmpty();
    }

    private void leftViewport(String id) {
        pendingUpserts.remove(id);
        pendingRemoves.put(id, RemovalReason.LEFT_VIEWPORT);
    }

    synchronized Outbound next(StateStore store, int maxSnapshotAircraft) {
        return next(store, maxSnapshotAircraft, Long.MAX_VALUE);
    }

    /** Takes the next data message to send, or null. Updates {@code known} as if it was delivered. */
    synchronized Outbound next(StateStore store, int maxSnapshotAircraft, long nowMs) {
        if (subscription == null) {
            return null;
        }
        if (snapshotPending) {
            snapshotPending = false;
            pendingUpserts.clear();
            pendingRemoves.clear();
            List<AircraftState> found = store.query(subscription.bbox(), maxSnapshotAircraft + 1);
            boolean truncated = found.size() > maxSnapshotAircraft;
            List<AircraftState> aircraft = truncated ? found.subList(0, maxSnapshotAircraft) : found;
            known.clear();
            aircraft.forEach(a -> known.add(a.icao24()));
            lastUpdateAtMs = nowMs;
            return new Snapshot(subscription.subId(), ++seq, List.copyOf(aircraft), truncated);
        }
        if (pendingUpserts.isEmpty() && pendingRemoves.isEmpty()) {
            return null;
        }
        if (lastUpdateAtMs != Long.MIN_VALUE && nowMs - lastUpdateAtMs < subscription.updateIntervalMs()) {
            return null; // throttled (low zoom): keep coalescing until the interval has passed
        }
        List<AircraftState> upserts = new ArrayList<>(pendingUpserts.values());
        upserts.forEach(a -> known.add(a.icao24()));
        Map<String, RemovalReason> removes = new LinkedHashMap<>();
        pendingRemoves.forEach((id, reason) -> {
            if (known.remove(id)) {
                removes.put(id, reason);
            }
        });
        pendingUpserts.clear();
        pendingRemoves.clear();
        if (upserts.isEmpty() && removes.isEmpty()) {
            return null;
        }
        lastUpdateAtMs = nowMs;
        return new Update(subscription.subId(), ++seq, upserts, removes);
    }

    synchronized boolean hasSubscription() {
        return subscription != null;
    }

    synchronized int knownCount() {
        return known.size();
    }

    /** Pending updates replaced by a newer one before they were sent (a measure of slow or throttled clients). */
    synchronized long supersededCount() {
        return superseded;
    }
}
