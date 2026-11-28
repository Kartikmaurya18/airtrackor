package com.aerotrack.model;

import java.time.Instant;

public record TrailPoint(double lat, double lon, Integer altitudeBaroFt, Instant time) {
}
