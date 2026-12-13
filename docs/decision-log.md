# Decision log

Decisions and measurements made while building AeroTrack India. Each entry says what was decided, why, and
when to revisit. Newest last. The HLD (version 2 draft, 28 Nov 2026) is the baseline; entries here record
where the build follows it, deviates from it, or found something it did not know.

| ID | Date | Decision |
| --- | --- | --- |
| D-001 | 2026-11-28 | Synthetic data is the default source |
| D-002 | 2026-11-28 | Java 21 for now; move to Java 25 when installed |
| D-003 | 2026-11-28 | Spring Boot 4.2.0, MVC + virtual threads, one modular monolith |
| D-004 | 2026-11-28 | Backend listens on port 8081 |
| D-005 | 2026-11-28 | adsb.fi times are anchored to local receive time |
| D-006 | 2026-11-28 | adsb.fi response format differs from the HLD notes |
| D-007 | 2026-11-28 | WebSocket: one sender thread per client, newest-state coalescing, shared encoding |
| D-008 | 2026-11-28 | Validation thresholds and the self-healing jump check |
| D-009 | 2026-11-28 | MapLibre 6 worker and stylesheet fixes |
| D-010 | 2026-11-28 | Synthetic identities cannot be mistaken for real aircraft |
| D-011 | 2026-11-28 | Browser tests use the installed Microsoft Edge |
| M-001 | 2026-11-28 | Coverage observations around Mumbai (adsb.fi) |
| M-002 | 2026-11-28 | Map benchmark: functional only, not yet measured |
| D-012 | 2026-11-29 | PostgreSQL in Docker on port 5442 |
| D-013 | 2026-11-29 | The backend runs in UTC |
| D-014 | 2026-11-29 | Persistence is optional (db profile); JdbcClient instead of JPA for now |
| D-015 | 2026-11-29 | One ChangeDispatcher feeds the live publisher and the history sampler |
| D-016 | 2026-11-29 | Scaling: protocol v2, level of detail by zoom, grid index |
| D-017 | 2026-11-29 | Map setup on 'style.load', not 'load' |
| D-018 | 2026-11-29 | Airline, flight number and route from VRS standing data (CC0) |
| D-019 | 2026-11-29 | Airport status estimated from live positions, runways and METAR |
| D-020 | 2026-11-29 | No boundary lines on the map until an official source is chosen |
| D-021 | 2026-11-29 | Automatic deploy after CI, with smoke test and automatic rollback |
| D-022 | 2026-11-29 | India's boundary from Survey of India data, switched on only with SoI permission |
| D-023 | 2026-11-29 | Render free plan as the first host: one container, airports in memory, no history |
| D-024 | 2026-11-29 | Private live mode: real aircraft on a server only behind the site password |
| D-025 | 2026-11-30 | Playback: area windows loaded by the browser and interpolated; Neon free for Render |
| D-026 | 2026-12-01 | Accounts: Google sign-in only, sessions in PostgreSQL, CSRF cookie, delete anytime |
| M-005 | 2026-11-29 | Route coverage on live data: 43 of 50 aircraft around Delhi |
| M-004 | 2026-11-29 | Load tests before and after scaling (docs/performance.md) |
| M-003 | 2026-11-28 | Free sources compared: no single source wins; free quotas cannot sustain live India-wide polling |

---

### D-001 Synthetic data is the default source
`aerotrack.source: synthetic` is the default. adsb.fi is selectable (`--aerotrack.source=adsbfi`) for private
use only; its terms are personal and non-commercial. The UI shows a "SIMULATED TRAFFIC" label and a source
badge on every screen, and the adsb.fi credit and link when it is active.
**Revisit:** when a source with written permission for public display exists (HLD Phase 6).

### D-002 Java 21 for now
The machine has Oracle JDK 21.0.6; the HLD recommends Java 25 LTS (Temurin) and lists 21 as a working
alternative. The code uses nothing beyond Java 21 (records, pattern matching for switch, virtual threads).
**Action:** install Temurin 25, then set `<java.version>25</java.version>` in `backend/pom.xml` and run the tests.

### D-003 Spring Boot 4.2.0
Confirmed on Maven Central on 28 Nov 2026 and generated with Spring Initializr. Boot 4 is modular, and two
things differ from older tutorials:
- Starters are split (`spring-boot-starter-webmvc`, `-websocket`, per-module `-test` starters).
- `RestClient.Builder` is no longer auto-configured with only the webmvc starter. The adsb.fi adapter builds
  its own `RestClient`, with explicit connect and read timeouts.
- Jackson 3 (`tools.jackson.*`) is the JSON library; annotations stay in `com.fasterxml.jackson.annotation`.

### D-004 Port 8081
Port 8080 is used by a local Jenkins on the development PC. The backend uses 8081, and the Vite proxy points
there (override with `AEROTRACK_BACKEND`).

### D-005 adsb.fi times anchored to local receive time
**HLD rule:** position time = provider time ("now") minus `seen_pos`.
**Found:** the provider clock was consistently 4 to 6 s ahead of this PC's clock (11 polls over two runs). With
the HLD rule, positions appeared to come from the future and ages were understated.
**Decision:** position time = local receive time minus `seen_pos` (and fields time = receive time minus
`seen`). Ages are then consistent with the clock that freshness is measured against. Request latency (under
1 s) is ignored, which makes positions look very slightly fresher than they are. The skew is logged once
per run and printed by `scripts/mumbai-check.ps1`.
**Revisit:** when the PC clock is known to be correct (Windows time sync), compare again; on a server with NTP,
consider switching back to provider time.

