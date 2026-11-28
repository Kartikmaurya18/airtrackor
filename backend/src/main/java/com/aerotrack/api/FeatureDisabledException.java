package com.aerotrack.api;

/** A feature that needs the database was called while persistence is off (no "db" profile). */
public class FeatureDisabledException extends RuntimeException {
    public FeatureDisabledException(String message) {
        super(message);
    }
}
