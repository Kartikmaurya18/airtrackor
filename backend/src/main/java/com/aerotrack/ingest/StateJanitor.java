package com.aerotrack.ingest;

import com.aerotrack.state.StateStore;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;

/** Removes aircraft whose position is older than the removal threshold (default 60 s). */
@Component
public class StateJanitor {

    private final StateStore store;
    private final Clock clock;

    public StateJanitor(StateStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 1000, initialDelay = 1000)
    public void evict() {
        store.evictExpired(clock.instant());
    }
}
