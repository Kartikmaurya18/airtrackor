package com.aerotrack.realtime;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.ingest.FeedHealth;
import com.aerotrack.model.AircraftState;
import com.aerotrack.provider.AircraftProvider;
import com.aerotrack.provider.SourceInfo;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Builds protocol v2 messages (docs/websocket-protocol.md).
 *
 * <p>Compact: each aircraft is a JSON array in the order of {@link #FIELDS} (announced in HELLO), times are epoch
 * milliseconds, coordinates are rounded to 5 decimals (about 1 m) and the source is an index into HELLO's
 * {@code sources}. About 90 bytes per aircraft instead of about 380 in v1. Registration, type and receive time
 * are not streamed: the browser fetches them from REST when an aircraft is selected.
 *
 * <p>Shared: each aircraft version is encoded once and reused for every client.
 */
@Component
public class StreamEncoder {

    public static final int PROTOCOL_VERSION = 2;
    public static final List<String> FIELDS = List.of("icao24", "callsign", "lat", "lon", "altitudeBaroFt",
            "onGround", "groundSpeedKt", "trackDeg", "verticalRateFpm", "squawk", "positionTime", "version", "source");

    private record Cached(long version, String json) {
    }

    private final JsonMapper json;
    private final AeroTrackProperties props;
    private final List<SourceInfo> sources;
    private final Map<String, Integer> sourceIndex = new LinkedHashMap<>();
    private final ConcurrentHashMap<String, Cached> cache = new ConcurrentHashMap<>();

    public StreamEncoder(JsonMapper json, AeroTrackProperties props, AircraftProvider provider) {
        this.json = json;
        this.props = props;
        this.sources = List.of(provider.info());
        for (int i = 0; i < sources.size(); i++) {
            sourceIndex.put(sources.get(i).id(), i);
        }
    }

    String aircraft(AircraftState s) {
        Cached c = cache.get(s.icao24());
        if (c != null && c.version() == s.version()) {
            return c.json();
        }
        StringBuilder sb = new StringBuilder(112).append('[');
        str(sb, s.icao24()).append(',');
        str(sb, s.callsign()).append(',');
        num(sb, round(s.lat(), 5)).append(',');
        num(sb, round(s.lon(), 5)).append(',');
        sb.append(s.altitudeBaroFt()).append(',');
        sb.append(s.onGround()).append(',');
        num(sb, s.groundSpeedKt() == null ? null : round(s.groundSpeedKt(), 1)).append(',');
        num(sb, s.trackDeg() == null ? null : round(s.trackDeg(), 1)).append(',');
        sb.append(s.verticalRateFpm()).append(',');
        str(sb, s.squawk()).append(',');
        sb.append(s.positionTime().toEpochMilli()).append(',');
        sb.append(s.version()).append(',');
        sb.append(sourceIndex.getOrDefault(s.source(), -1)).append(']');
        String encoded = sb.toString();
        cache.put(s.icao24(), new Cached(s.version(), encoded));
        return encoded;
    }

    void forget(Collection<String> icao24s) {
        icao24s.forEach(cache::remove);
    }

    String snapshot(ClientView.Snapshot s, FeedHealth.Snapshot feed) {
        StringBuilder sb = header("SNAPSHOT", s.subId(), s.seq(), feed.serverTime());
        sb.append(",\"truncated\":").append(s.truncated());
        sb.append(",\"feed\":").append(json.writeValueAsString(feed));
        sb.append(",\"aircraft\":");
        appendAircraft(sb, s.aircraft());
        return sb.append('}').toString();
    }

    String update(ClientView.Update u, Instant serverTime) {
        StringBuilder sb = header("UPDATE", u.subId(), u.seq(), serverTime);
        sb.append(",\"upserts\":");
        appendAircraft(sb, u.upserts());
        sb.append(",\"removes\":[");
        boolean first = true;
        for (var e : u.removes().entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append("{\"icao24\":");
            str(sb, e.getKey()).append(",\"reason\":\"").append(e.getValue().wire()).append("\"}");
        }
        return sb.append("]}").toString();
    }

    String hello(FeedHealth.Snapshot feed) {
        AeroTrackProperties.Realtime rt = props.realtime();
        Map<String, Object> m = base("HELLO", feed.serverTime());
        m.put("fields", FIELDS);
        m.put("sources", sources);
        m.put("source", feed.source());
        m.put("feed", feed);
        m.put("freshness", Map.of(
                "liveForMs", props.freshness().liveFor().toMillis(),
                "removeAfterMs", props.freshness().removeAfter().toMillis()));
        m.put("limits", Map.of(
                "maxBboxSpanDeg", rt.maxBboxSpanDeg(),
                "maxSubscribesPer10s", rt.maxSubscribesPer10s(),
                "maxSnapshotAircraft", rt.maxSnapshotAircraft()));
        m.put("lod", rt.lod().stream().map(t -> Map.of("belowZoom", t.belowZoom(),
                "updateIntervalMs", t.updateInterval().toMillis())).toList());
        m.put("heartbeatIntervalMs", rt.heartbeatInterval().toMillis());
        m.put("batchIntervalMs", rt.batchInterval().toMillis());
        return json.writeValueAsString(m);
    }

    String heartbeat(FeedHealth.Snapshot feed) {
        Map<String, Object> m = base("HEARTBEAT", feed.serverTime());
        m.put("feed", feed);
        return json.writeValueAsString(m);
    }

    String error(String code, String message, Instant serverTime) {
        Map<String, Object> m = base("ERROR", serverTime);
        m.put("code", code);
        m.put("message", message);
        return json.writeValueAsString(m);
    }

    private Map<String, Object> base(String type, Instant serverTime) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("v", PROTOCOL_VERSION);
        m.put("type", type);
        m.put("t", serverTime.toEpochMilli());
        return m;
    }

    private StringBuilder header(String type, String subId, long seq, Instant serverTime) {
        StringBuilder sb = new StringBuilder(256)
                .append("{\"v\":").append(PROTOCOL_VERSION)
                .append(",\"type\":\"").append(type).append('"')
                .append(",\"t\":").append(serverTime.toEpochMilli())
                .append(",\"subId\":");
        return str(sb, subId).append(",\"seq\":").append(seq);
    }

    private void appendAircraft(StringBuilder sb, List<AircraftState> list) {
        sb.append('[');
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(aircraft(list.get(i)));
        }
        sb.append(']');
    }

    private StringBuilder str(StringBuilder sb, String value) {
        return value == null ? sb.append("null") : sb.append(json.writeValueAsString(value));
    }

    private static StringBuilder num(StringBuilder sb, Double value) {
        if (value == null) {
            return sb.append("null");
        }
        double v = value;
        return v == Math.rint(v) && Math.abs(v) < 1e15 ? sb.append((long) v) : sb.append(v);
    }

    private static double round(double v, int places) {
        double f = Math.pow(10, places);
        return Math.round(v * f) / f;
    }
}
