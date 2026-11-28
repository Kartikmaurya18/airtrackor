package com.aerotrack.weather;

import java.time.Instant;
import java.util.List;

/**
 * A decoded METAR (routine airport weather report). Values the report does not contain are null.
 *
 * @param visibilityM     prevailing visibility in metres; 10000 means "10 km or more"
 * @param ceilingFt       lowest broken/overcast cloud base or vertical visibility, feet above the airport
 * @param flightCategory  VFR, MVFR, IFR or LIFR as given by the weather service
 * @param lowVisibility   visibility under 1,500 m or ceiling under 500 ft: arrivals are likely to slow down
 */
public record Metar(
        String station,
        Instant observed,
        String raw,
        Integer windDirDeg,
        boolean windVariable,
        Integer windSpeedKt,
        Integer windGustKt,
        Integer visibilityM,
        Integer ceilingFt,
        String flightCategory,
        List<String> weather,
        Double tempC,
        Double dewpointC,
        Integer qnhHpa,
        boolean lowVisibility,
        String summary) {
}
