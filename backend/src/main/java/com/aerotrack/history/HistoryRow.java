package com.aerotrack.history;

import com.aerotrack.model.AircraftState;

import java.time.Instant;

/** One stored position. Missing values stay null. */
public record HistoryRow(
        String icao24,
        Instant positionTime,
        double lat,
        double lon,
        Integer altitudeBaroFt,
        Boolean onGround,
        Double groundSpeedKt,
        Double trackDeg,
        Integer verticalRateFpm,
        String callsign,
        String source,
        boolean synthetic) {

    static HistoryRow of(AircraftState s) {
        return new HistoryRow(s.icao24(), s.positionTime(), s.lat(), s.lon(), s.altitudeBaroFt(), s.onGround(),
                s.groundSpeedKt(), s.trackDeg(), s.verticalRateFpm(), s.callsign(), s.source(), s.synthetic());
    }
}