### D-006 adsb.fi response format
The v2 area endpoint `/api/v2/lat/{lat}/lon/{lon}/dist/{nm}` returned:
- `now` in **seconds** with a fraction (e.g. `1795875998.001`). The HLD notes said milliseconds.
- the aircraft list under `aircraft` (readsb tools commonly use `ac`).
The mapper accepts both units (values above 1e11 are treated as milliseconds) and both keys. Covered by tests.

### D-007 WebSocket delivery design
- Raw Spring WebSocket handler at `/ws/aircraft`, versioned JSON (protocol v1, `docs/websocket-protocol.md`).
- **Per-client view** (`ClientView`) holds the subscription, the set of aircraft the client has, and pending
  changes coalesced to the newest state per aircraft. A slow client therefore receives the latest picture;
  pending data is bounded by the number of aircraft, never by elapsed time.
- **One virtual thread per client** does all sending, so a slow or stuck client cannot delay others. Tomcat's
  blocking-send timeout (`aerotrack.realtime.send-timeout`, 10 s) closes a stuck connection; the browser
  reconnects and gets a fresh snapshot.
- **Shared encoding:** each aircraft version is serialized to JSON once and reused for every client.
- Stream messages omit the `freshness` field; browsers compute LIVE or STALE from `positionTime` and the server
  clock offset, so a cached encoding never carries an outdated label.
- Limits: maximum sessions, maximum bbox span (60 degrees), maximum snapshot size, inbound message size,
  SUBSCRIBE rate (30 per 10 s), allowed origins. After 20 invalid messages the connection is closed.

### D-008 Validation thresholds
Proposed starting points, to be tuned against real data:
- Latitude -90 to 90, longitude -180 to 180; a position more than 30 s in the future is dropped.
- Altitude outside -1,500 to 80,000 ft becomes empty; negative speed and track outside 0 to 360 become empty.
- **Jump check:** an implied speed above 1,200 kt (over more than 2 nm) between fixes rejects the new
  position. It only compares against a previous fix less than 30 s old, so a bad first fix cannot block an
  aircraft for longer than 30 s.
- A bad position is stripped but the report's other fields still merge; only a bad ICAO24 rejects a report.

### D-009 MapLibre 6 and Tailwind 4 fixes
- MapLibre 6 ships its web worker as a separate self-contained module and locates it relative to its own URL,
  which fails under Vite's dependency pre-bundling ("Worker failed to load"). Fix: import
  `maplibre-gl/dist/maplibre-gl-worker.mjs?url` and call `setWorkerUrl()`.
- `maplibre-gl.css` sets `.maplibregl-map { position: relative }`. Unlayered CSS beats Tailwind 4's layered
  utilities, so an `absolute inset-0` class on the map container was ignored and the map had zero height.
  Fix: size the container with an inline style inside an absolutely positioned wrapper.
- Aircraft icons are signed-distance-field images generated in the browser, tinted by altitude and outlined
  for selection on the GPU (no image files, one layer for all aircraft).

### D-010 Synthetic identities
Synthetic aircraft use ICAO24 addresses F10000 upward (an unallocated block), callsigns `SIM…` and
registrations `SIM-…`, with `synthetic: true` on every record. The benchmark mode uses `E…` addresses and
`BENCH…` callsigns.

### D-011 Browser tests use the installed Edge
Playwright runs with `channel: 'msedge'`, so no browser download is needed. Headless rendering uses SwiftShader
(software WebGL), which is fine for correctness checks but **not** for frame-rate measurements.

### M-001 Coverage observations around Mumbai (adsb.fi, 100 nm radius)
| Time (IST) | Polls | Aircraft per poll | Positions 15 s old or newer | Notes |
| --- | --- | --- | --- | --- |
| 17:33 (HLD) | 1 | 3 | 2 | From the HLD |
| 20:11 | 3 | 3 | n/a | Backend run; IndiGo arrivals and departures |
| 20:28 | 3 | 1 | 1 | Script test run |
| 20:29 | 2 | 1 | 0 | Oldest position 58 s |

Mumbai normally has far more traffic than this within 100 nm, so adsb.fi coverage there appears thin. This
supports the HLD's risk "weak coverage over India". **Next:** run `scripts/mumbai-check.ps1` in the morning,
evening and late night for 5 minutes each, and add the results here before choosing a source.

### M-002 Map benchmark (HLD 4.5, Phase 1)
`?bench=5000` renders 5,000 aircraft updating once per second; headless Edge confirmed all 5,000 drawn with no
errors. Its 6 fps comes from software rendering and is **not** a measurement. **Next:** open
`http://localhost:5173/?bench=5000` on the target laptop and a mid-range phone, pan and zoom for a minute, and
record the fps and worst-frame figures here. The pass mark is 30 fps or better with no growing backlog.

### M-003 Free sources compared (evening, 28 Nov 2026, `scripts/coverage-compare.mjs`)
"Share" = average fraction of all aircraft with a fresh position (<= 15 s) from any source that this source had.

| Run | Any source (fresh/poll) | adsb.fi | adsb.lol | OpenSky |
| --- | --- | --- | --- | --- |
| Mumbai 100 nm, 15 polls, 20:50 IST | 3.3 | 2.1 (65%) | 3.3 (99%) | 0.6 (15%) |
| Mumbai 250 nm, 15 polls, 20:57 IST | 12.9 | 2.3 (17%) | 7.8 (60%) | 9.1 (70%) |
| 6 airports, 100 nm, 2 rounds, 20:55 IST | Delhi 31, Bengaluru 23.5, Kolkata 21.5, Chennai 17.5, Hyderabad 16.5, Mumbai 3.5 | 90% | 81% | 58% |

