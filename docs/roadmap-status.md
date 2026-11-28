# Roadmap status

Tracks the HLD roadmap (section 8) phase by phase. "Done when" criteria are copied from the HLD.

| Phase | Name | Status |
| --- | --- | --- |
| 0 | Validate and design | Engineering parts done; source, legal and scope decisions open |
| 1 | Basic tracking | Done, except the map benchmark on real hardware |
| 2 | Real-time streaming (MVP) | Done |
| 3 | Details and history | Done, except playback controls and a public demo |
| 4 | Performance | Done for 5,000 aircraft and 1,000 clients; slow-client and real-hardware map tests open |
| 5 to 8 | Product, production, growth | Not started |

## Phase 0: Validate and design

| Task | Status |
| --- | --- |
| Git repository | Done (`main` branch, no commits yet) |
| Tools installed | Java 21 (Java 25 pending, D-002), Maven 3.9.9, Node 25 (HLD asks for Node 26 LTS), Git |
| Repeatable Mumbai coverage test | Done: `scripts/mumbai-check.ps1`. First runs logged in M-001 |
| Multi-source comparison (adsb.fi, adsb.lol, OpenSky) | Done: `scripts/coverage-compare.mjs`. Evening run logged in M-003 |
| Run it in the morning, evening and late night | **Open** (owner: you); evening done |
| Provider questions (pricing and terms) | Drafted: `docs/outreach/provider-emails.md`; **sending is open** (owner: you) |
| Receiver and map-boundary legal guidance | **Open** (owner: you) |
| Learning-only or commercial product decision | **Open** (owner: you) |
| Stages 2 to 4 detailed design | Partly: protocol, validation, schema and scaling decisions are written down (`websocket-protocol.md`, D-005 to D-017) |

**Done when:** source decision recorded; scope and design approved. Until then the default is synthetic data.

## Phase 1: Basic tracking

| Task | Status |
| --- | --- |
| Project skeletons (Spring Boot 4.2, React 19 + Vite + Tailwind 4 + MapLibre 6) | Done |
| Internal model, adapter interface | Done (`PositionReport`, `AircraftProvider`) |
| Synthetic source (with optional fault injection) | Done |
| adsb.fi adapter | Done; checked live (3 aircraft around Mumbai) |
| Validation | Done (D-008) |
| REST: `/api/v1/aircraft`, `/aircraft/{icao24}`, `/health` | Done |
| Markers rotated by track | Done (GPU symbol layer, altitude colours) |
| Logs, secret handling | Done: structured Spring logs; no credentials needed yet; `.env` and `application-local.yml` ignored by Git |
| 5,000-aircraft map test | Benchmark mode built (`?bench=5000`); **real-hardware run open** (M-002) |

**Done when:**
- Source switches by configuration: yes (`--aerotrack.source=adsbfi`).
- Invalid and missing data tests pass: yes (state, validator, mapper tests).
- Synthetic mode is labelled: yes (banner, badge, panel note, `synthetic: true` in data).

## Phase 2: Real-time streaming (the MVP)

| Task | Status |
| --- | --- |
| WebSocket, snapshot, viewport subscriptions | Done |
| Batched changes, about once per second, newest state per aircraft | Done |
| Stale removal (LIVE up to 15 s, faded up to 60 s, then removed) | Done (server and browser) |
| Reconnect with increasing randomized delay; heartbeat watchdog | Done |
| Connection and data-age indicator; feed-delayed banner | Done |

**Done when:**
- Markers move: verified (e2e test).
- Panning works: verified (e2e test: Delhi empties the map, Mumbai fills it again).
- Recovery after backend restart and feed loss: verified by script on 28 Nov 2026. The browser showed
  "connection lost", reconnected to a backend whose provider was unreachable and showed "feed delayed",
  then recovered fully after a normal restart.

## Phase 3: Details and history

| Task | Status |
| --- | --- |
| Details panel, search, session trails | Done (Phases 1 and 2); search now covers airports too |
| PostgreSQL 18 + PostGIS in Docker, Flyway migrations | Done (`docker-compose.yml`, port 5442; D-012) |
| Sampled history, daily partitions, retention | Done: 10 s or significant change; 7 days; gaps recorded (D-014) |
| History only where permitted | Done: storage allowlist, synthetic only by default |
| Airport dataset | Done: OurAirports (public domain), 320 Indian airports |
| Airport search and pages | Done: `/api/v1/airports`, airport panel with live aircraft within 30 nm |
| Nearby search | Done: `/api/v1/aircraft/nearby` (live state) |
| Track from stored history in the UI | Done: selected aircraft's track comes from history, extended live |
| Playback (scrub through history) | **Open**: API ready (`/history?from=&to=`); UI controls not built |
| Zustand / TanStack Query | Not needed yet; UI state is still small |
| Public synthetic demo (HTTPS, limits) | **Open**: needs hosting (Phase 6 decisions) |

**Done when:**
- History and spatial tests pass: yes (Testcontainers with real PostGIS: partitions, retention, gaps, airports,
  history, nearby).
- Retention runs: yes (hourly; tested by creating and dropping 13 old partitions).
- Demo has limits, HTTPS and no restricted data: open (no public demo yet).

## Phase 4: Performance

Results in `docs/performance.md`.

| Task | Status |
| --- | --- |
| Latency instrumentation | Done: Micrometer timers (ingest batch, change dispatch, history writes), WebSocket bytes and messages |
| Load tests with synthetic data | Done: `scripts/loadtest-ws.mjs` (Node instead of k6, which is not installed) |
| Bandwidth: compact protocol v2, level of detail by zoom | Done: 15x less payload at 1,000 clients |
| Filtering: grid spatial index | Done |
| Backpressure | Done (per-client newest-state coalescing, send timeout) |
| Slow-client load test | **Open** |
| 5,000-aircraft map test on the target laptop and a phone | **Open** (owner: you; open `?bench=5000`) |
| Valkey | Not triggered: one instance meets the targets |

**Done when:** test report states aircraft and client counts, p50/p95 delay, resource use and limits: yes
(`docs/performance.md`), for this PC. Repeat on the real server.

## Next

- Phase 5 (product features, second source) waits on provider replies for the second source.
- Smaller items: playback controls, the slow-client test, parallel ingestion above about 20,000 aircraft,
  low-zoom clustering for very large fleets.
