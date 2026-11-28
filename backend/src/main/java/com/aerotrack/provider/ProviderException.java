package com.aerotrack.provider;

import java.time.Duration;
import java.util.Optional;

/** A failed poll. {@code retryAfter} carries the provider's own retry instruction, when it gave one. */
public class ProviderException extends Exception {

    private final transient Duration retryAfter;

    public ProviderException(String message, Throwable cause) {
        this(message, cause, null);
    }

    public ProviderException(String message, Throwable cause, Duration retryAfter) {
        super(message, cause);
        this.retryAfter = retryAfter;
    }

    public Optional<Duration> retryAfter() {
        return Optional.ofNullable(retryAfter);
    }
}
