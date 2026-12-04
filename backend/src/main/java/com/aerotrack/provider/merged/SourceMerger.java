package com.aerotrack.provider.merged;

import com.aerotrack.model.PositionReport;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Merge rules for a primary source and a slower second one (HLD phase 5). Aircraft are matched by ICAO 24-bit
 * address.
 * <ol>
 *   <li>The primary source wins: its reports pass through unchanged.</li>
 *   <li>A second-source position is used only when the primary has had no position for that aircraft for at least
 *       {@code holdOff}. This stops one aircraft jumping back and forth between two slightly different tracks, and
 *       lets the second source fill gaps the primary cannot see.</li>
 *   <li>Second-source reports without a position are dropped: they add nothing the primary does not give.</li>
 * </ol>
 * The state store's usual checks (older positions ignored, impossible jumps refused) apply afterwards, and each
 * aircraft keeps the name of the source its current position came from. Not thread-safe: one ingestion thread.
 */
final class SourceMerger {

    private static final Duration FORGET_AFTER = Duration.ofMinutes(10);

    private final Duration holdOff;
    private final Map<String, Instant> primaryPosition = new HashMap<>();

    SourceMerger(Duration holdOff) {
        this.holdOff = holdOff;
    }

    List<PositionReport> merge(List<PositionReport> primary, List<PositionReport> secondary, Instant now) {
        List<PositionReport> out = new ArrayList<>(primary.size() + secondary.size());
        for (PositionReport r : primary) {
            if (r.icao24() != null && r.hasPosition()) {
                primaryPosition.merge(r.icao24(), r.positionTime(), (a, b) -> a.isAfter(b) ? a : b);
            }
            out.add(r);
        }
        for (PositionReport r : secondary) {
            if (r.icao24() == null || !r.hasPosition()) {
                continue;
            }
            Instant seen = primaryPosition.get(r.icao24());
            if (seen == null || !r.positionTime().isBefore(seen.plus(holdOff))) {
                out.add(r);
            }
        }
        primaryPosition.values().removeIf(t -> t.isBefore(now.minus(FORGET_AFTER)));
        return out;
    }

    int remembered() {
        return primaryPosition.size();
    }
}
