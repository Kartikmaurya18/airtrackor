-- Keep the PostGIS catalog version in step with the installed library (no-op when already current).
-- Needed when the database image moves to a newer PostGIS, e.g. postgis/postgis:18-3.6 -> deploy/db (3.7).
ALTER EXTENSION postgis UPDATE;