- **No single source wins.** adsb.fi was best India-wide; adsb.lol was best close to Mumbai; OpenSky was best in
  the wider Mumbai circle, saw nothing around Hyderabad, and returns many positions older than 60 s.
  Each source saw aircraft the others missed (up to 5 per run), so merging sources gives the most coverage.
- **Mumbai itself is a feeder gap:** 3 to 5 fresh aircraft within 100 nm, versus 31 around Delhi.
- airplanes.live refused anonymous API use (HTTP 403, asks for an email describing the project).
- **Quotas** (response headers): adsb.lol 500 requests/day, about 1 per 3 minutes; OpenSky anonymous 400
  credits/day (registered accounts get more). adsb.fi allows 1 request/s. Only adsb.fi can be polled live
  without asking for more access, and its terms are personal, non-commercial.
- Single evening sample: repeat in the morning and late night before deciding.

### D-012 PostgreSQL on port 5442
Ports 5432 and 5433 are used by other PostgreSQL instances on the dev PC. `docker-compose.yml` publishes
PostgreSQL 18.6 + PostGIS 3.6.4 (`postgis/postgis:18-3.6`) on 127.0.0.1:5442 only. The development password is a
default in `docker-compose.yml` and `application-db.yml`; set `AEROTRACK_DB_PASSWORD` for anything else.
PostGIS 3.7 images exist; 3.6 was chosen as the more mature line. Recheck before production (HLD 4.4).

### D-013 The backend runs in UTC
On Windows the JVM default time zone was "Asia/Calcutta", an old alias that the PostgreSQL 18 image rejects when
the JDBC driver sends it at connect time ("invalid value for parameter TimeZone"). `AeroTrackApplication.main`
sets UTC, and Surefire runs tests with `-Duser.timezone=UTC`. All times in the app are UTC instants; the browser
shows local time.

### D-014 Persistence is optional; JdbcClient for now
- Without `--spring.profiles.active=db` the app runs fully in memory, as in Phases 1 and 2, and the history and
  airport endpoints answer 503 "Feature not enabled". The DataSource, JDBC and Flyway auto-configurations are
  excluded in `application.yml` and re-enabled by `application-db.yml`.
- The HLD suggests Spring Data JPA for ordinary records. With only airports so far (read-mostly, spatial
  queries), plain SQL through JdbcClient is simpler. Revisit when accounts, filters and alerts arrive (Phase 5).
- **Storage allowlist:** `aerotrack.history.store-sources` (default: synthetic only). adsb.fi data is never
  written, because its terms do not permit it.
- History is sampled (one point per 10 s, or sooner on a 15° turn, a 1,000 ft altitude change, or a
  ground/air change), written in batches by its own thread, and partitioned by UTC day with 7-day retention
  (whole partitions dropped). A full queue or failed write drops rows and records the lost time range in
  `history_gap`; the live map is never delayed.
- Airports: OurAirports `airports.csv` (public domain, credit requested), imported once when the table is empty,
  in the background. India only by default: 320 airports (43 large, 98 medium, 178 small, 1 seaplane base).

### D-015 One ChangeDispatcher
`StateStore.drainChanges()` has a single consumer, `ChangeDispatcher`, which hands each batch to every
`ChangeListener` (`LivePublisher`, `HistorySampler`). When instances are split, a broker publisher (Valkey
Pub/Sub) becomes another listener.

### D-016 Scaling: protocol v2, level of detail, grid index
Measured before and after in `docs/performance.md`:
- **Protocol v2:** aircraft as arrays with a field list in HELLO, epoch-ms times, 5-decimal coordinates, source
  as an index; registration and type via REST. About 380 → 89 bytes per aircraft; Tomcat's permessage-deflate
  takes it to about 27 bytes on the wire.
- **Level of detail:** SUBSCRIBE carries the zoom. Below zoom 5, UPDATEs at most every 10 s; below 7, every 3 s.
  Changes keep coalescing meanwhile, so the client still gets the newest state.
- **Grid index (1° cells):** in the state store (snapshots, nearby) and per batch (`TickIndex`), so the fan-out
  checks only the cells a client sees.
Result at 1,000 clients and 5,000 aircraft: 76 → 5.1 MB/s payload, backend CPU 0.30 → 0.12.

### D-017 Map setup on 'style.load'
MapLibre's `load` waits for every base-map tile. With a slow tile server the map stayed empty of aircraft
while the data connection was up. Layers and the subscription now start on `style.load`, which also fires again
after a WebGL context loss; setup is idempotent and refills the aircraft source from the store.

### M-004 Load tests
See `docs/performance.md`. In short, at 1,000 clients and 5,000 aircraft: payload 76 → 5.1 MB/s, 100% of
updates within 2 s, ingest 28.8 ms p95. Reconnect storm (1,000 clients in 2 s): no errors, snapshot p95 at most
139 ms. At 50,000 aircraft, ingest p95 rises to 208 ms: single-threaded processing is the next limit.

### D-018 Airline, flight number and route
- **Source:** Virtual Radar Server standing data (github.com/vradarserver/standing-data, **CC0**,
  community-maintained, updated daily). adsb.lol's route lookup uses the same data, but its API returned empty
  "201" responses on 29 Nov 2026, and OpenSky's routes endpoint returned 404, so the files are read directly.
- Files are fetched per airline/airport file when an aircraft is selected (`GET /api/v1/aircraft/{icao24}/flight`)
  and cached in memory for 24 h. No rate limits, and no third-party API in the live path.
- Callsigns are normalised with the dataset's own rules. Routes match the **exact** normalised callsign only:
  IGO552P is not assumed to be IGO552.
