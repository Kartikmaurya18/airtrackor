package com.aerotrack.realtime;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.ingest.FeedHealth;
import com.aerotrack.state.ChangeListener;
import com.aerotrack.state.ChangeSet;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

import java.util.concurrent.ScheduledFuture;

/**
 * Hands each batch of changes (from {@link com.aerotrack.state.ChangeDispatcher}) to every client, and every
 * heartbeat interval sends feed status. Clients are offered every batch, even an empty one, so a client whose
 * update rate is throttled (low zoom) still gets its pending changes when its interval elapses.
 */
@Component
public class LivePublisher implements ChangeListener, SmartLifecycle {

    private final AircraftWebSocketHandler handler;
    private final StreamEncoder encoder;
    private final FeedHealth feedHealth;
    private final TaskScheduler scheduler;
    private final AeroTrackProperties.Realtime cfg;
    private ScheduledFuture<?> heartbeatTask;

    public LivePublisher(AircraftWebSocketHandler handler, StreamEncoder encoder, FeedHealth feedHealth,
                         TaskScheduler scheduler, AeroTrackProperties props) {
        this.handler = handler;
        this.encoder = encoder;
        this.feedHealth = feedHealth;
        this.scheduler = scheduler;
        this.cfg = props.realtime();
    }

    @Override
    public void onChanges(ChangeSet changes) {
        encoder.forget(changes.removed().keySet());
        TickIndex tick = TickIndex.of(changes); // indexed once, shared by every client
        for (ClientConnection c : handler.connections()) {
            c.offer(tick);
        }
    }

    void publishHeartbeat() {
        if (handler.sessionCount() == 0) {
            return;
        }
        String hb = encoder.heartbeat(feedHealth.snapshot());
        for (ClientConnection c : handler.connections()) {
            c.offerHeartbeat(hb);
        }
    }

    @Override
    public void start() {
        heartbeatTask = scheduler.scheduleWithFixedDelay(this::publishHeartbeat, cfg.heartbeatInterval());
    }

    @Override
    public void stop() {
        if (heartbeatTask != null) {
            heartbeatTask.cancel(false);
            heartbeatTask = null;
        }
    }

    @Override
    public boolean isRunning() {
        return heartbeatTask != null;
    }
}
