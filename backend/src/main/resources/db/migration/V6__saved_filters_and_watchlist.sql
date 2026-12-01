-- Week 6: saved map filters and watchlists, per account. Deleting the account deletes these rows (ON DELETE CASCADE).
CREATE TABLE saved_filter (
    id               bigserial   PRIMARY KEY,
    user_id          bigint      NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    name             text        NOT NULL,
    min_altitude_ft  integer,
    max_altitude_ft  integer,
    show             text        NOT NULL DEFAULT 'all',  -- 'all', 'air' or 'ground'
    callsign_prefixes text       NOT NULL DEFAULT '',     -- comma-separated, e.g. 'AIC,IGO' (airline ICAO codes)
    watchlist_only   boolean     NOT NULL DEFAULT false,
    created_at       timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT saved_filter_name UNIQUE (user_id, name)
);

CREATE TABLE watch_item (
    id         bigserial   PRIMARY KEY,
    user_id    bigint      NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    kind       text        NOT NULL CHECK (kind IN ('aircraft', 'airport')),
    ref        text        NOT NULL,  -- icao24 (aircraft) or airport code
    label      text,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT watch_item_ref UNIQUE (user_id, kind, ref)
);
