package com.aerotrack.realtime;

import com.aerotrack.ingest.FeedHealth;
import com.aerotrack.model.BoundingBox;
import com.aerotrack.state.StateStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicReference;

/**
 * One WebSocket client. A dedicated virtual thread does all sending, so a slow client blocks only itself.
 * The publisher and the inbound handler only update {@link ClientView} and wake the sender.
 */
final class ClientConnection {

    private static final Logger log = LoggerFactory.getLogger(ClientConnection.class);
    private static final int MAX_INVALID_MESSAGES = 20;

    private final WebSocketSession session;
    private final ClientView view = new ClientView();
    private final StateStore store;
    private final StreamEncoder encoder;
    private final FeedHealth feedHealth;
    private final Clock clock;
    private final int maxSnapshotAircraft;
    private final int maxSubscribesPer10s;
    private final StreamMetrics metrics;

    private final Semaphore wake = new Semaphore(0);
    private final ConcurrentLinkedQueue<String> control = new ConcurrentLinkedQueue<>();
    private final AtomicReference<String> heartbeat = new AtomicReference<>();
    private final Deque<Long> recentSubscribes = new ArrayDeque<>();
    private volatile boolean open = true;
    private int invalidMessages;

    ClientConnection(WebSocketSession session, StateStore store, StreamEncoder encoder, FeedHealth feedHealth,
                     Clock clock, int maxSnapshotAircraft, int maxSubscribesPer10s, StreamMetrics metrics) {
        this.session = session;
        this.store = store;
        this.encoder = encoder;
        this.feedHealth = feedHealth;
        this.clock = clock;
        this.maxSnapshotAircraft = maxSnapshotAircraft;
        this.maxSubscribesPer10s = maxSubscribesPer10s;
        this.metrics = metrics;
    }

    void start() {
        control.add(encoder.hello(feedHealth.snapshot()));
        Thread.ofVirtual().name("ws-send-" + session.getId()).start(this::sendLoop);
        wake.release();
    }

    /** Returns false if the subscription was refused (rate limit). */
    boolean subscribe(String subId, BoundingBox bbox, long updateIntervalMs) {
        long now = clock.millis();
        synchronized (recentSubscribes) {
            while (!recentSubscribes.isEmpty() && recentSubscribes.peekFirst() < now - 10_000) {
                recentSubscribes.pollFirst();
            }
            if (recentSubscribes.size() >= maxSubscribesPer10s) {
                sendError("RATE_LIMITED", "Too many SUBSCRIBE messages; wait a few seconds");
                return false;
            }
            recentSubscribes.addLast(now);
        }
        view.subscribe(subId, bbox, updateIntervalMs);
        wake.release();
        return true;
    }

    void offer(TickIndex tick) {
        if (view.merge(tick)) {
            wake.release();
        }
    }

    void offerHeartbeat(String json) {
        heartbeat.set(json); // only the newest heartbeat matters
        wake.release();
    }

    void sendError(String code, String message) {
        control.add(encoder.error(code, message, clock.instant()));
        wake.release();
    }

    /** Counts malformed or invalid messages; closes the connection after too many. */
    void invalidMessage(String code, String message) {
        sendError(code, message);
        if (++invalidMessages >= MAX_INVALID_MESSAGES) {
            close(CloseStatus.POLICY_VIOLATION.withReason("Too many invalid messages"));
        }
    }

    private void sendLoop() {
        try {
            while (open) {
                wake.acquire();
                wake.drainPermits();
                flush();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            log.debug("Send to {} failed: {}", session.getId(), e.toString());
            close(CloseStatus.SESSION_NOT_RELIABLE);
        } catch (RuntimeException e) {
            if (session.isOpen()) {
                log.warn("Sender for {} failed", session.getId(), e);
            } else {
                log.debug("Session {} closed while sending", session.getId());
            }
            close(CloseStatus.SERVER_ERROR);
        }
    }

    private void flush() throws IOException {
        String msg;
        while (open && (msg = control.poll()) != null) {
            send(msg.startsWith("{\"v\":2,\"type\":\"HELLO") ? "HELLO" : "ERROR", msg);
        }
        ClientView.Outbound out;
        while (open && (out = view.next(store, maxSnapshotAircraft, clock.millis())) != null) {
            switch (out) {
                case ClientView.Snapshot s -> send("SNAPSHOT", encoder.snapshot(s, feedHealth.snapshot()));
                case ClientView.Update u -> send("UPDATE", encoder.update(u, clock.instant()));
            }
        }
        String hb = heartbeat.getAndSet(null);
        if (open && hb != null) {
            send("HEARTBEAT", hb);
        }
    }

    private void send(String type, String payload) throws IOException {
        session.sendMessage(new TextMessage(payload));
        metrics.sent(type, payload.length()); // ASCII JSON: characters = bytes
    }

    void close(CloseStatus status) {
        if (!open) {
            return;
        }
        open = false;
        wake.release();
        try {
            if (session.isOpen()) {
                session.close(status);
            }
        } catch (IOException e) {
            log.debug("Close of {} failed: {}", session.getId(), e.toString());
        }
    }

    boolean isOpen() {
        return open && session.isOpen();
    }

    String id() {
        return session.getId();
    }

    ClientView view() {
        return view;
    }
}
