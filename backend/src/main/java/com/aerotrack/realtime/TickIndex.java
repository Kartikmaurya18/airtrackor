package com.aerotrack.realtime;

import com.aerotrack.model.AircraftState;
import com.aerotrack.model.BoundingBox;
import com.aerotrack.model.Grid;
import com.aerotrack.state.ChangeSet;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * One batch of changes, indexed once and shared by every client: by ICAO24, and by grid cell, so a client
 * looks only at the cells its viewport covers instead of every change (fan-out cost no longer grows as
 * clients x changes).
 */
final class TickIndex {

    final ChangeSet changes;
    final Map<String, AircraftState> byId;
    private final Map<Integer, List<AircraftState>> byCell;

    private TickIndex(ChangeSet changes) {
        this.changes = changes;
        this.byId = new HashMap<>(changes.changed().size() * 2);
        this.byCell = new HashMap<>();
        for (AircraftState s : changes.changed()) {
            byId.put(s.icao24(), s);
            byCell.computeIfAbsent(Grid.cell(s.lat(), s.lon()), c -> new ArrayList<>()).add(s);
        }
    }

    static TickIndex of(ChangeSet changes) {
        return new TickIndex(changes);
    }

    /** Changed aircraft inside the box. */
    void forEachInBox(BoundingBox box, Consumer<AircraftState> consumer) {
        if (byCell.isEmpty()) {
            return;
        }
        Grid.forEachCell(box, cell -> {
            List<AircraftState> list = byCell.get(cell);
            if (list != null) {
                for (AircraftState s : list) {
                    if (box.contains(s.lat(), s.lon())) {
                        consumer.accept(s);
                    }
                }
            }
        });
    }
}
