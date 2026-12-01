package com.aerotrack.alert;

import com.aerotrack.api.LimitReachedException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Alert rules and fired alerts in PostgreSQL ("db" profile). */
@Repository
@ConditionalOnProperty(name = "aerotrack.accounts.enabled", havingValue = "true")
public class AlertRepository {

    public static final int MAX_RULES = 50;
    /** Fired alerts are kept for a week, and at most this many per account. */
    public static final int KEEP_EVENTS = 200;

    private static final String RULE_COLUMNS = """
            id, user_id, kind, icao24, label, airport_code, airport_name, airport_lat, airport_lon, radius_nm,
            created_at, last_fired_at""";

    private final JdbcClient jdbc;

    public AlertRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<AlertRule> allRules() {
        return jdbc.sql("SELECT " + RULE_COLUMNS + " FROM alert_rule").query(AlertRepository::rule).list();
    }

    public List<AlertRule> rules(long userId) {
        return jdbc.sql("SELECT " + RULE_COLUMNS + " FROM alert_rule WHERE user_id = ? ORDER BY created_at")
                .param(userId).query(AlertRepository::rule).list();
    }

    /** Adds a rule; the same rule twice returns the existing one (with an updated label, if one is given). */
    @Transactional
    public AlertRule addRule(long userId, AlertRule.New r, String airportName, Double airportLat, Double airportLon) {
        boolean exists = jdbc.sql("""
                        SELECT count(*) FROM alert_rule
                        WHERE user_id = ? AND kind = ? AND icao24 = ? AND airport_code IS NOT DISTINCT FROM ?""")
                .param(userId).param(r.kind()).param(r.icao24()).param(r.airportCode()).query(Long.class).single() > 0;
        long count = jdbc.sql("SELECT count(*) FROM alert_rule WHERE user_id = ?").param(userId).query(Long.class).single();
        if (!exists && count >= MAX_RULES) {
            throw new LimitReachedException("You can have up to " + MAX_RULES + " alerts. Delete one first.");
        }
        return jdbc.sql("""
                        INSERT INTO alert_rule (user_id, kind, icao24, label, airport_code, airport_name, airport_lat, airport_lon, radius_nm)
                        VALUES (:user, :kind, :icao24, :label, :code, :name, :lat, :lon, :radius)
                        ON CONFLICT ON CONSTRAINT alert_rule_unique DO UPDATE
                            SET label = coalesce(excluded.label, alert_rule.label), radius_nm = excluded.radius_nm
                        RETURNING """ + " " + RULE_COLUMNS)
                .param("user", userId).param("kind", r.kind()).param("icao24", r.icao24())
                .param("label", r.label(), Types.VARCHAR).param("code", r.airportCode(), Types.VARCHAR)
                .param("name", airportName, Types.VARCHAR).param("lat", airportLat, Types.DOUBLE)
                .param("lon", airportLon, Types.DOUBLE).param("radius", r.radiusNm(), Types.DOUBLE)
                .query(AlertRepository::rule).single();
    }

    /** Deletes the user's rule; empty if there was none. */
    public Optional<AlertRule> deleteRule(long userId, long id) {
        return jdbc.sql("DELETE FROM alert_rule WHERE id = ? AND user_id = ? RETURNING " + RULE_COLUMNS)
                .param(id).param(userId).query(AlertRepository::rule).optional();
    }

    /** Stores a fired alert and marks the rule as fired. Returns the alert's id. */
    @Transactional
    public long recordEvent(AlertRule rule, String message, Double lat, Double lon, Instant at) {
        jdbc.sql("UPDATE alert_rule SET last_fired_at = ? WHERE id = ?").param(Timestamp.from(at)).param(rule.id()).update();
        return jdbc.sql("""
                        INSERT INTO alert_event (user_id, rule_id, kind, icao24, message, lat, lon, created_at)
                        VALUES (:user, :rule, :kind, :icao24, :message, :lat, :lon, :at) RETURNING id""")
                .param("user", rule.userId()).param("rule", rule.id()).param("kind", rule.kind())
                .param("icao24", rule.icao24()).param("message", message)
                .param("lat", lat, Types.DOUBLE).param("lon", lon, Types.DOUBLE).param("at", Timestamp.from(at))
                .query(Long.class).single();
    }

    /** The newest alerts after `afterId` (all if null), newest first. */
    public List<AlertEvent> events(long userId, Long afterId, int limit) {
        return jdbc.sql("""
                        SELECT id, rule_id, kind, icao24, message, lat, lon, created_at, read_at IS NOT NULL AS read
                        FROM alert_event WHERE user_id = :user AND id > :after ORDER BY id DESC LIMIT :limit""")
                .param("user", userId).param("after", afterId == null ? 0 : afterId).param("limit", limit)
                .query(AlertRepository::event).list();
    }

    public long unread(long userId) {
        return jdbc.sql("SELECT count(*) FROM alert_event WHERE user_id = ? AND read_at IS NULL")
                .param(userId).query(Long.class).single();
    }

    public int markRead(long userId, long upToId) {
        return jdbc.sql("UPDATE alert_event SET read_at = now() WHERE user_id = ? AND id <= ? AND read_at IS NULL")
                .param(userId).param(upToId).update();
    }

    /** Newest alert id per user, so the app's polling needs no database query while nothing new has fired. */
    public Map<Long, Long> latestEventIds() {
        Map<Long, Long> out = new HashMap<>();
        jdbc.sql("SELECT user_id, max(id) AS id FROM alert_event GROUP BY user_id")
                .query((rs, n) -> out.put(rs.getLong("user_id"), rs.getLong("id"))).list();
        return out;
    }

    /** Deletes alerts older than `before`, and all but the newest KEEP_EVENTS per account. */
    public int prune(Instant before) {
        return jdbc.sql("""
                DELETE FROM alert_event e WHERE e.created_at < :before
                   OR e.id IN (SELECT id FROM (SELECT id, row_number() OVER (PARTITION BY user_id ORDER BY id DESC) AS n
                                               FROM alert_event) ranked WHERE n > :keep)""")
                .param("before", Timestamp.from(before)).param("keep", KEEP_EVENTS).update();
    }

    private static Double nullableDouble(ResultSet rs, String column) throws SQLException {
        double v = rs.getDouble(column);
        return rs.wasNull() ? null : v;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private static AlertRule rule(ResultSet rs, int n) throws SQLException {
        return new AlertRule(rs.getLong("id"), rs.getLong("user_id"), rs.getString("kind"), rs.getString("icao24"),
                rs.getString("label"), rs.getString("airport_code"), rs.getString("airport_name"),
                nullableDouble(rs, "airport_lat"), nullableDouble(rs, "airport_lon"), nullableDouble(rs, "radius_nm"),
                instant(rs, "created_at"), instant(rs, "last_fired_at"));
    }

    private static AlertEvent event(ResultSet rs, int n) throws SQLException {
        long rule = rs.getLong("rule_id");
        return new AlertEvent(rs.getLong("id"), rs.wasNull() ? null : rule, rs.getString("kind"), rs.getString("icao24"),
                rs.getString("message"), nullableDouble(rs, "lat"), nullableDouble(rs, "lon"),
                instant(rs, "created_at"), rs.getBoolean("read"));
    }
}
