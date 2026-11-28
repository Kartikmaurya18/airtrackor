-- AeroTrack Phase 3: reference data and sampled position history.
-- Live state is NOT stored here (it stays in memory); see docs/decision-log.md.

CREATE EXTENSION IF NOT EXISTS postgis;

-- Airports from OurAirports (public domain). id is the OurAirports id, so re-imports are upserts.
CREATE TABLE airport (
    id                bigint PRIMARY KEY,
    ident             text        NOT NULL,
    type              text        NOT NULL,
    name              text        NOT NULL,
    icao_code         text,
    iata_code         text,
    municipality      text,
    iso_country       text        NOT NULL,
    iso_region        text,
    elevation_ft      integer,
    scheduled_service boolean     NOT NULL DEFAULT false,
    lat               double precision NOT NULL,
    lon               double precision NOT NULL,
    location          geography(Point, 4326) NOT NULL,
    source            text        NOT NULL DEFAULT 'ourairports',
    updated_at        timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX airport_location_gix ON airport USING gist (location);
CREATE INDEX airport_icao_idx ON airport (icao_code);
CREATE INDEX airport_iata_idx ON airport (iata_code);
CREATE INDEX airport_ident_idx ON airport (ident);

-- Sampled positions, one partition per UTC day. Old days are removed by dropping partitions (cheap),
-- never by DELETE. Indexed by (icao24, position_time) through the primary key; add spatial or time indexes
-- only when real query plans need them (HLD 4.4).
CREATE TABLE aircraft_position (
    icao24            text        NOT NULL,
    position_time     timestamptz NOT NULL,
    lat               double precision NOT NULL,
    lon               double precision NOT NULL,
    location          geography(Point, 4326) NOT NULL,
    altitude_baro_ft  integer,
    on_ground         boolean,
    ground_speed_kt   real,
    track_deg         real,
    vertical_rate_fpm integer,
    callsign          text,
    source            text        NOT NULL,
    synthetic         boolean     NOT NULL,
    PRIMARY KEY (icao24, position_time)
) PARTITION BY RANGE (position_time);

-- Time ranges whose positions could not be stored (database down, queue full). The live map is never
-- delayed by history; instead the gap is recorded so playback can show it honestly.
CREATE TABLE history_gap (
    id          bigserial PRIMARY KEY,
    gap_start   timestamptz NOT NULL,
    gap_end     timestamptz NOT NULL,
    rows_lost   bigint      NOT NULL,
    reason      text        NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX history_gap_time_idx ON history_gap (gap_start, gap_end);

-- Creates daily partitions from (today - days_back) to (today + days_ahead), UTC. Returns how many it created.
CREATE FUNCTION aerotrack_ensure_position_partitions(days_back integer, days_ahead integer)
RETURNS integer LANGUAGE plpgsql AS $$
DECLARE
    today   date := (now() AT TIME ZONE 'UTC')::date;
    d       date;
    part    text;
    created integer := 0;
BEGIN
    FOR d IN SELECT generate_series(today - days_back, today + days_ahead, interval '1 day')::date LOOP
        part := 'aircraft_position_' || to_char(d, 'YYYYMMDD');
        IF to_regclass(part) IS NULL THEN
            EXECUTE format(
                'CREATE TABLE %I PARTITION OF aircraft_position FOR VALUES FROM (%L) TO (%L)',
                part, (d::timestamp AT TIME ZONE 'UTC'), ((d + 1)::timestamp AT TIME ZONE 'UTC'));
            created := created + 1;
        END IF;
    END LOOP;
    RETURN created;
END;
$$;

-- Drops daily partitions older than (today - keep_days), UTC. Returns how many it dropped.
CREATE FUNCTION aerotrack_drop_position_partitions(keep_days integer)
RETURNS integer LANGUAGE plpgsql AS $$
DECLARE
    cutoff  date := (now() AT TIME ZONE 'UTC')::date - keep_days;
    r       record;
    dropped integer := 0;
BEGIN
    FOR r IN
        SELECT c.relname
        FROM pg_inherits i
        JOIN pg_class c ON c.oid = i.inhrelid
        JOIN pg_class p ON p.oid = i.inhparent
        WHERE p.relname = 'aircraft_position' AND c.relname ~ '^aircraft_position_[0-9]{8}$'
    LOOP
        IF to_date(right(r.relname, 8), 'YYYYMMDD') < cutoff THEN
            EXECUTE format('DROP TABLE %I', r.relname);
            dropped := dropped + 1;
        END IF;
    END LOOP;
    RETURN dropped;
END;
$$;
