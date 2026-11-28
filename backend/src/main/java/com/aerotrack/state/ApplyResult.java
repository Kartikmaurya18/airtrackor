package com.aerotrack.state;

import com.aerotrack.validation.ReportValidator;

import java.util.Set;

public record ApplyResult(Outcome outcome, Set<ReportValidator.Issue> issues) {

    public enum Outcome {
        /** First position for this aircraft. */
        ADDED,
        /** Newer position and/or newer fields with a visible change. */
        UPDATED,
        /** Same position time (or nothing newer and nothing changed). */
        DUPLICATE,
        /** Older position time than the stored state; ignored for position. */
        OUT_OF_ORDER,
        /** Unknown aircraft without usable coordinates: no marker is created. */
        IGNORED_NO_POSITION,
        /** Invalid identity. */
        REJECTED
    }
}
