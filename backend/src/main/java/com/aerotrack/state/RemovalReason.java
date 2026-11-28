package com.aerotrack.state;

import com.fasterxml.jackson.annotation.JsonValue;

public enum RemovalReason {
    /** Position older than the removal threshold. */
    STALE("stale"),
    /** Still tracked, but outside this client's viewport. */
    LEFT_VIEWPORT("left_viewport");

    private final String wire;

    RemovalReason(String wire) {
        this.wire = wire;
    }

    @JsonValue
    public String wire() {
        return wire;
    }
}
