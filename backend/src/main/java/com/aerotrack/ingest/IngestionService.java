package com.aerotrack.ingest;

import com.aerotrack.model.PositionReport;
import com.aerotrack.provider.AircraftProvider;
import com.aerotrack.provider.ProviderException;
import com.aerotrack.state.ApplyResult;
import com.aerotrack.state.StateStore;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Polls the active provider on its interval, validates and applies every report. On failure it backs off
 * exponentially with random jitter and honours the provider's Retry-After; the live map keeps showing aging
 * data and the UI shows "feed delayed". It never invents movement.
 */
@Service
@ConditionalOnProperty(name = "aerotrack.ingest.enabled", havingValue = "true", matchIfMissing = true)
public class IngestionService implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(IngestionService.class);
    private static final Duration MAX_BACKOFF = Duration.ofSeconds(60);

    private final AircraftProvider provider;
    private final StateStore store;
    private final FeedHealth health;
    private final Map<ApplyResult.Outcome, Counter> outcomeCounters = new EnumMap<>(ApplyResult.Outcome.class);
    private final Counter pollFailures;
    private final Timer batchTimer;

    private volatile boolean running;
    private Thread worker;

    public IngestionService(AircraftProvider provider, StateStore store, FeedHealth health, MeterRegistry registry) {
        this.provider = provider;
        this.store = store;
        this.health = health;
        for (ApplyResult.Outcome o : ApplyResult.Outcome.values()) {
            outcomeCounters.put(o, Counter.builder("aerotrack.ingest.reports")
                    .tag("outcome", o.name().toLowerCase()).register(registry));
        }
        this.pollFailures = Counter.builder("aerotrack.ingest.poll.failures").register(registry);
        this.batchTimer = Timer.builder("aerotrack.ingest.batch.processing")
                .description("Normalize, validate and update state for one polled batch")
                .publishPercentiles(0.5, 0.95).register(registry);
        Gauge.builder("aerotrack.aircraft.active", store, StateStore::size).register(registry);
    }

    /** Polls once and applies the batch. Public for tests. */
    public int pollOnce() throws ProviderException {
        List<PositionReport> reports = provider.poll();
        batchTimer.record(() -> {
            for (PositionReport r : reports) {
                outcomeCounters.get(store.apply(r).outcome()).increment();
            }
        });
        health.recordSuccess(reports.size());
        return reports.size();
    }

    private void loop() {
        log.info("Ingestion started: source={} interval={}", provider.id(), provider.pollInterval());
        boolean loggedFirst = false;
        while (running) {
            long started = System.nanoTime();
            Duration wait;
            try {
                int n = pollOnce();
                if (!loggedFirst) {
                    log.info("First batch from {}: {} reports, {} aircraft in state", provider.id(), n, store.size());
                    loggedFirst = true;
                }
                Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
                wait = provider.pollInterval().minus(elapsed);
            } catch (ProviderException e) {
                wait = onFailure(e.getMessage(), e.retryAfter().orElse(null));
            } catch (RuntimeException e) {
                log.error("Unexpected ingestion error", e);
                wait = onFailure(e.getClass().getSimpleName() + ": " + e.getMessage(), null);
            }
            sleep(wait);
        }
        log.info("Ingestion stopped");
    }

    private Duration onFailure(String message, Duration retryAfter) {
        pollFailures.increment();
        int failures = health.recordFailure(message);
        Duration backoff = backoff(provider.pollInterval(), failures);
        if (retryAfter != null && retryAfter.compareTo(backoff) > 0) {
            backoff = retryAfter;
        }
        log.warn("Poll failed ({} in a row): {}. Retrying in {} ms", failures, message, backoff.toMillis());
        return backoff;
    }

    static Duration backoff(Duration base, int failures) {
        long baseMs = Math.max(1000, base.toMillis());
        long exp = baseMs * (1L << Math.min(failures - 1, 10));
        long capped = Math.min(exp, MAX_BACKOFF.toMillis());
        double jitter = 0.75 + ThreadLocalRandom.current().nextDouble() * 0.5;
        return Duration.ofMillis(Math.max(baseMs, Math.round(capped * jitter)));
    }

    private void sleep(Duration d) {
        if (d.isNegative() || d.isZero()) {
            return;
        }
        try {
            Thread.sleep(d);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            running = false;
        }
    }

    @Override
    public void start() {
        running = true;
        worker = Thread.ofVirtual().name("ingest-" + provider.id()).start(this::loop);
    }

    @Override
    public void stop() {
        running = false;
        if (worker != null) {
            worker.interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
