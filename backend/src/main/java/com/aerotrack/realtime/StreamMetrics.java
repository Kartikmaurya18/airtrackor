package com.aerotrack.realtime;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * What the WebSocket layer actually sends: messages by type and payload bytes before compression
 * (Tomcat negotiates permessage-deflate with browsers, so bytes on the wire are lower).
 */
@Component
public class StreamMetrics {

    private final Counter bytes;
    private final Map<String, Counter> messages;

    public StreamMetrics(MeterRegistry registry) {
        this.bytes = Counter.builder("aerotrack.ws.payload.bytes")
                .description("WebSocket payload bytes sent, before compression").register(registry);
        this.messages = Map.of(
                "HELLO", counter(registry, "hello"),
                "SNAPSHOT", counter(registry, "snapshot"),
                "UPDATE", counter(registry, "update"),
                "HEARTBEAT", counter(registry, "heartbeat"),
                "ERROR", counter(registry, "error"));
    }

    private static Counter counter(MeterRegistry registry, String type) {
        return Counter.builder("aerotrack.ws.messages").tag("type", type).register(registry);
    }

    void sent(String type, int payloadBytes) {
        bytes.increment(payloadBytes);
        Counter c = messages.get(type);
        if (c != null) {
            c.increment();
        }
    }
}
