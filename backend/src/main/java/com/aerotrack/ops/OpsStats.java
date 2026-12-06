package com.aerotrack.ops;

import com.aerotrack.ingest.FeedHealth;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.ValueAtPercentile;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Numbers for the monitoring page. Every five seconds it reads the server's own meters, turns counters into
 * per-second rates and keeps the last ten minutes. Nothing here is estimated: a rate is the change in a real
 * counter divided by the time between two readings, and a value with no data yet is reported as null.
 */
@Component
@ConditionalOnProperty(name = "aerotrack.ops.enabled", havingValue = "true", matchIfMissing = true)
public class OpsStats {

    static final int KEEP = 120; // 120 samples of 5 s = 10 minutes
    private static final String[] REPORT_OUTCOMES = {"added", "updated", "duplicate", "out_of_order", "ignored_no_position", "rejected"};

    private final MeterRegistry registry;
    private final FeedHealth feed;
    private final Clock clock;
    private final Instant startedAt;
    private final ArrayDeque<Sample> samples = new ArrayDeque<>();

    private Instant lastAt;
    private double lastReports;
    private double lastWsMessages;
    private double lastWsBytes;
    private double lastApiCount;

    public OpsStats(MeterRegistry registry, FeedHealth feed, Clock clock) {
        this.registry = registry;
        this.feed = feed;
        this.clock = clock;
        this.startedAt = clock.instant();
    }

    /** One point of the charts. A null rate means "not measured yet" (the first reading has nothing to compare with). */
    public record Sample(long time, Double reportsPerSec, Double wsMessagesPerSec, Double wsKbPerSec,
                         Double apiRequestsPerSec, Double apiP95Ms, int aircraft, int wsConnections,
                         Double dataAgeSec) {
    }

    @Scheduled(fixedRate = 5_000, initialDelay = 5_000)
    public synchronized void sample() {
        Instant now = clock.instant();
        double reports = sumCounters("aerotrack.ingest.reports");
        double wsMessages = sumCounters("aerotrack.ws.messages");
        double wsBytes = sumCounters("aerotrack.ws.payload.bytes");
        Timer api = registry.find(ApiLatencyFilter.LATENCY).timer();
        double apiCount = api == null ? 0 : api.count();

        Double reportsRate = null, wsMsgRate = null, wsKbRate = null, apiRate = null;
        if (lastAt != null) {
            double seconds = Duration.between(lastAt, now).toMillis() / 1000.0;
            if (seconds > 0) {
                reportsRate = round1((reports - lastReports) / seconds);
                wsMsgRate = round1((wsMessages - lastWsMessages) / seconds);
                wsKbRate = round1((wsBytes - lastWsBytes) / 1024.0 / seconds);
                apiRate = round1((apiCount - lastApiCount) / seconds);
            }
        }
        lastAt = now;
        lastReports = reports;
        lastWsMessages = wsMessages;
        lastWsBytes = wsBytes;
        lastApiCount = apiCount;

        FeedHealth.Snapshot snap = feed.snapshot();
        Sample s = new Sample(now.toEpochMilli(), reportsRate, wsMsgRate, wsKbRate, apiRate, apiP95Ms(api),
                snap.aircraftCount(), (int) gauge("aerotrack.ws.sessions"), dataAgeSec(snap, now));
        samples.addLast(s);
        while (samples.size() > KEEP) {
            samples.removeFirst();
        }
    }

