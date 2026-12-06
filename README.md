# AeroTrack India

A live flight tracker for Indian airspace, built from scratch: a Java backend merges public ADS-B feeds,
validates every position and streams changes to a map in the browser. Simulated traffic is the default, so it
runs anywhere with no keys or accounts.

| Light | Dark |
| --- | --- |
| ![Light map](docs/screenshots/map-light.png) | ![Dark map](docs/screenshots/map-dark.png) |

*Screenshots use simulated aircraft, labelled as such in the app.*

## What it does

- **Live map** with about 300 to thousands of aircraft, updated over WebSocket with per-client views and level of detail.
- **Three data sources** merged with a primary and gap-fill rule (adsb.fi, adsb.lol, OpenSky), each on its own schedule with rate-limit and failure handling.
- **Validation**: range and plausibility checks, duplicate, late and jumping positions handled, bad data injectable for tests.
- **History and playback** (PostgreSQL + PostGIS): time range, rewind, trails, single-aircraft mode.
- **Airports** with estimated status (holding, runway in use, go-arounds, weather), aircraft search, filters, watchlist, alerts and e-mail alerts.
- **Analytics and monitoring** panels, Micrometer metrics, light and dark mode.

## Engineering highlights

- Spring Boot 4.2, Java 21, Flyway, JdbcClient; React 19, Vite, Tailwind 4, MapLibre GL.
- **208 backend tests** (including WebSocket end to end and PostGIS via Testcontainers), Vitest checks and Playwright browser tests.
- **Measured, not claimed**: load tests and map benchmarks are in [docs/performance.md](docs/performance.md).
- Every significant choice is written down with its reason in [docs/decision-log.md](docs/decision-log.md); the
  protocol is specified in [docs/websocket-protocol.md](docs/websocket-protocol.md).
- Deploys as one container for free (Render) or a full Docker stack; see the guides under [docs/](docs/).

Status: a working prototype built by one person on free data. Phases 1 to 4 of the plan are done
([docs/roadmap-status.md](docs/roadmap-status.md), [docs/hld-progress.md](docs/hld-progress.md)).

> **Data rules.** The default source is **synthetic** (simulated aircraft, clearly labelled). The live
> sources (adsb.fi, adsb.lol, OpenSky) are for **personal, non-commercial use only**: this project does not
> redistribute live data and the live mode is blocked on a public server unless it is password protected.
> Licensed data would be needed for any public launch.

## Run everything in Docker

```powershell
copy .env.example .env     # set AEROTRACK_DB_PASSWORD
docker compose -f docker-compose.prod.yml up -d --build
```

Open http://localhost:8088. Database, backend, web server (HTTPS with a domain) and daily backups, simulated
traffic only. Server setup, settings, backups and rollback: [docs/deployment.md](docs/deployment.md); free
Oracle Cloud server, step by step: [docs/deploy-oracle.md](docs/deploy-oracle.md); free Render service without a
card (single container, no database): [docs/deploy-render.md](docs/deploy-render.md).

## Run it for development (Windows)

Prerequisites: Java 21+ (25 recommended), Maven 3.9+, Node.js 22+. Docker Desktop for the database (optional).

```powershell
# 0. Optional: database for history and airports (PostgreSQL 18 + PostGIS on port 5442)
docker compose up -d

# 1. Backend on http://localhost:8081 (synthetic traffic around Mumbai)
cd backend
mvn spring-boot:run                                                             # in memory only
mvn spring-boot:run "-Dspring-boot.run.arguments=--spring.profiles.active=db"   # with history and airports

# 2. Frontend on http://localhost:5173 (in a second terminal)
cd frontend
npm install
npm run dev
```

Open http://localhost:5173.

| Option | How |
| --- | --- |
| Live adsb.fi data (private only) | `mvn spring-boot:run "-Dspring-boot.run.arguments=--aerotrack.source=adsbfi"` |
| More synthetic aircraft | `... arguments=--aerotrack.synthetic.aircraft-count=5000` |
| Inject bad data (duplicates, late, missing, jumps) | `... arguments=--aerotrack.synthetic.fault-rate=0.1` |
| Phase 1 REST polling instead of WebSocket | http://localhost:5173/?transport=rest |
| Load test (your own backend only) | `node scripts/loadtest-ws.mjs --clients 1000 --duration 60` (see docs/performance.md) |
| Map benchmark, no backend needed | http://localhost:5173/?bench=5000 |

All settings are in [backend/src/main/resources/application.yml](backend/src/main/resources/application.yml).
The backend uses port 8081 because 8080 is taken by Jenkins on the dev PC (decision D-004).

## Test

```powershell
cd backend;  mvn test                  # 208 tests, incl. WebSocket end to end and PostGIS via Testcontainers (needs Docker)
cd frontend; npm test                  # store and protocol checks
cd frontend; npx playwright test       # browser tests in Microsoft Edge; needs the backend (db profile for all 3)
```

On Windows, if Vitest fails with "Cannot read properties of undefined (reading 'config')", the terminal's working
directory has a lowercase drive letter (`c:\...`, as some editors open it). Run from `C:\...` instead: Vitest
otherwise loads itself twice.

