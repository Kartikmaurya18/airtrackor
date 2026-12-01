package com.aerotrack.saved;

/** The account already has as many saved items of this kind as allowed (409 Conflict). */
public class LimitReachedException extends RuntimeException {
    public LimitReachedException(String message) {
        super(message);
    }
}
