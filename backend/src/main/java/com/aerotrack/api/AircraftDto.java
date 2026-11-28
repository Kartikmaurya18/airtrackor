package com.aerotrack.api;

import com.aerotrack.model.AircraftState;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.aerotrack.model.Freshness;

import java.time.Duration;
import java.time.Instant;

/**
 * Wire format for one aircraft (REST and WebSocket). Null means the field was not reported.
 * {@code freshness} is set on REST responses only; stream clients compute it from positionTime, because a
 * shared, cached stream encoding would otherwise carry an outdated value.
 */
public record AircraftDto(
        String icao24,
        boolean nonIcao,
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
        Instant receivedTime,
        @JsonInclude(JsonInclude.Include.NON_NULL) Freshness freshness,
        String source,
        String sourceType,
        boolean synthetic,
        long version) {

    public static AircraftDto from(AircraftState s, Instant now, Duration liveFor) {
        return new AircraftDto(s.icao24(), s.nonIcao(), s.callsign(), s.registration(), s.typeCode(), s.lat(), s.lon(),
                s.altitudeBaroFt(), s.onGround(), s.groundSpeedKt(), s.trackDeg(), s.verticalRateFpm(), s.squawk(),
                s.positionTime(), s.receivedTime(), s.freshness(now, liveFor), s.source(), s.sourceType(),
                s.synthetic(), s.version());
    }

    public static AircraftDto forStream(AircraftState s) {
        return new AircraftDto(s.icao24(), s.nonIcao(), s.callsign(), s.registration(), s.typeCode(), s.lat(), s.lon(),
                s.altitudeBaroFt(), s.onGround(), s.groundSpeedKt(), s.trackDeg(), s.verticalRateFpm(), s.squawk(),
                s.positionTime(), s.receivedTime(), null, s.source(), s.sourceType(), s.synthetic(), s.version());
    }
}
