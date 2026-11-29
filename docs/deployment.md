# Deployment (Docker)

The whole app runs as four containers from one file, `docker-compose.prod.yml`:

| Container | What it does |
| --- | --- |
| `db` | PostgreSQL 18 + PostGIS, built from `deploy/db` for amd64 and arm64. Data in the `db-data` volume. Not reachable from outside |
| `backend` | Spring Boot (profiles `db,prod`), non-root, health-checked. Not reachable from outside |
| `web` | Caddy: serves the frontend, forwards `/api` and `/ws` to the backend, adds security headers, gets HTTPS certificates automatically |
| `backup` | Daily `pg_dump` into `./backups`, keeping the last 7 days |

**Simulated traffic only.** The `prod` profile refuses to start on adsb.fi data (`ProductionGuard`), because that
data is for personal, non-commercial use. Real data needs a signed licence and a code change.

## Run it locally (any PC with Docker)

```powershell
copy .env.example .env      # then set AEROTRACK_DB_PASSWORD to a long random value
docker compose -f docker-compose.prod.yml up -d --build
```

Open http://localhost:8088. The first start downloads the airport and runway lists (about 15 MB). Check:

```powershell
docker compose -f docker-compose.prod.yml ps          # all "healthy" / "Up"
curl http://localhost:8088/api/v1/health
cd frontend; $env:AEROTRACK_URL="http://localhost:8088"; npx playwright test e2e/prod-smoke.spec.js
```

## Run it on a server (Week 2)

**Oracle Cloud Always Free: follow [deploy-oracle.md](deploy-oracle.md)** (one setup script does the steps below).
For any other Ubuntu server:

1. A Linux server (2 vCPU / 2–4 GB RAM / 20 GB disk is plenty for the simulated demo) with Docker installed,
   SSH keys only, and a firewall allowing ports 22, 80 and 443.
2. Point the domain's DNS A record at the server.
3. `git clone` the repository, `cp .env.example .env`, and set:

   | Setting | Value |
   | --- | --- |
   | `AEROTRACK_DB_PASSWORD` | long random value (`openssl rand -base64 24`) |
   | `SITE_ADDRESS` | your domain, e.g. `aerotrack.example.in` (turns on automatic HTTPS) |
   | `HTTP_PORT` / `HTTPS_PORT` | `80` / `443` |
   | `AEROTRACK_PUBLIC_ORIGINS` | `https://aerotrack.example.in` (must match exactly, or live updates are refused) |

4. `docker compose -f docker-compose.prod.yml up -d --build`

## Settings (`.env`)

| Variable | Default | Meaning |
| --- | --- | --- |
| `AEROTRACK_DB_PASSWORD` | (required) | Database password |
| `SITE_ADDRESS` | `:80` | `:80` = plain HTTP; a domain name = automatic HTTPS |
| `HTTP_PORT`, `HTTPS_PORT` | `80`, `443` | Host ports |
| `AEROTRACK_PUBLIC_ORIGINS` | (required) | Browser origin(s) allowed to open the live WebSocket |
| `SITE_PASSWORD` | `off` | `on` asks for a login on every page except `/api/v1/health` |
| `BASIC_AUTH_USER`, `BASIC_AUTH_HASH` | `aerotrack`, empty | Login for `SITE_PASSWORD=on`; the hash comes from `caddy hash-password` and must be in single quotes |
| `AEROTRACK_HISTORY_RETENTION` | `7d` | Stored history kept (rolling; whole days dropped hourly) |
| `BACKUP_KEEP_DAYS` | `7` | Daily backups kept |
| `AEROTRACK_RATE_LIMIT_PER_MINUTE` | `300` | API requests per minute per client address (burst 100) |
| `AEROTRACK_MAX_SESSIONS` | `500` | Live connections in total (10 per address) |

## Update and roll back

```bash
git pull && docker compose -f docker-compose.prod.yml up -d --build    # update
git checkout <previous-commit> && docker compose -f docker-compose.prod.yml up -d --build   # roll back
```

Database changes are Flyway migrations: they only add, so an older backend still starts on a newer schema.
Automatic deploys from GitHub come in Week 3.

## Backups and restore

Backups are in `./backups/aerotrack-<UTC time>.dump`, one per day, last 7 kept. Copy them off the server
regularly. To check or restore one:

```bash
docker compose -f docker-compose.prod.yml exec backup sh -c \
  "createdb -h db -U aerotrack restore_check && pg_restore -h db -U aerotrack -d restore_check --no-owner /backups/<file>.dump"
```

Restore was tested on 29 Nov 2026 (320 airports, 291 runways and all stored positions came back). For a real
restore, stop `backend`, restore into `aerotrack` instead of `restore_check`, then start `backend` again.

## Logs and data retention

- `docker compose -f docker-compose.prod.yml logs -f backend`: JSON lines (ECS format), ready for log tools.
- Log rotation: 5 files of 10 MB per container.
- Position history: rolling 7 days; history-gap records follow the same retention. Airports and runways are kept.

## Security in place

HTTPS (with a domain), HSTS, Content-Security-Policy and other security headers; backend and database not exposed;
`/actuator` not routed; only `health` exposed; API rate limit per address; WebSocket origin check, connection
limits (total and per address), message size and subscription limits; non-root backend container; secrets only
in `.env` (ignored by Git).

## Before making the site public (Week 3)

- Check how the map draws India's boundaries at every zoom level (HLD section 5).
- Privacy notice, credits and "simulated data" page.
- Keep `SITE_PASSWORD=on` until then (the Oracle setup script turns it on).

## Troubleshooting

| Symptom | Cause |
| --- | --- |
| Map loads but says "Connection lost" | `AEROTRACK_PUBLIC_ORIGINS` does not match the address in the browser |
| `backend` restarts | `docker compose logs backend`; often a wrong `AEROTRACK_DB_PASSWORD` after the database was created with another one |
| No HTTPS certificate | DNS not pointing at the server yet, or ports 80/443 blocked |
| No airports | The server could not download OurAirports on first start; restart `backend` |