## Layout

```
backend/   Spring Boot 4.2 modular monolith (com.aerotrack)
  provider/     one adapter per source: synthetic, adsbfi, merged (adsb.lol, OpenSky)
  validation/   range and plausibility checks
  state/        in-memory latest state + trails + grid index; ChangeDispatcher
  ingest/       poll loop with backoff, feed health, stale eviction
  history/      sampler, batch writer, partitions, history queries (db profile)
  airport/      OurAirports import and queries (db profile)
  api/          REST /api/v1, problem-detail errors
  realtime/     WebSocket /ws/aircraft: protocol v2, per-client views, level of detail, shared encoding
  resources/db/migration/   Flyway SQL
frontend/  React 19 + Vite + Tailwind 4 + MapLibre GL JS 6 (JavaScript)
  live/         plain-JS aircraft store, WebSocket / REST / benchmark feeds, protocol checks
  map/          MapLibre layers (one GeoJSON source, SDF icons), map component
  components/   status bar, search, details panel, banners
docs/      HLD progress checklist, decision log, WebSocket protocol, roadmap status, performance, outreach,
           deployment guides, map-boundary review note
scripts/   mumbai-check.ps1: 5-minute adsb.fi coverage check around Mumbai
           coverage-compare.mjs: adsb.fi vs adsb.lol vs OpenSky, same area, same moment
           loadtest-ws.mjs: WebSocket load test (clients with mixed viewports)
```

## Compare free data sources

```powershell
node scripts/coverage-compare.mjs                 # 5 min around Mumbai, 100 nm
node scripts/coverage-compare.mjs --cities        # Mumbai, Delhi, Bengaluru, Chennai, Kolkata, Hyderabad
node scripts/coverage-compare.mjs --radius 250    # wider circle
node scripts/coverage-compare.mjs --report        # combine every saved run (scripts/out/)
```

Run it in the morning, evening and late night, then use `--report`. Only counts are saved. Daily limits: adsb.lol
500 requests, OpenSky 400 anonymous credits; a default run uses 15 requests per source.

## API

| Endpoint | Purpose |
| --- | --- |
| `GET /api/v1/aircraft?bbox=west,south,east,north&q=&limit=` | Current aircraft in an area, or search by callsign, ICAO24 or registration |
| `GET /api/v1/aircraft/{icao24}` | Current details and session trail |
| `GET /api/v1/aircraft/{icao24}/flight` | Airline, probable flight number and usual route (community data) |
| `GET /api/v1/aircraft/nearby?lat=&lon=&radius=` | Live aircraft near a point, nearest first |
| `GET /api/v1/aircraft/{icao24}/history?from=&to=` | Stored sampled positions (db profile) |
| `GET /api/v1/airports?q=` or `?bbox=` | Airport search or airports in an area (db profile) |
| `GET /api/v1/airports/{code}` | Airport plus live aircraft within 30 nm (db profile) |
| `GET /api/v1/airports/{code}/status` | Estimated status: holding, runway in use, movements, go-arounds, weather (db profile) |
| `GET /api/v1/me` | Who is signed in and how to sign in (accounts need the db profile) |
| `GET/POST /api/v1/me/filters`, `DELETE /api/v1/me/filters/{id}` | Saved map filters of the signed-in user |
| `GET/POST /api/v1/me/watchlist`, `DELETE /api/v1/me/watchlist/{id}` | Watched aircraft and airports of the signed-in user |
| `GET/POST /api/v1/me/alerts`, `DELETE /api/v1/me/alerts/{id}` | Alert rules of the signed-in user |
| `PUT /api/v1/me/email-alerts` | Turn e-mail alerts on or off (needs mail set up on the server) |
| `GET/POST /api/v1/unsubscribe?u=&t=` | Signed unsubscribe link from alert e-mails (no sign-in needed) |
| `GET /api/v1/me/alerts/events?after=`, `POST /api/v1/me/alerts/events/read` | Fired alerts (polled by the app) and read marks |
| `GET /api/v1/health` | App and feed health (status, last success, data age) |
| `WS /ws/aircraft` | Live stream; see [docs/websocket-protocol.md](docs/websocket-protocol.md) |
| `GET /actuator/health`, `/actuator/metrics` | Infrastructure health and Micrometer metrics |

## Shareable links

`/?airport=BOM` opens an airport; `/?aircraft=800abc` opens an aircraft by its ICAO 24-bit address.

## Operations

[docs/runbook.md](docs/runbook.md) (monitoring, incidents, rollback, backups, secrets) and
[docs/security-review.md](docs/security-review.md).

## Credits

Map: [OpenFreeMap](https://openfreemap.org), © OpenMapTiles, data © OpenStreetMap contributors. Airports:
[OurAirports](https://ourairports.com/data/) (public domain). Airlines and routes:
[Virtual Radar Server standing data](https://github.com/vradarserver/standing-data) (CC0). Weather:
[aviationweather.gov](https://aviationweather.gov) METAR (public domain). Check how
Indian boundaries are drawn at every zoom level before any public release. Aircraft data in live mode:
[adsb.fi](https://adsb.fi) (credit and link required).
