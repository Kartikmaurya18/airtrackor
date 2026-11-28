package com.aerotrack.state;

import com.aerotrack.config.AeroTrackProperties;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.ScheduledFuture;

/**
 * The single consumer of {@link StateStore#drainChanges()}: once per batch interval it drains the coalesced
 * changes and hands the same set to every {@link ChangeListener} (live publisher, history sampler, and later a
 * broker publisher when instances are split).
 */
@Component
public class ChangeDispatcher implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ChangeDispatcher.class);

    private final StateStore store;
    private final ObjectProvider<ChangeListener> listeners;
    private final TaskScheduler scheduler;
    private final AeroTrackProperties.Realtime cfg;
    private final Timer dispatchTimer;
    private ScheduledFuture<?> task;

    public ChangeDispatcher(StateStore store, ObjectProvider<ChangeListener> listeners, TaskScheduler scheduler,
                            AeroTrackProperties props, MeterRegistry registry) {
        this.store = store;
        this.listeners = listeners;
        this.scheduler = scheduler;
        this.cfg = props.realtime();
        this.dispatchTimer = Timer.builder("aerotrack.changes.dispatch")
                .description("Drain state changes and hand them to all listeners, per batch")
                .publishPercentiles(0.5, 0.95, 0.99).register(registry);
    }

    /** Drains and dispatches once. Public for tests. */
    public void dispatch() {
        dispatchTimer.record(() -> {
            ChangeSet changes = store.drainChanges();
            List<ChangeListener> all = listeners.orderedStream().toList();
            for (ChangeListener l : all) {
                try {
                    l.onChanges(changes);
                } catch (RuntimeException e) {
                    log.error("Change listener {} failed", l.getClass().getSimpleName(), e);
                }
            }
        });
    }

    @Override
    public void start() {
        task = scheduler.scheduleWithFixedDelay(this::dispatch, cfg.batchInterval());
    }

    @Override
    public void stop() {
        if (task != null) {
            task.cancel(false);
            task = null;
        }
    }

    @Override
    public boolean isRunning() {
        return task != null;
    }
}