    public synchronized Map<String, Object> snapshot() {
        Instant now = clock.instant();
        FeedHealth.Snapshot snap = feed.snapshot();
        Timer api = registry.find(ApiLatencyFilter.LATENCY).timer();
        Sample latest = samples.peekLast();

        Map<String, Object> current = new LinkedHashMap<>();
        current.put("aircraft", snap.aircraftCount());
        current.put("wsConnections", (int) gauge("aerotrack.ws.sessions"));
        current.put("reportsPerSec", latest == null ? null : latest.reportsPerSec());
        current.put("wsMessagesPerSec", latest == null ? null : latest.wsMessagesPerSec());
        current.put("wsKbPerSec", latest == null ? null : latest.wsKbPerSec());
        current.put("apiRequestsPerSec", latest == null ? null : latest.apiRequestsPerSec());
        current.put("apiP50Ms", percentileMs(api, 0.5));
        current.put("apiP95Ms", apiP95Ms(api));
        current.put("dataAgeSec", dataAgeSec(snap, now));
        current.put("feedLastSuccessAgeSec", snap.lastSuccess() == null ? null
                : round1(Duration.between(snap.lastSuccess(), now).toMillis() / 1000.0));
        current.put("feedStatus", snap.status().name());
        current.put("lastBatchSize", snap.lastBatchSize());

        Map<String, Object> reportsByOutcome = new LinkedHashMap<>();
        for (String o : REPORT_OUTCOMES) {
            reportsByOutcome.put(o, (long) counterWithTag("aerotrack.ingest.reports", "outcome", o));
        }
        Map<String, Object> failures = new LinkedHashMap<>();
        failures.put("pollFailures", (long) sumCounters("aerotrack.ingest.poll.failures"));
        failures.put("consecutivePollFailures", snap.consecutiveFailures());
        failures.put("reportsRejected", reportsByOutcome.get("rejected"));
        failures.put("historyRowsLost", (long) sumCounters("aerotrack.history.rows.lost"));
        failures.put("apiServerErrors", (long) sumCounters(ApiLatencyFilter.SERVER_ERRORS));
        failures.put("requestsRateLimited", (long) sumCounters("aerotrack.api.rate.limited"));
        failures.put("lastError", snap.lastError());

        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("reports", (long) sumCounters("aerotrack.ingest.reports"));
        totals.put("reportsByOutcome", reportsByOutcome);
        totals.put("wsMessages", (long) sumCounters("aerotrack.ws.messages"));
        totals.put("apiRequests", api == null ? 0L : api.count());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("serverTime", now.toString());
        out.put("uptimeSec", Duration.between(startedAt, now).toSeconds());
        out.put("source", Map.of("id", snap.source().id(), "synthetic", snap.source().synthetic()));
        out.put("sampleIntervalSec", 5);
        out.put("current", current);
        out.put("failures", failures);
        out.put("totals", totals);
        out.put("series", new ArrayList<>(samples));
        return out;
    }

    private Double dataAgeSec(FeedHealth.Snapshot snap, Instant now) {
        return snap.newestPositionTime() == null ? null
                : round1(Math.max(0, Duration.between(snap.newestPositionTime(), now).toMillis() / 1000.0));
    }

    private double sumCounters(String name) {
        double sum = 0;
        for (Counter c : registry.find(name).counters()) {
            sum += c.count();
        }
        return sum;
    }

    private double counterWithTag(String name, String tag, String value) {
        Counter c = registry.find(name).tag(tag, value).counter();
        return c == null ? 0 : c.count();
    }

    private double gauge(String name) {
        Gauge g = registry.find(name).gauge();
        return g == null || Double.isNaN(g.value()) ? 0 : g.value();
    }

    private static Double apiP95Ms(Timer api) {
        return percentileMs(api, 0.95);
    }

    private static Double percentileMs(Timer api, double percentile) {
        if (api == null || api.count() == 0) {
            return null;
        }
        for (ValueAtPercentile v : api.takeSnapshot().percentileValues()) {
            if (Math.abs(v.percentile() - percentile) < 1e-9) {
                return round1(v.value(TimeUnit.MILLISECONDS));
            }
        }
        return null;
    }

    private static Double round1(double v) {
        return Double.isNaN(v) || Double.isInfinite(v) ? null : Math.round(v * 10.0) / 10.0;
    }

    List<Sample> samplesForTest() {
        return List.copyOf(samples);
    }
}
