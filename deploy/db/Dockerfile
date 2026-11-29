# PostgreSQL 18 + PostGIS for any CPU architecture.
# The postgis/postgis image is published for amd64 only, which fails on ARM servers such as Oracle Cloud's free
# Ampere A1. The official postgres image is multi-architecture and already has the PostgreSQL (PGDG) apt
# repository configured, so PostGIS is one package away. Same data format as postgis/postgis:18-*.
FROM postgres:18
RUN apt-get update \
    && apt-get install -y --no-install-recommends postgresql-18-postgis-3 \
    && rm -rf /var/lib/apt/lists/*