- A **flight number** (e.g. 6E 5173) is shown only when the callsign number is all digits. Letters (AIC3ZM,
  IGO365W) usually mean an ATC callsign that differs from the ticketed number, so no number is guessed.
- A route is a callsign's usual route, not a schedule. Each answer checks that the aircraft's position fits a
  leg (detour at most 1.2 × leg + 60 nm) and warns when it does not.
- Simulated aircraft never get real airline or route data. Search accepts flight numbers ("6E 5173" finds IGO5173).
- Schedules, delays and gates still need a licensed source (provider enquiries are kept outside this repository).

### M-005 Route coverage on live data
29 Nov 2026, about 01:55 IST, adsb.fi, 250 nm around Delhi: 50 aircraft. Route found for 43 (86%), 5 had no
recorded route (mostly letter-suffixed callsigns such as IGO365W), 2 had no airline callsign, and 1 found route
did not fit the aircraft's position. Night-time traffic was mostly international overflights.

### D-019 Airport status ("how is this airport right now?")
`GET /api/v1/airports/{code}/status` (db profile). Estimated from live positions; not official.
- **Track history:** one sample per aircraft every 5 s for 15 minutes, only below FL250 or on the ground. Kept
  for 15 minutes after an aircraft leaves the map, so landed flights still count.
