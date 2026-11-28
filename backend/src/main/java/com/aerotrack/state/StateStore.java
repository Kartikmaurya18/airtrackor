package com.aerotrack.state;

import com.aerotrack.model.AircraftState;
import com.aerotrack.model.BoundingBox;
import com.aerotrack.model.PositionReport;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Latest state per aircraft plus a short trail. In memory for the MVP; a Valkey-backed implementation can
 * replace it when a second instance needs shared state (HLD section 7).
 */
public interface StateStore {

    ApplyResult apply(PositionReport report);

    Optional<AircraftState> get(String icao24);

    List<AircraftState> query(BoundingBox bbox, int limit);

    /** Aircraft within radiusNm of a point, nearest first. */
    List<Nearby> nearby(double lat, double lon, double radiusNm, int limit);

    record Nearby(AircraftState aircraft, double distanceNm) {
    }

    /** Case-insensitive match on callsign, ICAO24 or registration among current aircraft. */
    List<AircraftState> search(String query, int limit);

    int size();

    Optional<Instant> newestPositionTime();

    /** Removes aircraft whose position is older than the removal threshold. Returns how many were removed. */
    int evictExpired(Instant now);

    /** Returns and clears everything that changed since the previous call. Safe to call from one thread. */
    ChangeSet drainChanges();
}
