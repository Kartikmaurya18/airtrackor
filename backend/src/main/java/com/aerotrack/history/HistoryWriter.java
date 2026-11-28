package com.aerotrack.history;

import com.aerotrack.config.AeroTrackProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Writes sampled positions in batches on its own virtual thread. The live path only calls {@link #offer},
 * which never blocks: if the queue is full or the database is down, rows are dropped and the lost time range
 * is recorded in {@code history_gap} once the database accepts writes again (HLD 3.3 and 5).
 */
@Component
@ConditionalOnProperty(name = "aerotrack.history.enabled", havingValue = "true")
public class HistoryWriter implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(HistoryWriter.class);
    private static final long FAILURE_LOG_INTERVAL_MS = 60_000;
    static final String INSERT = """
            INSERT INTO aircraft_position (icao24, position_time, lat, lon, location, altitude_baro_ft, on_ground,
                ground_speed_kt, track_deg, vertical_rate_fpm, callsign, source, synthetic)
            VALUES (?, ?, ?, ?, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT DO NOTHING""";

    private final JdbcTemplate jdbc;
    private final BlockingQueue<HistoryRow> queue;
    private final int batchSize;
    private final Duration flushInterval;
    private final Counter written;
    private final Counter lost;
    private final Timer writeTimer;

    private volatile boolean running;
    private Thread worker;

    // Gap being accumulated while writes fail; written to history_gap after the next successful batch.
    private final Object gapLock = new Object();
    private Instant gapStart;
    private Instant gapEnd;
    private long gapRows;
    private String gapReason;
    private long lastFailureLogAt;

    public HistoryWriter(JdbcTemplate jdbc, AeroTrackProperties props, MeterRegistry registry) {
        AeroTrackProperties.History cfg = props.history();
        this.jdbc = jdbc;
        this.queue = new ArrayBlockingQueue<>(cfg.queueCapacity());
        this.batchSize = cfg.batchSize();
        this.flushInterval = cfg.flushInterval();
        this.written = Counter.builder("aerotrack.history.rows.written").register(registry);
        this.lost = Counter.builder("aerotrack.history.rows.lost").register(registry);
        this.writeTimer = Timer.builder("aerotrack.history.batch.write").publishPercentiles(0.5, 0.95).register(registry);
        Gauge.builder("aerotrack.history.queue.size", queue, BlockingQueue::size).register(registry);
    }

    /** Never blocks. Returns false if the row was dropped because the queue is full. */
    public boolean offer(HistoryRow row) {
        if (queue.offer(row)) {
            return true;
        }
        recordLoss(List.of(row), "queue full");
        return false;
    }

    private void loop() {
        List<HistoryRow> batch = new ArrayList<>(batchSize);
        while (running || !queue.isEmpty()) {
            try {
                HistoryRow first = queue.poll(flushInterval.toMillis(), TimeUnit.MILLISECONDS);
                if (first == null) {
                    continue;
                }
                batch.add(first);
                queue.drainTo(batch, batchSize - 1);
                flush(batch);
            } catch (InterruptedException e) {
                if (!running) {
                    queue.drainTo(batch);
                    flush(batch);
                    return;
                }
            } finally {
                batch.clear();
            }
        }
    }

    /** Writes one batch. Package-private for tests. */
    void flush(List<HistoryRow> batch) {
        if (batch.isEmpty()) {
            return;
        }
        try {
            writeTimer.record(() -> jdbc.batchUpdate(INSERT, new RowSetter(batch)));
            written.increment(batch.size());
            closeGapIfAny();
        } catch (RuntimeException e) {
            recordLoss(batch, e.getClass().getSimpleName());
            long now = System.currentTimeMillis();
            if (now - lastFailureLogAt > FAILURE_LOG_INTERVAL_MS) {
                lastFailureLogAt = now;
                log.warn("History write failed; positions are being dropped and the gap will be recorded. Live map unaffected. {}",
                        e.getMessage());
            }
        }
    }

    private void recordLoss(List<HistoryRow> rows, String reason) {
        lost.increment(rows.size());
        synchronized (gapLock) {
            for (HistoryRow r : rows) {
                if (gapStart == null || r.positionTime().isBefore(gapStart)) {
                    gapStart = r.positionTime();
                }
                if (gapEnd == null || r.positionTime().isAfter(gapEnd)) {
                    gapEnd = r.positionTime();
                }
            }
            gapRows += rows.size();
            gapReason = reason;
        }
    }

    private void closeGapIfAny() {
        Instant start;
        Instant end;
        long rows;
        String reason;
        synchronized (gapLock) {
            if (gapStart == null) {
                return;
            }
            start = gapStart;
            end = gapEnd;
            rows = gapRows;
            reason = gapReason;
            gapStart = null;
            gapEnd = null;
            gapRows = 0;
        }
        try {
            jdbc.update("INSERT INTO history_gap (gap_start, gap_end, rows_lost, reason) VALUES (?, ?, ?, ?)",
                    Timestamp.from(start), Timestamp.from(end), rows, reason);
            log.info("History resumed; recorded a gap of {} rows from {} to {} ({})", rows, start, end, reason);
        } catch (RuntimeException e) {
            log.warn("Could not record history gap: {}", e.getMessage());
        }
    }

    private record RowSetter(List<HistoryRow> rows) implements BatchPreparedStatementSetter {
        @Override
        public void setValues(PreparedStatement ps, int i) throws SQLException {
            HistoryRow r = rows.get(i);
            ps.setString(1, r.icao24());
            ps.setTimestamp(2, Timestamp.from(r.positionTime()));
            ps.setDouble(3, r.lat());
            ps.setDouble(4, r.lon());
            ps.setDouble(5, r.lon());
            ps.setDouble(6, r.lat());
            setNullable(ps, 7, r.altitudeBaroFt(), Types.INTEGER);
            setNullable(ps, 8, r.onGround(), Types.BOOLEAN);
            setNullable(ps, 9, r.groundSpeedKt() == null ? null : r.groundSpeedKt().floatValue(), Types.REAL);
            setNullable(ps, 10, r.trackDeg() == null ? null : r.trackDeg().floatValue(), Types.REAL);
            setNullable(ps, 11, r.verticalRateFpm(), Types.INTEGER);
            ps.setString(12, r.callsign());
            ps.setString(13, r.source());
            ps.setBoolean(14, r.synthetic());
        }

        @Override
        public int getBatchSize() {
            return rows.size();
        }

        private static void setNullable(PreparedStatement ps, int index, Object value, int sqlType) throws SQLException {
            if (value == null) {
                ps.setNull(index, sqlType);
            } else {
                ps.setObject(index, value, sqlType);
            }
        }
    }

    public int queueSize() {
        return queue.size();
    }

    @Override
    public void start() {
        running = true;
        worker = Thread.ofVirtual().name("history-writer").start(this::loop);
    }

    @Override
    public void stop() {
        running = false;
        if (worker != null) {
            worker.interrupt();
            try {
                worker.join(Duration.ofSeconds(5));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