- **Holding:** turned through at least 330 degrees in the last 10 minutes while staying within 10 nm of one spot,
  below FL250 within 50 nm. Hold time is capped at about 15 minutes by the history length. Known false positive:
  any aircraft flying a full circle (vectoring, or the simulator's random fleet).
- **Arrivals / departures (15 min):** descended / climbed through 2,000 ft above the airport within 10 nm, or
  touched down / lifted off within 3 nm. **Go-around:** descended (airborne) to below 1,200 ft within 5 nm, then
  climbed 1,000 ft without landing; it replaces the arrival. A take-off is not a go-around.
- **Runway in use:** votes from low aircraft and recent movements aligned within 20 degrees and 2 nm of a runway
  direction. Runways: OurAirports `runways.csv` (public domain); 291 for Indian airports.
- **Weather:** METAR from aviationweather.gov (US government, public domain), cached 5 minutes per station,
  decoded locally (Indian visibility in metres, fog, mist, haze, smoke). Under 1,500 m or a ceiling under 500 ft
  is "low visibility".
- **Level:** Delays likely (3+ holding, a hold of 10+ min, 2+ go-arounds, or low visibility with 3+ arrivals
  waiting), Busy (any holding or 8+ inbound), Normal, or Not enough data (nothing seen within 50 nm).
- **Simulated airport scenario** (`aerotrack.synthetic.scenario`, on by default): Mumbai runway 27 arrivals on a
  3 degree glide path, 10% go-arounds, a four-aircraft holding stack 18 nm north-east, departures. Synthetic
  addresses and callsigns, and the status carries a "traffic is simulated" note.
- Checked on 29 Nov 2026 after 6 minutes of the scenario: Delays likely, 5 holding up to 6 min, runway 27,
  3 arrivals and 3 departures in 15 minutes; real METAR: wind 280/5 kt, 2,500 m in smoke.

### D-020 No boundary lines on the map
OpenFreeMap/OpenStreetMap draws de-facto lines in disputed areas and does not show India's official boundary.
Drawing "lines claimed by India" from the same data left most of the northern boundary missing (Kashmir, Ladakh,
Arunachal Pradesh), so it was not released. All boundary layers (international, disputed, state) are hidden;
the About page says the map is not an authoritative depiction of boundaries. Screenshots and open questions for
legal review: `docs/map-boundaries.md`. An official boundary needs an authoritative source (Survey of India data
with a suitable licence, or an Indian map provider).

### D-021 Automatic deploy
`.github/workflows/deploy.yml` runs after CI succeeds on `main`: it SSHes to the server with a deploy-only key,
runs `deploy/update.sh <commit>` for the exact tested commit, runs `e2e/prod-smoke.spec.js` against the live URL
(logging in when the site is password-protected) and, on any failure, rolls back to the previously running
commit. It is inert until the repository secrets are set.

### D-022 India's boundary from Survey of India data
Government of India: political maps of India must follow Survey of India maps or SoI digital boundary data (DST
Geospatial Guidelines, 15 Feb 2021). `deploy/fetch-soi-boundary.sh` downloads SoI's "Outline of India" vector data
(1:16m, dated 13 Feb 2026), reprojects and simplifies it (about 250 m) with GDAL in Docker; the map draws it up to
zoom 8 with the credit "Boundary: Source: Survey of India, Government of India", keeps the base map's own boundary
lines hidden, and hides region labels using Pakistan's administrative names inside India's boundary. SoI's copyright
policy requires written permission to reproduce its material, so the file is never committed (public repository)
and is deployed only with `SOI_BOUNDARY=on` (default off). Permission request: drafted, kept outside this repository. Review note:
`docs/map-boundaries.md`.

### D-023 Render free plan as the first host
Oracle Cloud's free tier needs a payment card for sign-up; Render's free plan does not. A Render web service gets
one port and the free PostgreSQL is deleted after 30 days, so `deploy/render/Dockerfile` runs Caddy and the backend
in one container (same Caddyfile, password, headers and proxy as the Compose stack) with no database: India's
airports and runways are loaded into memory (`aerotrack.airports.in-memory`, `InMemoryAirportDirectory`, same answers
as the PostGIS repository) and position history/playback is off. Measured with Render's free limits (512 MB, 0.1 CPU):
about 180 MB used; backend ready about 2 minutes after a start, airports about 2 minutes later. The service sleeps
after 15 minutes without visitors. The Oracle/Compose setup is unchanged and remains the path for history and scale.

### D-024 Private live mode
The owner wants real aircraft on the Render site before any provider has granted public use. adsb.fi allows
personal, non-commercial use, so a server may show it only to its owner: with the `prod` profile, `aerotrack.source`
other than synthetic is honoured only when `aerotrack.private-live=true` AND `SITE_PASSWORD=on` (the whole site is
behind the login). Otherwise `PrivateLiveMode` (an EnvironmentPostProcessor) switches the source back to synthetic
before any bean exists, so turning the password off can never publish live data; `ProductionGuard` re-checks the
same rule, and live data is still never stored. Tested in the Render image: password on, 83 real aircraft around
Delhi; password off, simulated.

### D-025 Playback
- **API:** `GET /api/v1/history/range` (oldest/newest recorded, whether the current source is recorded) and
  `GET /api/v1/history/area?bbox&from&to` (every stored position in an area, at most 30 minutes, compact rows
  like the live stream). A time index on `aircraft_position` (V4) serves both; the primary key cannot.
- **Browser:** playback is a third feed (`playbackFeed.js`) writing into the same aircraft store as the live
  feeds, so map, selection and panels are unchanged. It loads 10-minute windows for a slightly widened area,
  prefetches the next window, and interpolates between samples (straight line; heading the short way round). A
  sample is held for 60 s with its own time (it ages like a stale live aircraft) and nothing is extrapolated; gaps
  over 3 minutes are not bridged. The store's clock is set to the playback time, so ages mean the same as live.
- **Storage:** the source allowlist is unchanged: adsb.fi is never stored, so live mode records nothing and
  playback says so.
- **Render:** Neon's free PostgreSQL (1 GB, sleeps when idle, no card). Sampling every 30 s and 1-day retention:
  about 15 rows/s with simulated traffic, about 250 MB per recorded day, at most about two days kept. Measured in
  the Render image against PostGIS with Render's limits: 185 MB memory.

### D-026 Accounts (Week 5)
- **Google sign-in only** (OpenID Connect through Spring Security): no passwords stored, one click for users,
  basic scopes only (no Google review needed to publish). A local test login (`aerotrack.auth.dev-login`) exists
  for development and browser tests; `ProductionGuard` refuses to start a server with it.
- **Data kept:** `app_user` = provider, provider account ID, e-mail, display name, created and last sign-in times.
  Deleting the account deletes the row and all its sessions (sessions are indexed by `user:<id>`); later personal
  data (saved filters, watchlists, alerts) will reference `app_user` with ON DELETE CASCADE.
- **Sessions in PostgreSQL** (Spring Session JDBC, tables in Flyway V5): Render sleeps and redeploys often; users
  stay signed in for up to 30 days. Cookie `AEROTRACK_SESSION`: HttpOnly, SameSite=Lax (needed for Google's
  redirect back), Secure on servers. No session is created for visitors who are not signed in.
- **CSRF:** Spring Security's SPA mode: `XSRF-TOKEN` cookie, `X-XSRF-TOKEN` header on every POST/PUT/DELETE.
- **Everything stays public**: accounts only add personal features. The site's Basic password (Caddy) is ignored
  by the backend (no Basic login there). Sign-in paths live under `/api/v1/auth/` so the existing proxy route
  covers them; the Google callback is built from forwarded headers (checked in the Render image: https address).
- Accounts need the database; without it `/api/v1/me` says `accountsAvailable: false` and the app shows nothing.

### D-027 Map filters, saved filters and watchlists (Week 6)
- **Filter on the map, not on the server:** altitude band, airborne / on ground, callsign prefix (airline ICAO code,
  e.g. AIC, IGO) and "only my watchlist", combined with AND. Applied as a MapLibre layer filter, so the data and
  the WebSocket subscription do not change and clearing is instant. The same filter object drives a JavaScript
  check for the "N match filter" count; a unit test evaluates the real MapLibre expression against the JavaScript
  check so the two always agree. The selected aircraft always stays visible.
- **Works without an account:** the current filter is kept in the browser (localStorage). Saving named filters
  and the watchlist need a signed-in account and the database.
- **Stored per account** (Flyway V6): `saved_filter` (unique name per user, saving the same name replaces it) and
  `watch_item` (kind `aircraft` by ICAO 24-bit address, i.e. the airframe, or `airport` by code; optional label).
  Both reference `app_user` with ON DELETE CASCADE, so deleting the account deletes them. Limits: 20 filters and
  100 watch items per account (409 when reached). API: `GET/POST /api/v1/me/filters`, `DELETE
  /api/v1/me/filters/{id}`, same for `/api/v1/me/watchlist`; 401 when signed out, CSRF header required, users
  can only see and delete their own rows (404 otherwise).
- **Watchlist on the map:** watched aircraft get an amber ring (feature-state). Clicking a watched aircraft finds
  it anywhere the server tracks it (`GET /api/v1/aircraft/{icao24}`), not only in the current view.
- In simulated mode callsigns are `SIM…`, so airline prefixes match nothing there; they matter with real data.

### D-028 Alerts (Week 7)
- **Rules per account** (Flyway V7 `alert_rule`): an aircraft (ICAO 24-bit address) and an event: takes off,
  lands, appears (tracked again after leaving coverage), or comes within 2-100 nm of an airport. The airport's
  position is copied into the rule when it is created, so checking needs no airport lookup. 50 rules per
  account (409 when reached).
- **Checked on the server** every 5 s against the live state store (`AlertEngine`, logic in `AlertDetector`).
  Take-off and landing need the new phase on two checks in a row (on-ground flags flicker); "airborne" needs an
  altitude. Nothing fires on the first look at an aircraft (after a restart or a new rule). Near-airport fires on
  entering the radius and re-arms only after leaving it plus 2 nm. A rule fires at most once per 10 minutes.
  Stale positions are ignored. Simulated aircraft are marked "(simulated)" in the message.
- **Delivered in the app:** fired alerts are stored (`alert_event`, 7 days, at most 200 per account); the app
  polls every 20 s and shows a pop-up, an unread badge, and a desktop notification when the tab is in the
  background and the user allowed it. E-mail is deferred: it needs a mail provider and opt-in handling.
- **Cheap when idle:** rules are loaded once and kept in memory (updated as users add or delete them); the newest
  alert id per user is kept in memory, so a poll with nothing new does not touch the database. That keeps Neon's
  free compute for real work. Deleting the account removes its rules from memory at once (`AccountDeleted`
  event) and its rows through ON DELETE CASCADE.
- **Limits, stated in the app:** checks run only while the server runs. On Render's free plan the server sleeps
  after 15 minutes without visitors, so alerts are not checked while nobody has the site open. One server
  instance only (rules and state are in process); a second instance would need shared state (HLD section 7).

### D-029 E-mail alerts (Week 8)
- **Opt-in per account** (`app_user.email_alerts`, Flyway V8, off by default), switched in the Alerts panel. Only
  offered when the server has an SMTP host (Spring's `spring.mail.*`), a sender, an https site address and a
  secret. A Google e-mail address is stored only when Google marks it verified; mail goes only to that address.
- **Any SMTP provider, no vendor lock-in** (Gmail app password for a first test, Brevo or another provider for a
  launch) instead of a provider-specific API.
- **Never blocks the alert checks:** `AlertMailer` queues the e-mail to its own thread (queue of 200); the
  account is looked up there, at most 20 e-mails per account per day (UTC); failures are logged and the alert
  still shows in the app.
- **Unsubscribe done properly:** every e-mail carries a link signed with HMAC-SHA256 (`UnsubscribeToken`: the
  account id, signed with `aerotrack.mail.unsubscribe-secret`) that turns e-mail off without signing in, plus
  `List-Unsubscribe` and one-click `List-Unsubscribe-Post` headers (the POST is the only CSRF exemption). Tokens
  work only for their own account and secret. Subject lines have no line breaks (labels are user-chosen).
- **Safe on a server:** `ProductionGuard.checkMail` refuses to start when an SMTP host is set without sender,
  https site address and a 32+ character secret. The mail health check is off so a mail outage never makes the
  site look unhealthy.
- **Tested against a real SMTP server** (GreenMail inside the tests): opt-in rules, the e-mail itself, headers,
  link, tampered links, another account's token, one-click POST, no e-mail without opt-in or after unsubscribing.
  Not tested: delivery through Gmail or Brevo and inbox placement; that needs your credentials.

### D-030 Visible take-off queue in the simulation (Week 9)
- **Why:** take-off alerts (D-028) need an aircraft that is about to take off. In the simulated Mumbai traffic the
  departures used to wait out of sight and then came in bursts: after the first three there was a gap of several
  minutes, and nothing a user could find and pick.
- **Now:** six departures (`aerotrack.synthetic.scenario.departures: 6`) stand in a line on the ground behind
  runway 27's holding point (0.2 nm apart, speed 0, SIM callsigns) and take off one after another in fixed slots,
  one every 75 s, the first after 20 s. Each aircraft leaves the picture 24 nm out and a new one joins the end of
  the queue in the next free slot, so the rhythm never breaks (tested over 30 minutes: 24 take-offs, never more
  than 100 s apart; the queue leaves in order).
- **For users:** the Alerts panel, in demo mode only, says where to look (zoom in near BOM), and a take-off alert
  on a waiting aircraft fires within about 1 to 7 minutes depending on its place in the queue. Checked live: alerts
  on all six fired, 75 s apart. The airport status page counts more movements than before (up to about 12
  departures in 15 minutes), still all simulated.
- Only the simulator changed; the alert engine and real-data paths are untouched.

### D-031 Production hardening (Week 10)
- **Limits:** besides the per-address limit, each account may make 60 changes a minute (burst 30) through
  `/api/v1/me/**` (`AccountWriteLimitFilter`, sharing `TokenBucketLimiter`); no new accounts beyond
  `AEROTRACK_MAX_USERS` (2000; existing users always sign in); request bodies over 64 KB are refused by Caddy.
- **Metrics:** Micrometer's Prometheus endpoint, with feed (`aerotrack_feed_delayed`,
  `aerotrack_feed_last_success_age_seconds`), alert and e-mail counters added. `/actuator` is not routed by the web
  server, so only Prometheus inside the network reaches it.
- **Monitoring stack** (optional, Compose only): `docker-compose.monitoring.yml` with Prometheus, 8 alert rules
  and a provisioned Grafana dashboard, both bound to localhost. Render's free plan uses an outside uptime monitor.
- **Backups for Neon:** `scripts/backup-db.sh` / `restore-db.sh` (AES-256, without sessions and history), tested by
  restoring into an empty database. The daily GitHub job refuses to run while the repository is public.
- **Runbook** ([runbook.md](runbook.md)) and **security review** ([security-review.md](security-review.md); a
  self-review, not an independent audit).

### D-032 Second source: adsb.lol merged with adsb.fi (Week 11)
- Private live mode only (`aerotrack.source=adsbfi` plus `aerotrack.adsblol.enabled=true`); the same rules as
  adsb.fi apply and nothing live is stored.
- **Quota decides the design:** adsb.lol allows about 500 requests a day, so it is asked every 3 minutes (the
  setting cannot go lower) while adsb.fi is polled every 5 s. It fills gaps; it cannot track an aircraft smoothly on
  its own: a position only seen by adsb.lol goes stale after 15 s and leaves the map after 60 s. Nothing is
  extrapolated.
- **Merge rules** (`SourceMerger`): matched by ICAO address; adsb.fi always wins; adsb.lol is used only when adsb.fi
  has had no position for that aircraft for 15 s; the usual out-of-order and jump checks follow. Each aircraft shows
  the source of its current position. A failing second source never affects the first.
- **HTTP/1.1 for adsb.lol:** measured 4 Dec 2026, one request took about 20 s over HTTP/2 and 1 s over HTTP/1.1.
- Live check around Delhi: adsb.lol returned 8 aircraft, all already seen by adsb.fi at that moment.
- Kafka (HLD "evaluate"): not needed. One process polls two sources a few times a minute.

### D-033 Shareable links and the labelling check (Week 11)
- `?aircraft=<icao24>` and `?airport=<code>` open the map there; the address bar follows the selection and both
  panels have a Share button. Unknown values are ignored; an aircraft that is not tracked gets a message.
- **Check that nothing simulated can look real** (HLD launch checklist) found one gap: playback showed replayed
  simulated aircraft without saying so. Now the playback badge says "SIMULATED, not real aircraft" and the replayed
  aircraft carry the simulated flag. Other places already labelled: live banner, status bar, aircraft panel, airport
  status note, alert messages and e-mails, About page.

### D-034 Phase 6, the parts code can do
- **Automatic security checks:** CodeQL for Java and JavaScript, Dependabot for Maven, npm and Actions.
- **Terms of use (draft)** in the About page next to the privacy notice: no navigation or safety use, no warranty,
  alerts may be missed. 👤 Needs a lawyer.
- **Tests that were still open:** stalled viewers are closed without affecting others; 450 viewers through the web
  server; rollback rehearsed on a copy of the production stack (performance.md, runbook.md).
- `AEROTRACK_MAX_SESSIONS_PER_IP` is now passed through Docker Compose (behind a shared office or campus address
  10 live connections may be too few).
- **No staging environment:** it needs a second server (money). CI builds the production images and tests them,
  and `-p <name>` runs a throwaway copy of the stack on one machine.

### D-035 In-app monitoring page
- **What:** a "Monitor" button opens a panel with six tiles and ten-minute charts: incoming messages per second,
  active aircraft, WebSocket connections, API response time (median and 95th percentile), processing failures, and
  data freshness. Numbers come from the server's own meters through `GET /api/v1/ops/stats`; the server samples them
  every 5 s and keeps the last 120 samples (10 minutes) in memory.
- **Honest numbers:** a rate is the change in a real counter over the real time between two readings. The first
  reading has nothing to compare with and shows "–", never zero. Gaps stay gaps in the charts.
- **API time** has its own timer (`ApiLatencyFilter`) because Spring's per-URL timers cannot be combined into one
  95th percentile. The monitoring page's own requests are left out of it, so watching the page does not change it.
- **503 is not an error:** this API answers 503 on purpose when a database feature is off (history on the free
  demo), so 503 is not counted in "API errors". Found by a test, because a healthy demo would otherwise show errors.
- **Exposure:** it shows how busy the server is, but no aircraft data or secrets. Before a public launch set
  `AEROTRACK_OPS_ENABLED=false` (the endpoint then does not exist and the panel says monitoring is off), or keep the
  site behind the password. History is in memory only, so a restart empties the charts; long-term history stays in
  Prometheus and Grafana (D-031).

### D-036 Aviation analytics panel
- **What:** an "Analytics" button opens counts of the aircraft the server tracks right now (the whole covered area,
  not only the map view): by type group, by altitude band, by country of registration, per degree square on a map
  grid, and the total over the last two hours. Data: `GET /api/v1/analytics/overview` (cached 5 s). Switch off with
  `AEROTRACK_ANALYTICS_ENABLED=false`.
- **Nothing is guessed.** Type group comes only from the reported ICAO type code (no code: "Not reported", unknown
  code: "Other type"). Altitude "not reported" is its own row, not zero. "Unknown" rows are listed last whatever their
  size. Every chart's rows add up to the total (tested).
- **Country means country of registration**, read from the aircraft's 24-bit address block, not where it flies or
  where the airline is based. The table lists the larger blocks only; the rest show as "Other registration".
  Simulated aircraft use an unallocated range on purpose and show "Simulated (no country)", so the demo cannot show
  a made-up country mix. 👤 Check the table against ICAO Annex 10 Volume III before using it for anything beyond a chart.
- **Activity over time** is the server's own two-hour memory (a point every 30 s). A restart empties it. Longer
  history by type or country would need the position history in the database, which holds simulated traffic only (adsb.fi
  forbids storing its data), so it is not offered.
- Charts: one blue for counts, a light-to-dark blue ramp for density, orange only to tell the second line apart.
  Hover text on every bar and square, and a table view of the time chart.

### D-037 Flight analytics for one aircraft
- **What:** the aircraft panel shows distance flown, time on record, average speed, top ground speed, average and
  highest altitude, and departure and arrival, worked out from the aircraft's stored positions (last hour).
  `GET /api/v1/aircraft/{icao24}/analytics?from=&to=` (same window rules as `/history`). Needs the database, like
  history; without it the section is hidden.
- **Only what the record supports.**
  - Distance, time and speed count only between two stored positions less than 5 minutes apart. A longer hole is
    not bridged with a straight line; it lowers the "covered" share, which the panel shows, with a warning below 90%.
  - Average altitude is time-weighted and skips positions with no altitude (never read as 0) and ground time.
  - **Departure and arrival** are named only when the track starts or ends on the ground within 3 nm of a known
    airport. A recording that starts or ends in the air says "Not observed", and nothing is guessed from the usual
    route. (Airline and usual route from community data stay separate, in the route block.)
- **Two speeds can differ.** Average speed is distance divided by the time between stored positions; top speed is
  what the aircraft reported. With the simulator the average runs about 8% higher because stored times follow receive
  time (D-005) while it moves in fixed steps. The panel explains this in a tooltip.
- **Simulated flights** are labelled "Worked out from simulated positions". Real aircraft need a source that
  permits storage (adsb.fi does not), so this is for simulated traffic until a licence exists.
- Tested with hand-checkable numbers (0.5° of latitude = 30 nm), hole handling, missing altitude, ground time, and
  against a real PostgreSQL in Docker.
- Found while testing: `AnalyticsApiTest` added an aircraft to an application context that other test classes share;
  it now has its own context.

### D-038 Playback upgrades: time range, rewind, trail, single aircraft
- **Time range:** From and To boxes (typed and shown in IST) and quick choices (last 15 minutes, last hour, whole
  recording) limit playback. The slider, play and rewind all stay inside the range; a range that ends before it starts
  is refused with a message, and a range outside what was recorded is ignored.
- **Rewind:** plays backwards at the chosen speed. The loaded 10-minute window sits mostly behind playback time when
  rewinding and mostly ahead when playing forward, so neither direction waits for data. At the start of the range it
  stops; pressing it again there continues from the end.
- **Trail:** when an aircraft is selected during playback, its trail is drawn from its own stored positions, only up
  to the playback time (it never runs ahead of the replay). A hole in the recording longer than 3 minutes is a break
  in the line, not a straight line drawn across it. The trail does not depend on the 10-minute window, so it is long
  enough to be useful.
- **Single-aircraft mode:** "Show only <callsign>" keeps just that aircraft on the map, replayed from its stored track
  (up to 50,000 positions, loaded in 24-hour pieces through the existing history endpoint).
- No new server endpoint was needed. Tested with unit tests (window placement, range clipping, trail breaks, IST
  conversion across midnight and new year) and a browser test against a real database: range, rewind, trail never
  ahead of the replay, and the map itself drawing exactly one aircraft in single mode.
- Replays only simulated traffic until a source that permits storage exists (adsb.fi forbids it), as before.

### D-039 Several cities from adsb.fi
- **Why:** one adsb.fi query reaches at most 250 nm, so one circle cannot cover Delhi, Mumbai, Bengaluru, Chennai and
  Kolkata. `AEROTRACK_ADSBFI_REGIONS` takes `india-metros` (those five, 250 nm each) or a list
  `Name:lat:lon:distNm;Name:lat:lon:distNm` (at most 8). Empty keeps the single circle from lat, lon and dist-nm.
- **Rate limit:** circles are asked one after another, never closer than 1.1 s apart (adsb.fi's public limit is 1
  request per second). Five circles take about 6 to 7 s per cycle, so positions are a little less fresh than with one
  circle; they stay inside the 15 s "live" window.
- **Merging:** an aircraft seen in two overlapping circles appears once, with its newest position. If some circles
  fail, the rest still count; only when all fail is the poll a failure (and back-off starts).
- **Measured (6 Dec 2026, afternoon):** about 210 aircraft across the five circles; within 60 nm of each city: Delhi 22,
  Chennai 8, Kolkata 12, Bengaluru 5, Mumbai 1. Mumbai remains the coverage gap (M-001, M-003).
- Same terms as before: private, personal, non-commercial; never stored; only behind the site password on a server.

### D-040 OpenSky Network as a third source
- **Why:** with no receiver of our own, Mumbai has very few aircraft on adsb.fi. In the earlier coverage test (M-003)
  OpenSky saw the most fresh aircraft in the wide Mumbai circle (9.1 against adsb.fi's 2.3 at 250 nm).
- **Order:** adsb.fi first, then adsb.lol, then OpenSky. Each later source fills only aircraft the earlier ones do not
  currently have (after the same hold-off), so a duplicate never overrides a better position. Each source has its
  own schedule and its own failure handling; one failing never stops the others.
- **Quota:** OpenSky charges credits by the size of the area (1 to 4). Anonymous is 400 credits a day, signed in
  (OAuth2 client credentials) 4,000. The app computes the cheapest safe interval from the box size and refuses a
  shorter configured one at start-up (same idea as adsb.lol). It also reads the rate-limit headers and backs off.
- **Honesty:** OpenSky positions are often old, so any older than `aerotrack.opensky.max-age` (60 s) are dropped
  rather than shown as live; missing values stay missing; the secret is never written to logs or errors.
- **Terms:** research and non-commercial use; attribution "The OpenSky Network" is shown. Never stored, private
  mode only, as for the other community sources.
- **Not verified:** the OAuth sign-in against the real auth server (no client credentials available yet).
- **Several cities (added later):** OpenSky asks one box per adsb.fi circle (for `india-metros`, five boxes of about 2
  credits each, 10 a cycle), one after another, merging duplicates by newest position. The safe interval follows the
  total: about 4 minutes signed in, 40 minutes anonymous. Measured live: 189 positions per cycle, 30 not seen by the
  other sources.
- **Background fetching (added later):** adsb.lol and OpenSky are asked in the background and their answer is used by
  the next poll that finds it ready. Before this, a slow or timing-out request stopped the map updating (seen on the
  deployed server as a pause of about a minute every 4 minutes).
