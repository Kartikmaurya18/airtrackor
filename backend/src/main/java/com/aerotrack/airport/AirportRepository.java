package com.aerotrack.airport;

import com.aerotrack.model.BoundingBox;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

@Repository
@ConditionalOnProperty(name = "aerotrack.airports.enabled", havingValue = "true")
public class AirportRepository {

    private static final String COLUMNS = """
            id, ident, type, name, icao_code, iata_code, municipality, iso_country, iso_region, elevation_ft,
            scheduled_service, lat, lon""";
    private static final String TYPE_RANK = """
            CASE type WHEN 'large_airport' THEN 0 WHEN 'medium_airport' THEN 1 WHEN 'small_airport' THEN 2 ELSE 3 END""";

    private final JdbcClient jdbc;

    public AirportRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long count() {
        return jdbc.sql("SELECT count(*) FROM airport").query(Long.class).single();
    }

    /** Exact code matches first (IATA, ICAO, ident), then name or city matches; bigger airports first. */
    public List<Airport> search(String query, int limit) {
        String q = query.trim().toUpperCase(Locale.ROOT);
        String like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return jdbc.sql("SELECT " + COLUMNS + " FROM airport"
                        + " WHERE iata_code = :q OR icao_code = :q OR ident = :q"
                        + "    OR upper(name) LIKE :like OR upper(municipality) LIKE :like"
                        + " ORDER BY CASE WHEN iata_code = :q OR icao_code = :q OR ident = :q THEN 0 ELSE 1 END, "
                        + TYPE_RANK + ", name LIMIT :limit")
                .param("q", q).param("like", like).param("limit", limit)
                .query(AirportRepository::airport).list();
    }

    /** Airports inside a map area, biggest first (so a limit keeps the important ones). */
    public List<Airport> inBox(BoundingBox b, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM airport"
                        + " WHERE location && ST_MakeEnvelope(:w, :s, :e, :n, 4326)::geography"
                        + "   AND lat BETWEEN :s AND :n AND lon BETWEEN :w AND :e"
                        + " ORDER BY " + TYPE_RANK + ", name LIMIT :limit")
                .param("w", b.west()).param("s", b.south()).param("e", b.east()).param("n", b.north())
                .param("limit", limit)
                .query(AirportRepository::airport).list();
    }

    /** By IATA, ICAO or OurAirports ident (case-insensitive); prefers the largest match. */
    public Optional<Airport> byCode(String code) {
        String c = code.trim().toUpperCase(Locale.ROOT);
        return jdbc.sql("SELECT " + COLUMNS + " FROM airport WHERE iata_code = :c OR icao_code = :c OR ident = :c"
                        + " ORDER BY " + TYPE_RANK + " LIMIT 1")
                .param("c", c)
                .query(AirportRepository::airport).optional();
    }

    public long runwayCount() {
        return jdbc.sql("SELECT count(*) FROM runway").query(Long.class).single();
    }

    /** Open runways of an airport, by OurAirports ident (e.g. VABB), longest first. */
    public List<Runway> runways(String airportIdent) {
        return jdbc.sql("""
                        SELECT id, airport_ident, length_ft, closed, le_ident, le_lat, le_lon, le_heading_deg,
                               he_ident, he_lat, he_lon, he_heading_deg
                        FROM runway WHERE airport_ident = ? AND NOT closed ORDER BY length_ft DESC NULLS LAST""")
                .param(airportIdent)
                .query((rs, n) -> new Runway(rs.getLong("id"), rs.getString("airport_ident"),
                        (Integer) rs.getObject("length_ft"), rs.getBoolean("closed"),
                        rs.getString("le_ident"), (Double) rs.getObject("le_lat"), (Double) rs.getObject("le_lon"),
                        (Double) rs.getObject("le_heading_deg"),
                        rs.getString("he_ident"), (Double) rs.getObject("he_lat"), (Double) rs.getObject("he_lon"),
                        (Double) rs.getObject("he_heading_deg")))
                .list();
    }

    private static Airport airport(ResultSet rs, int n) throws SQLException {
        return new Airport(rs.getLong("id"), rs.getString("ident"), rs.getString("type"), rs.getString("name"),
                rs.getString("icao_code"), rs.getString("iata_code"), rs.getString("municipality"),
                rs.getString("iso_country"), rs.getString("iso_region"), (Integer) rs.getObject("elevation_ft"),
                rs.getBoolean("scheduled_service"), rs.getDouble("lat"), rs.getDouble("lon"));
    }
}
