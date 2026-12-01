package com.aerotrack.alert;

import java.time.Instant;

/** One alert that fired, as shown in the app. */
public record AlertEvent(long id, Long ruleId, String kind, String icao24, String message, Double lat, Double lon,
                         Instant createdAt, boolean read) {
}
