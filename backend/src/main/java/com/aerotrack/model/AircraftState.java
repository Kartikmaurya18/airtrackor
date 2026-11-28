package com.aerotrack.model;

import java.time.Instant;
import java.util.List;

/**
 * Latest known picture of one aircraft. Immutable; the state store replaces it on every accepted change.
 *
 * @param version increases by one for every visible change; clients use it to ignore older copies
 * @param trail   short in-memory session trail, oldest first
 */
public record AircraftState(
        String icao24,
        String callsign,
        String registration,
        String typeCode,
        double lat,
        double lon,
        Integer altitudeBaroFt,
        Boolean onGround,
        Double groundSpeedKt,
        Double trackDeg,
        Integer verticalRateFpm,
        String squawk,
        Instant positionTime,
        Instant fieldsTime,
        Instant receivedTime,
        String source,
        String sourceType,
        boolean synthetic,
        long version,
        List<TrailPoint> trail) {

    public boolean nonIcao() {
        return icao24.startsWith("~");
    }

    public Freshness freshness(Instant now, java.time.Duration liveFor) {
        return positionTime.plus(liveFor).isBefore(now) ? Freshness.STALE : Freshness.LIVE;
    }
}
