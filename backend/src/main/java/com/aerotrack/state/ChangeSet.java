package com.aerotrack.state;

import com.aerotrack.model.AircraftState;

import java.util.List;
import java.util.Map;

/**
 * Coalesced changes since the last drain: only the newest state per aircraft.
 *
 * @param changed aircraft added or updated (current state)
 * @param removed aircraft removed from the store, with the reason
 */
public record ChangeSet(List<AircraftState> changed, Map<String, RemovalReason> removed) {

    public boolean isEmpty() {
        return changed.isEmpty() && removed.isEmpty();
    }
}
