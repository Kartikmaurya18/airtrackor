package com.aerotrack.history;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.AircraftState;
import com.aerotrack.state.ChangeListener;
import com.aerotrack.state.ChangeSet;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Decides which positions are worth storing (HLD 3.3): one point per aircraft every sample interval, or sooner
 * on a significant change (turn, climb or descent, ground/air change). Only sources whose terms allow storage
 * are recorded; everything else is ignored here, never written.
 */
@Component
@ConditionalOnProperty(name = "aerotrack.history.enabled", havingValue = "true")
public class HistorySampler implements ChangeListener {

    private record Last(java.time.Instant time, Double track, Integer altitude, Boolean onGround) {
    }

    private final HistoryWriter writer;
    private final Duration sampleInterval;
    private final double trackChangeDeg;
    private final int altitudeChangeFt;
    private final Set<String> storeSources;
    private final Map<String, Last> last = new ConcurrentHashMap<>();

    public HistorySampler(HistoryWriter writer, AeroTrackProperties props) {
        AeroTrackProperties.History cfg = props.history();
        this.writer = writer;
        this.sampleInterval = cfg.sampleInterval();
        this.trackChangeDeg = cfg.significantTrackChangeDeg();
        this.altitudeChangeFt = cfg.significantAltitudeChangeFt();
        this.storeSources = Set.copyOf(cfg.storeSources());
    }

    @Override
    public void onChanges(ChangeSet changes) {
        for (AircraftState s : changes.changed()) {
            if (storeSources.contains(s.source()) && shouldRecord(s)) {
                last.put(s.icao24(), new Last(s.positionTime(), s.trackDeg(), s.altitudeBaroFt(), s.onGround()));
                writer.offer(HistoryRow.of(s));
            }
        }
        changes.removed().keySet().forEach(last::remove);
    }

    boolean shouldRecord(AircraftState s) {
        Last prev = last.get(s.icao24());
        if (prev == null) {
            return true;
        }
        if (!s.positionTime().isAfter(prev.time())) {
            return false;
        }
        if (Duration.between(prev.time(), s.positionTime()).compareTo(sampleInterval) >= 0) {
            return true;
        }
        if (!Objects.equals(prev.onGround(), s.onGround())) {
            return true;
        }
        if (prev.track() != null && s.trackDeg() != null) {
            double diff = Math.abs(((s.trackDeg() - prev.track() + 540) % 360) - 180);
            if (diff >= trackChangeDeg) {
                return true;
            }
        }
        return prev.altitude() != null && s.altitudeBaroFt() != null
                && Math.abs(s.altitudeBaroFt() - prev.altitude()) >= altitudeChangeFt;
    }
}
