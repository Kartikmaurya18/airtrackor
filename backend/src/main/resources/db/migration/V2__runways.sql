-- Runways from OurAirports runways.csv (public domain). le_ = low-numbered end, he_ = high-numbered end.
-- Headings are true headings; ends' positions are the thresholds. Used to work out which runway is in use.
CREATE TABLE runway (
    id              bigint PRIMARY KEY,
    airport_ident   text    NOT NULL,
    length_ft       integer,
    surface         text,
    closed          boolean NOT NULL DEFAULT false,
    le_ident        text,
    le_lat          double precision,
    le_lon          double precision,
    le_heading_deg  double precision,
    he_ident        text,
    he_lat          double precision,
    he_lon          double precision,
    he_heading_deg  double precision,
    updated_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX runway_airport_idx ON runway (airport_ident);
