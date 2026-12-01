package com.aerotrack.saved;

import com.aerotrack.api.LimitReachedException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;

/** Saved filters and watchlist items in PostgreSQL, always scoped to one account ("db" profile). */
@Repository
@ConditionalOnProperty(name = "aerotrack.accounts.enabled", havingValue = "true")
public class SavedRepository {

    /** Per account, to keep the free database small and the lists usable. */
    public static final int MAX_FILTERS = 20;
    public static final int MAX_WATCH_ITEMS = 100;

    private final JdbcClient jdbc;

    public SavedRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<SavedFilter> filters(long userId) {
        return jdbc.sql("""
                        SELECT id, name, min_altitude_ft, max_altitude_ft, show, callsign_prefixes, watchlist_only, created_at
                        FROM saved_filter WHERE user_id = ? ORDER BY name""")
                .param(userId).query(SavedRepository::filter).list();
    }

    /** Saves a filter; one with the same name is replaced. */
    @Transactional
    public SavedFilter saveFilter(long userId, SavedFilter f) {
        boolean exists = jdbc.sql("SELECT count(*) FROM saved_filter WHERE user_id = ? AND name = ?")
                .param(userId).param(f.name()).query(Long.class).single() > 0;
        if (!exists && count("saved_filter", userId) >= MAX_FILTERS) {
            throw new LimitReachedException("You can save up to " + MAX_FILTERS + " filters. Delete one first.");
        }
        return jdbc.sql("""
                        INSERT INTO saved_filter (user_id, name, min_altitude_ft, max_altitude_ft, show, callsign_prefixes, watchlist_only)
                        VALUES (:user, :name, :min, :max, :show, :prefixes, :watch)
                        ON CONFLICT (user_id, name) DO UPDATE SET
                            min_altitude_ft = excluded.min_altitude_ft, max_altitude_ft = excluded.max_altitude_ft,
                            show = excluded.show, callsign_prefixes = excluded.callsign_prefixes,
                            watchlist_only = excluded.watchlist_only
                        RETURNING id, name, min_altitude_ft, max_altitude_ft, show, callsign_prefixes, watchlist_only, created_at""")
                .param("user", userId).param("name", f.name())
                .param("min", f.minAltitudeFt(), java.sql.Types.INTEGER)
                .param("max", f.maxAltitudeFt(), java.sql.Types.INTEGER)
                .param("show", f.show()).param("prefixes", String.join(",", f.callsignPrefixes()))
                .param("watch", f.watchlistOnly())
                .query(SavedRepository::filter).single();
    }

    public boolean deleteFilter(long userId, long id) {
        return jdbc.sql("DELETE FROM saved_filter WHERE id = ? AND user_id = ?").param(id).param(userId).update() > 0;
    }

    public List<WatchItem> watchlist(long userId) {
        return jdbc.sql("""
                        SELECT id, kind, ref, label, created_at FROM watch_item
                        WHERE user_id = ? ORDER BY kind, created_at""")
                .param(userId).query(SavedRepository::watchItem).list();
    }

    /** Adds an item; adding one that is already there updates its label. */
    @Transactional
    public WatchItem addWatch(long userId, WatchItem w) {
        boolean exists = jdbc.sql("SELECT count(*) FROM watch_item WHERE user_id = ? AND kind = ? AND ref = ?")
                .param(userId).param(w.kind()).param(w.ref()).query(Long.class).single() > 0;
        if (!exists && count("watch_item", userId) >= MAX_WATCH_ITEMS) {
            throw new LimitReachedException("Your watchlist can hold up to " + MAX_WATCH_ITEMS + " items. Remove one first.");
        }
        return jdbc.sql("""
                        INSERT INTO watch_item (user_id, kind, ref, label) VALUES (:user, :kind, :ref, :label)
                        ON CONFLICT (user_id, kind, ref) DO UPDATE SET label = coalesce(excluded.label, watch_item.label)
                        RETURNING id, kind, ref, label, created_at""")
                .param("user", userId).param("kind", w.kind()).param("ref", w.ref())
                .param("label", w.label(), java.sql.Types.VARCHAR)
                .query(SavedRepository::watchItem).single();
    }

    public boolean deleteWatch(long userId, long id) {
        return jdbc.sql("DELETE FROM watch_item WHERE id = ? AND user_id = ?").param(id).param(userId).update() > 0;
    }

    private long count(String table, long userId) {
        return jdbc.sql("SELECT count(*) FROM " + table + " WHERE user_id = ?").param(userId).query(Long.class).single();
    }

    private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int v = rs.getInt(column);
        return rs.wasNull() ? null : v;
    }

    private static SavedFilter filter(ResultSet rs, int n) throws SQLException {
        String prefixes = rs.getString("callsign_prefixes");
        return new SavedFilter(rs.getLong("id"), rs.getString("name"),
                nullableInt(rs, "min_altitude_ft"), nullableInt(rs, "max_altitude_ft"), rs.getString("show"),
                prefixes.isEmpty() ? List.of() : Arrays.asList(prefixes.split(",")),
                rs.getBoolean("watchlist_only"), rs.getTimestamp("created_at").toInstant());
    }

    private static WatchItem watchItem(ResultSet rs, int n) throws SQLException {
        return new WatchItem(rs.getLong("id"), rs.getString("kind"), rs.getString("ref"), rs.getString("label"),
                rs.getTimestamp("created_at").toInstant());
    }
}
