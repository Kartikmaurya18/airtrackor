package com.aerotrack.realtime;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Full path: synthetic source -> ingestion -> state -> publisher -> WebSocket client. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "aerotrack.synthetic.aircraft-count=80",
        "aerotrack.synthetic.radius-nm=60",
        "aerotrack.realtime.heartbeat-interval=2s",
        "aerotrack.realtime.max-sessions-per-ip=2",
})
class WebSocketIntegrationTest {

    private static final String ORIGIN = "http://localhost:5173";

    @LocalServerPort
    int port;
    @Autowired
    JsonMapper json;

    private WebSocketSession session;
    private final BlockingQueue<Map<String, Object>> inbox = new LinkedBlockingQueue<>();

    @AfterEach
    void close() throws Exception {
        if (session != null && session.isOpen()) {
            session.close();
        }
    }

    private WebSocketSession connect(String origin) {
        WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
        headers.setOrigin(origin);
        TextWebSocketHandler handler = new TextWebSocketHandler() {
            @Override
            protected void handleTextMessage(WebSocketSession s, TextMessage message) {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = json.readValue(message.getPayload(), Map.class);
                inbox.add(m);
            }
        };
        // The Jakarta client defaults to an 8 KB message limit; snapshots are larger (browsers have no such limit).
        jakarta.websocket.WebSocketContainer container = jakarta.websocket.ContainerProvider.getWebSocketContainer();
        container.setDefaultMaxTextMessageBufferSize(4 * 1024 * 1024);
        return new StandardWebSocketClient(container)
                .execute(handler, headers, URI.create("ws://localhost:" + port + "/ws/aircraft"))
                .join();
    }

    private Map<String, Object> await(String type, int seconds) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime() < deadline) {
            Map<String, Object> m = inbox.poll(200, TimeUnit.MILLISECONDS);
            if (m != null && type.equals(m.get("type"))) {
                return m;
            }
        }
        throw new AssertionError("No " + type + " within " + seconds + " s");
    }

    private void send(String payload) throws Exception {
        session.sendMessage(new TextMessage(payload));
    }

    private static final String SUBSCRIBE_MUMBAI =
            "{\"type\":\"SUBSCRIBE\",\"subId\":\"%s\",\"bbox\":{\"north\":21,\"south\":17,\"east\":75,\"west\":71}}";

    @Test
    @SuppressWarnings("unchecked")
    void helloSnapshotUpdatesAndHeartbeat() throws Exception {
        session = connect(ORIGIN);

        Map<String, Object> hello = await("HELLO", 5);
        assertThat(hello.get("v")).isEqualTo(2);
        assertThat((Map<String, Object>) hello.get("source")).containsEntry("synthetic", true);
        assertThat((Map<String, Object>) hello.get("freshness")).containsEntry("liveForMs", 15000);
        List<String> fields = (List<String>) hello.get("fields");
        assertThat(fields).containsExactlyElementsOf(StreamEncoder.FIELDS);
        assertThat((List<?>) hello.get("sources")).hasSize(1);

        send(SUBSCRIBE_MUMBAI.formatted("s1"));
        Map<String, Object> snapshot = await("SNAPSHOT", 5);
        assertThat(snapshot.get("subId")).isEqualTo("s1");
        assertThat(snapshot.get("t")).isInstanceOf(Number.class);
        List<List<Object>> aircraft = (List<List<Object>>) snapshot.get("aircraft");
        assertThat(aircraft).isNotEmpty();
        List<Object> first = aircraft.getFirst();
        assertThat(first).hasSize(fields.size());
        assertThat((String) first.get(fields.indexOf("icao24"))).matches("f[0-9a-f]{5}");
        assertThat(first.get(fields.indexOf("positionTime"))).isInstanceOf(Long.class);
        assertThat(first.get(fields.indexOf("source"))).isEqualTo(0);

        Map<String, Object> update = await("UPDATE", 5);
        assertThat(update.get("subId")).isEqualTo("s1");
        assertThat((Integer) update.get("seq")).isGreaterThan((Integer) snapshot.get("seq"));
        assertThat((List<?>) update.get("upserts")).isNotEmpty();

        Map<String, Object> heartbeat = await("HEARTBEAT", 5);
        assertThat((Map<String, Object>) heartbeat.get("feed")).containsEntry("status", "OK");
    }

    @Test
    void newSubscriptionGetsNewSnapshot() throws Exception {
        session = connect(ORIGIN);
        await("HELLO", 5);
        send(SUBSCRIBE_MUMBAI.formatted("s1"));
        await("SNAPSHOT", 5);
        send("{\"type\":\"SUBSCRIBE\",\"subId\":\"s2\",\"bbox\":{\"north\":30,\"south\":28,\"east\":78,\"west\":76}}");
        Map<String, Object> snapshot = await("SNAPSHOT", 5);
        assertThat(snapshot.get("subId")).isEqualTo("s2");
        assertThat((List<?>) snapshot.get("aircraft")).isEmpty(); // no synthetic traffic over Delhi
    }

    @Test
    void invalidMessagesGetErrors() throws Exception {
        session = connect(ORIGIN);
        await("HELLO", 5);

        send("{\"type\":\"SUBSCRIBE\",\"subId\":\"s1\",\"bbox\":{\"north\":10,\"south\":20,\"east\":75,\"west\":71}}");
        assertThat(await("ERROR", 5)).containsEntry("code", "BAD_BBOX");

        send("{\"type\":\"SUBSCRIBE\",\"subId\":\"s1\",\"bbox\":{\"north\":80,\"south\":-80,\"east\":75,\"west\":71}}");
        assertThat(await("ERROR", 5)).containsEntry("code", "BAD_BBOX"); // larger than the span limit

        send("not json");
        assertThat(await("ERROR", 5)).containsEntry("code", "BAD_JSON");

        send("{\"type\":\"HACK\"}");
        assertThat(await("ERROR", 5)).containsEntry("code", "UNKNOWN_TYPE");
        assertThat(session.isOpen()).isTrue();
    }

    @Test
    void connectionsPerAddressAreLimited() throws Exception {
        WebSocketSession a = connect(ORIGIN);
        WebSocketSession b = connect(ORIGIN);
        await("HELLO", 5);
        await("HELLO", 5);
        session = connect(ORIGIN); // third from the same address: closed by the server
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (session.isOpen() && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(session.isOpen()).isFalse();
        a.close();
        b.close();
    }

    @Test
    void otherOriginsAreRejected() {
        assertThatThrownBy(() -> connect("https://evil.example"))
                .isInstanceOf(CompletionException.class);
    }
}
