package com.aerotrack.ingest;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.provider.AircraftProvider;
import com.aerotrack.provider.SourceInfo;
import com.aerotrack.state.StateStore;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

/** Tracks whether the upstream feed is delivering. Shown in /health, WebSocket heartbeats and the UI banner. */
@Component
public class FeedHealth {

    public enum Status { STARTING, OK, DELAYED }

    private final Clock clock;
    private final Duration delayedAfter;
    private final AircraftProvider provider;
    private final StateStore store;

    private volatile Instant lastAttempt;
    private volatile Instant lastSuccess;
    private volatile String lastError;
    private volatile int lastBatchSize;
    private final AtomicInteger consecutiveFailures = new AtomicInteger();

    public FeedHealth(Clock clock, AeroTrackProperties props, AircraftProvider provider, StateStore store,
                      MeterRegistry registry) {
        Gauge.builder("aerotrack.feed.delayed", this, f -> f.snapshot().status() == Status.DELAYED ? 1 : 0)
                .description("1 while the aircraft feed is delayed").register(registry);
        Gauge.builder("aerotrack.feed.last.success.age", this, FeedHealth::lastSuccessAgeSeconds)
                .baseUnit("seconds").description("Seconds since the feed last delivered").register(registry);
        this.clock = clock;
        this.delayedAfter = props.freshness().feedDelayedAfter();
        this.provider = provider;
        this.store = store;
    }

    private double lastSuccessAgeSeconds() {
        Instant last = lastSuccess;
        return last == null ? Double.NaN : Duration.between(last, clock.instant()).toMillis() / 1000.0;
    }

    void recordSuccess(int batchSize) {
        Instant now = clock.instant();
        lastAttempt = now;
        lastSuccess = now;
        lastBatchSize = batchSize;
        lastError = null;
        consecutiveFailures.set(0);
    }

    int recordFailure(String error) {
        lastAttempt = clock.instant();
        lastError = error;
        return consecutiveFailures.incrementAndGet();
    }

    public Snapshot snapshot() {
        Instant now = clock.instant();
        Status status;
        if (lastSuccess == null) {
            status = consecutiveFailures.get() > 0 ? Status.DELAYED : Status.STARTING;
        } else {
            status = lastSuccess.plus(delayedAfter).isBefore(now) ? Status.DELAYED : Status.OK;
        }
        Instant newest = store.newestPositionTime().orElse(null);
        return new Snapshot(status, provider.info(), now, lastSuccess, lastAttempt, consecutiveFailures.get(),
                lastError, lastBatchSize, store.size(), newest);
    }

    /**
     * @param newestPositionTime newest position seen from the feed; its age is the "data age" shown to users
     */
    public record Snapshot(
            Status status,
            SourceInfo source,
            Instant serverTime,
            Instant lastSuccess,
            Instant lastAttempt,
            int consecutiveFailures,
            String lastError,
            int lastBatchSize,
            int aircraftCount,
            Instant newestPositionTime) {
    }
}
