package com.aerotrack.history;

import com.aerotrack.model.BoundingBox;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

@Repository
@ConditionalOnProperty(name = "aerotrack.history.enabled", havingValue = "true")
public class HistoryRepository {

    public record Point(Instant time, double lat, double lon, Integer altitudeBaroFt, Boolean onGround,
                        Double groundSpeedKt, Double trackDeg, Integer verticalRateFpm, String callsign,
                        String source, boolean synthetic) {
    }

    public record Gap(Instant start, Instant end, long rowsLost, String reason) {
    }

    private final JdbcClient jdbc;

    public HistoryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Positions for one aircraft with from <= time < to, oldest first. */
    public List<Point> positions(String icao24, Instant from, Instant to, int limit) {
        return jdbc.sql("""
                        SELECT position_time, lat, lon, altitude_baro_ft, on_ground, ground_speed_kt, track_deg,
                               vertical_rate_fpm, callsign, source, synthetic
                        FROM aircraft_position
                        WHERE icao24 = ? AND position_time >= ? AND position_time < ?
                        ORDER BY position_time
                        LIMIT ?""")
                .params(icao24, Timestamp.from(from), Timestamp.from(to), limit)
                .query(HistoryRepository::point)
                .list();
    }

    /** Oldest and newest stored position time; both null when nothing is stored. */
    public Range range() {
        return jdbc.sql("SELECT min(position_time), max(position_time) FROM aircraft_position")
                .query((rs, n) -> new Range(
                        rs.getTimestamp(1) == null ? null : rs.getTimestamp(1).toInstant(),
                        rs.getTimestamp(2) == null ? null : rs.getTimestamp(2).toInstant()))
                .single();
    }

    /**
     * Every stored position inside a map area with from &lt;= time &lt; to, grouped by aircraft and oldest first
     * within each aircraft (the order playback interpolates in).
     */
    public List<AreaPoint> area(BoundingBox box, Instant from, Instant to, int limit) {
        return jdbc.sql("""
                        SELECT icao24, position_time, lat, lon, altitude_baro_ft, on_ground, ground_speed_kt,
                               track_deg, callsign
                        FROM aircraft_position
                        WHERE position_time >= ? AND position_time < ?
                          AND lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?
                        ORDER BY icao24, position_time
                        LIMIT ?""")
                .params(Timestamp.from(from), Timestamp.from(to), box.south(), box.north(), box.west(), box.east(),
                        limit)
                .query((rs, n) -> new AreaPoint(
                        rs.getString(1),
                        rs.getTimestamp(2).toInstant().toEpochMilli(),
                        rs.getDouble(3),
                        rs.getDouble(4),
                        (Integer) rs.getObject(5),
                        (Boolean) rs.getObject(6),
                        rs.getObject(7) == null ? null : (double) rs.getFloat(7),
                        rs.getObject(8) == null ? null : (double) rs.getFloat(8),
                        rs.getString(9)))
                .list();
    }

    public record Range(Instant oldest, Instant newest) {
    }

    /** One stored position for playback; time in epoch milliseconds. */
    public record AreaPoint(String icao24, long timeMs, double lat, double lon, Integer altitudeBaroFt,
                            Boolean onGround, Double groundSpeedKt, Double trackDeg, String callsign) {
    }

    /** Recorded gaps overlapping [from, to). */
    public List<Gap> gaps(Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT gap_start, gap_end, rows_lost, reason FROM history_gap
                        WHERE gap_start < ? AND gap_end >= ? ORDER BY gap_start""")
                .params(Timestamp.from(to), Timestamp.from(from))
                .query((rs, n) -> new Gap(rs.getTimestamp(1).toInstant(), rs.getTimestamp(2).toInstant(),
                        rs.getLong(3), rs.getString(4)))
                .list();
    }

    private static Point point(ResultSet rs, int n) throws SQLException {
        return new Point(
                rs.getTimestamp("position_time").toInstant(),
                rs.getDouble("lat"),
                rs.getDouble("lon"),
                (Integer) rs.getObject("altitude_baro_ft"),
                (Boolean) rs.getObject("on_ground"),
                rs.getObject("ground_speed_kt") == null ? null : (double) rs.getFloat("ground_speed_kt"),
                rs.getObject("track_deg") == null ? null : (double) rs.getFloat("track_deg"),
                (Integer) rs.getObject("vertical_rate_fpm"),
                rs.getString("callsign"),
                rs.getString("source"),
                rs.getBoolean("synthetic"));
    }
}
