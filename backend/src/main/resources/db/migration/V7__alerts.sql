-- Week 7: alert rules and the alerts they produce, per account. Deleting the account deletes both.
CREATE TABLE alert_rule (
    id            bigserial   PRIMARY KEY,
    user_id       bigint      NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    kind          text        NOT NULL CHECK (kind IN ('takeoff', 'landing', 'appears', 'near_airport')),
    icao24        text        NOT NULL,           -- the aircraft (airframe) the rule is about
    label         text,                           -- what the user calls it, e.g. the callsign when created
    airport_code  text,                           -- near_airport only
    airport_name  text,
    airport_lat   double precision,
    airport_lon   double precision,
    radius_nm     real,
    created_at    timestamptz NOT NULL DEFAULT now(),
    last_fired_at timestamptz,
    CONSTRAINT alert_rule_unique UNIQUE NULLS NOT DISTINCT (user_id, kind, icao24, airport_code),
    CONSTRAINT alert_rule_airport CHECK (
        (kind = 'near_airport') = (airport_code IS NOT NULL AND airport_lat IS NOT NULL AND airport_lon IS NOT NULL
                                   AND radius_nm IS NOT NULL))
);
CREATE INDEX alert_rule_user ON alert_rule (user_id);

CREATE TABLE alert_event (
    id         bigserial   PRIMARY KEY,
    user_id    bigint      NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    rule_id    bigint      REFERENCES alert_rule (id) ON DELETE SET NULL,  -- the alert stays if the rule is deleted
    kind       text        NOT NULL,
    icao24     text        NOT NULL,
    message    text        NOT NULL,
    lat        double precision,
    lon        double precision,
    created_at timestamptz NOT NULL DEFAULT now(),
    read_at    timestamptz
);
CREATE INDEX alert_event_user ON alert_event (user_id, id DESC);
