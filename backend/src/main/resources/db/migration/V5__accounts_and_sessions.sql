-- Week 5: user accounts (Google sign-in) and server-side sessions.
-- Only what sign-in needs is stored: the provider's stable account ID, the e-mail and the display name.
-- Deleting the account deletes the row (and, through foreign keys, everything that belongs to it later).
CREATE TABLE app_user (
    id            bigserial   PRIMARY KEY,
    provider      text        NOT NULL,          -- 'google' (or 'dev' for the local test login)
    subject       text        NOT NULL,          -- the provider's stable account ID
    email         text,
    display_name  text,
    created_at    timestamptz NOT NULL DEFAULT now(),
    last_login_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT app_user_provider_subject UNIQUE (provider, subject)
);

-- Spring Session (JDBC), from spring-session-jdbc's schema-postgresql.sql. Sessions survive restarts, so users stay
-- signed in when the server sleeps or is redeployed. PRINCIPAL_NAME holds "user:<id>" so all of a user's sessions
-- can be ended when the account is deleted.
CREATE TABLE spring_session (
    primary_id            char(36)     NOT NULL,
    session_id            char(36)     NOT NULL,
    creation_time         bigint       NOT NULL,
    last_access_time      bigint       NOT NULL,
    max_inactive_interval int          NOT NULL,
    expiry_time           bigint       NOT NULL,
    principal_name        varchar(100),
    CONSTRAINT spring_session_pk PRIMARY KEY (primary_id)
);
CREATE UNIQUE INDEX spring_session_ix1 ON spring_session (session_id);
CREATE INDEX spring_session_ix2 ON spring_session (expiry_time);
CREATE INDEX spring_session_ix3 ON spring_session (principal_name);

CREATE TABLE spring_session_attributes (
    session_primary_id char(36)     NOT NULL,
    attribute_name     varchar(200) NOT NULL,
    attribute_bytes    bytea        NOT NULL,
    CONSTRAINT spring_session_attributes_pk PRIMARY KEY (session_primary_id, attribute_name),
    CONSTRAINT spring_session_attributes_fk FOREIGN KEY (session_primary_id)
        REFERENCES spring_session (primary_id) ON DELETE CASCADE
);
