package com.aerotrack.realtime;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.ingest.FeedHealth;
import com.aerotrack.model.BoundingBox;
import com.aerotrack.state.StateStore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.adapter.NativeWebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.Collection;
import java.util.concurrent.ConcurrentHashMap;

/**
 * /ws/aircraft: accepts connections (with a limit), validates SUBSCRIBE messages and hands each client to its
 * own {@link ClientConnection}. See docs/websocket-protocol.md.
 */
@Component
public class AircraftWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(AircraftWebSocketHandler.class);
    /** Tomcat's per-session timeout for blocking sends. */
    private static final String TOMCAT_BLOCKING_SEND_TIMEOUT = "org.apache.tomcat.websocket.BLOCKING_SEND_TIMEOUT";
    private static final int MAX_SUB_ID_LENGTH = 64;

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ClientMessage(String type, String subId, Bbox bbox, Double zoom) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Bbox(Double north, Double south, Double east, Double west) {
    }

    private final ConcurrentHashMap<String, ClientConnection> connections = new ConcurrentHashMap<>();
    /** Open connections per client address (behind the proxy this is the real client, prod profile). */
    private final ConcurrentHashMap<String, Integer> perAddress = new ConcurrentHashMap<>();
    private final StateStore store;
    private final StreamEncoder encoder;
    private final FeedHealth feedHealth;
    private final Clock clock;
    private final JsonMapper json;
    private final AeroTrackProperties.Realtime cfg;
    private final StreamMetrics metrics;

    public AircraftWebSocketHandler(StateStore store, StreamEncoder encoder, FeedHealth feedHealth, Clock clock,
                                    JsonMapper json, AeroTrackProperties props, MeterRegistry registry,
                                    StreamMetrics metrics) {
        this.store = store;
        this.encoder = encoder;
        this.feedHealth = feedHealth;
        this.clock = clock;
        this.json = json;
        this.cfg = props.realtime();
        this.metrics = metrics;
        Gauge.builder("aerotrack.ws.sessions", connections, ConcurrentHashMap::size).register(registry);
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        if (connections.size() >= cfg.maxSessions()) {
            log.warn("Refusing WebSocket connection: limit of {} reached", cfg.maxSessions());
            session.close(CloseStatus.SERVICE_OVERLOAD.withReason("Too many connections"));
            return;
        }
        String address = address(session);
        if (perAddress.merge(address, 1, Integer::sum) > cfg.maxSessionsPerIp()) {
            perAddress.computeIfPresent(address, (k, n) -> n <= 1 ? null : n - 1);
            session.close(CloseStatus.POLICY_VIOLATION.withReason("Too many connections from this address"));
            return;
        }
        session.getAttributes().put("aerotrack.address", address);
        if (session instanceof NativeWebSocketSession nativeSession) {
            jakarta.websocket.Session ws = nativeSession.getNativeSession(jakarta.websocket.Session.class);
            if (ws != null) {
                ws.getUserProperties().put(TOMCAT_BLOCKING_SEND_TIMEOUT, cfg.sendTimeout().toMillis());
            }
        }
        ClientConnection conn = new ClientConnection(session, store, encoder, feedHealth, clock,
                cfg.maxSnapshotAircraft(), cfg.maxSubscribesPer10s(), metrics);
        connections.put(session.getId(), conn);
        conn.start();
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        ClientConnection conn = connections.get(session.getId());
        if (conn == null) {
            return;
        }
        if (message.getPayloadLength() > cfg.maxInboundMessageBytes()) {
            conn.close(CloseStatus.TOO_BIG_TO_PROCESS.withReason("Message too large"));
            return;
        }
        ClientMessage msg;
        try {
            msg = json.readValue(message.getPayload(), ClientMessage.class);
        } catch (JacksonException e) {
            conn.invalidMessage("BAD_JSON", "Message is not valid JSON");
            return;
        }
        if (!"SUBSCRIBE".equals(msg.type())) {
            conn.invalidMessage("UNKNOWN_TYPE", "Unsupported message type: only SUBSCRIBE is accepted");
            return;
        }
        String subId = msg.subId();
        if (subId == null || subId.isBlank() || subId.length() > MAX_SUB_ID_LENGTH) {
            conn.invalidMessage("BAD_SUBSCRIPTION", "subId is required (1-" + MAX_SUB_ID_LENGTH + " characters)");
            return;
        }
        Bbox b = msg.bbox();
        BoundingBox bbox;
        try {
            if (b == null || b.north() == null || b.south() == null || b.east() == null || b.west() == null) {
                throw new IllegalArgumentException("bbox with north, south, east and west is required");
            }
            bbox = new BoundingBox(b.north(), b.south(), b.east(), b.west());
            if (bbox.latSpan() > cfg.maxBboxSpanDeg() || bbox.lonSpan() > cfg.maxBboxSpanDeg()) {
                throw new IllegalArgumentException("bbox is larger than " + cfg.maxBboxSpanDeg() + " degrees");
            }
        } catch (IllegalArgumentException e) {
            conn.invalidMessage("BAD_BBOX", e.getMessage());
            return;
        }
        Double zoom = msg.zoom() != null && Double.isFinite(msg.zoom()) && msg.zoom() >= 0 && msg.zoom() <= 24
                ? msg.zoom() : null; // optional; without it the client gets every batch
        conn.subscribe(subId, bbox, cfg.updateIntervalMs(zoom));
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        ClientConnection conn = connections.remove(session.getId());
        if (conn != null) {
            conn.close(CloseStatus.SERVER_ERROR);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Object address = session.getAttributes().remove("aerotrack.address");
        if (address != null) {
            perAddress.computeIfPresent((String) address, (k, n) -> n <= 1 ? null : n - 1);
        }
        ClientConnection conn = connections.remove(session.getId());
        if (conn != null) {
            conn.close(status);
        }
    }

    private static String address(WebSocketSession session) {
        return session.getRemoteAddress() == null ? "unknown"
                : session.getRemoteAddress().getAddress() == null ? session.getRemoteAddress().getHostString()
                : session.getRemoteAddress().getAddress().getHostAddress();
    }

    Collection<ClientConnection> connections() {
        return connections.values();
    }

    public int sessionCount() {
        return connections.size();
    }
}
