package com.aerotrack.model;

import java.time.Instant;

/**
 * One normalized observation of an aircraft, produced by a provider adapter.
 * Missing values are null: never zero or guessed (HLD 3.1).
 *
 * @param icao24       lowercase hex address; a leading "~" marks a non-ICAO address
 * @param positionTime when lat/lon were last measured (provider time minus seen_pos), UTC
 * @param fieldsTime   when the non-position fields were last updated (provider time minus seen), UTC
 * @param receivedTime when this backend received the report
 */
public record PositionReport(
        String icao24,
        String callsign,
        String registration,
        String typeCode,
        Double lat,
        Double lon,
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
        boolean synthetic) {

    public boolean hasPosition() {
        return lat != null && lon != null && positionTime != null;
    }

    public boolean nonIcao() {
        return icao24 != null && icao24.startsWith("~");
    }

    /** Copy without position, used when the position fails validation but other fields are still usable. */
    public PositionReport withoutPosition() {
        return new PositionReport(icao24, callsign, registration, typeCode, null, null, altitudeBaroFt, onGround,
                groundSpeedKt, trackDeg, verticalRateFpm, squawk, null, fieldsTime, receivedTime, source,
                sourceType, synthetic);
    }

    public PositionReport withSource(String newSource) {
        return new PositionReport(icao24, callsign, registration, typeCode, lat, lon, altitudeBaroFt, onGround,
                groundSpeedKt, trackDeg, verticalRateFpm, squawk, positionTime, fieldsTime, receivedTime, newSource,
                sourceType, synthetic);
    }

    public PositionReport withTrack(Double newTrack) {
        return new PositionReport(icao24, callsign, registration, typeCode, lat, lon, altitudeBaroFt, onGround,
                groundSpeedKt, newTrack, verticalRateFpm, squawk, positionTime, fieldsTime, receivedTime, source,
                sourceType, synthetic);
    }

    public PositionReport withGroundSpeed(Double newSpeed) {
        return new PositionReport(icao24, callsign, registration, typeCode, lat, lon, altitudeBaroFt, onGround,
                newSpeed, trackDeg, verticalRateFpm, squawk, positionTime, fieldsTime, receivedTime, source,
                sourceType, synthetic);
    }
}
