# HLD progress: what is done and what is left

A checklist of every section of "AeroTrack India: HLD and roadmap" (version 2 draft, 28 Nov 2026) against the code
in this repository, last updated 4 Dec 2026. Details of each decision are in [decision-log.md](decision-log.md); test
results are in [performance.md](performance.md).

**Legend:** ✅ done · 🟡 partly done · ❌ not done · ⏸ not needed yet (the HLD says add it only when a trigger is met)
· 👤 needs you (a decision, an email, legal advice or hardware), not code.

## Summary

| Area | Status |
| --- | --- |
| Roadmap phases 0–2 (private MVP) | ✅ Done, apart from 👤 items in Phase 0 |
| Phase 3 (details and history) | ✅ Done, including playback; deployed privately on Render |
| Phase 4 (performance) | ✅ Done in the lab; real-hardware map test and slow-client test open |
| Phase 5 (product features, second source) | ✅ Airport pages, weather, accounts, filters, watchlists, alerts (app and e-mail), second source (D-025 to D-033) |
| Phase 6 (production readiness) | 🟡 The engineering is done (D-031, D-034); 👤 data rights, legal review, independent security check, budget and a staging server remain |
| Phases 7–8 (launch, growth) | ❌ Blocked by 👤 data rights and budget |
| Biggest blocker | 👤 A data licence for public display. The free sources forbid commercial use and are thin over Mumbai. |

## The project in one page: levels

| Level | Status | What is missing |
| --- | --- | --- |
| Private prototype | ✅ | Runs locally on synthetic or adsb.fi (private) data |
| Public demo (simulated traffic) | 🟡 | Ready to deploy on Render free (no card; D-023) or Oracle Cloud (scripts, HTTPS, password, rate limits); 👤 create the service; boundary check before going public |
| Public beta (real data) | ❌ | 👤 Written permission from a data source |
| Production | ❌ | Phase 6 checklist below |
| Commercial / global | ❌ | 👤 Commercial licences, business case |

## "What we know today": updated

| HLD statement | What we found |
| --- | --- |
| adsb.fi: free, 1 request/s, 250 nm, personal use | ✅ Integrated. Found `now` is in **seconds**, not milliseconds, and its clock runs 4–6 s ahead (D-005, D-006) |
| Mumbai snapshot: 3 aircraft | ✅ Repeated: 1–5 fresh aircraft within 100 nm; Delhi 31. Mumbai is a coverage gap (M-001, M-003) |
| ADS-B Exchange streaming: price unknown | 🟡 Enquiry email drafted (docs/outreach); 👤 not sent |
| No schedules, origin or destination | 🟡 Origin/destination now shown from community route data (CC0, D-018). Schedules and flight status still need a licence |
| Own receiver on hold (legal) | 👤 Still on hold |

## Features by release

| Release | Feature | Status |
| --- | --- | --- |
| MVP | Live map, rotated markers, aircraft panel | ✅ |
| MVP | Callsign and ICAO24 search | ✅ Also registration, flight number (6E 5173) and airports |
| MVP | Session trails, data age and source labels | ✅ |
| Version 1 | Stored history | ✅ Synthetic only (adsb.fi may not be stored) |
| Version 1 | Playback | ✅ time slider, play/pause, speeds 1–120× (D-025); time range, rewind, trail, single aircraft (D-038) |
| Version 1 | Airport pages | ✅ Airport panel with live aircraft and status; shareable link per airport and aircraft (D-033) |
| Version 1 | Accounts, saved filters, alerts | 🟡 accounts ✅ (Google sign-in, delete anytime); filters and watchlists ✅ (D-027); in-app alerts ✅ (D-028); e-mail alerts ✅ (D-029, needs an SMTP account); demo take-off queue ✅ (D-030) |
| Version 1 | Wider India coverage | 🟡 Code handles all of India; free data coverage is the limit |
| Later | Schedules and flight status | ❌ 👤 needs a licensed source (routes only, from community data) |
| Later | Weather layers | 🟡 Airport weather (METAR) in the status panel; no map layer |
| Later | Analytics, paid plans, public API, global coverage | ❌ |

## 1. MVP design (one Spring Boot app + React)

| Module | Status |
| --- | --- |
| provider (one adapter per source, backoff, timeouts) | ✅ synthetic + adsb.fi; a streaming (gRPC) adapter not needed yet |
| normalization | ✅ |
| validation | ✅ |
| state (latest, trail, stale cleanup, spatial lookup) | ✅ with a 1° grid index |
| api | ✅ |
| realtime (viewport subscriptions, batching, heartbeats, slow clients) | ✅ |

## 2. Production target

| Component | Status |
| --- | --- |
| Licensed live feed(s) | ❌ 👤 |
| Own receivers | ❌ 👤 legal check first |
| Schedule data | ❌ 👤 licence |
| Airport and weather data | ✅ OurAirports airports + runways, aviationweather.gov METAR |
| Reference data jobs | 🟡 Imported once at startup; no scheduled refresh |
| State processor: validate, detect events | ✅ including airport movements and holding (D-019) |
| State processor: merge several sources | 🟡 adsb.fi circles for several cities, adsb.lol and OpenSky as gap fillers (D-032, D-039, D-040); no licensed multi-source merge |
| PostgreSQL + PostGIS | ✅ |
| Valkey, broker (Valkey Pub/Sub or Kafka) | ⏸ not triggered: one instance meets the targets |
| Separate ingestion service with standby | ⏸ |
| 2+ WebSocket gateways, load balancer, CDN | ⏸ / ❌ (no hosting yet) |
| REST instances with auth and rate limits | ❌ no auth or REST rate limits yet |
| Alert worker | ❌ Phase 5 |

## 3. Data flow rules

| Rule | Status |
| --- | --- |
| Identity by ICAO24, "~" non-ICAO, callsign as attribute | ✅ |
| Position time per adapter, UTC | ✅ anchored to receive time (D-005) |
| Range checks, impossible jumps, "ground" altitude | ✅ |
| Missing fields stay empty; no marker without coordinates | ✅ |
| Duplicates and out-of-order handling, field merge by time | ✅ |
| Freshness 15 s / 60 s, "feed delayed" banner | ✅ |
| Publish only changes in each viewport, about once per second | ✅ plus level of detail by zoom (D-016) |
| Browser subscription flow (steps 1–6), subId + seq, heartbeat, slow clients | ✅ |
| History: sampling, batch writes, partitions, retention, gaps on DB failure | ✅ |
| History: REST endpoint and trail | ✅ |
| History: playback | ✅ |
| Reference and search path | ✅ airports; schedules ❌ |

**REST API (3.3):**

| Endpoint | Status |
| --- | --- |
| `GET /aircraft?bbox=&q=`, `/aircraft/{icao24}`, `/health` | ✅ |
| `GET /aircraft/{icao24}/history` | ✅ |
| `GET /airports`, `/airports/{icao}` | ✅ plus `/airports/{code}/status` |
| `GET /aircraft/nearby` | ✅ |
| `/me/filters`, `/me/alerts` | ✅ plus `/me/watchlist`, e-mail settings and unsubscribe |
| Extra: `/aircraft/{icao24}/flight` (airline, route) | ✅ not in the HLD |

**Data model (3.3):**

| Table | Status |
| --- | --- |
| aircraft_position (PostGIS, partitioned by time) | ✅ |
| airport | ✅ plus runway |
| aircraft (registration, type, operator) | ❌ registration and type come from the feed; no registry table |
| app_user, saved_filter, alert_rule | ✅ plus watch_item and alert_event (V5 to V8) |
| flight | ❌ needs a source that identifies flights |

## 4. Technology stack

| Item | Status |
| --- | --- |
| Java 25 | ❌ running on Java 21 (allowed by the HLD); 👤 install Temurin 25 |
| Spring Boot 4.2, MVC, virtual threads, RestClient | ✅ |
| In-memory state behind a StateStore interface | ✅ |
| React 19, JavaScript, Vite, Tailwind 4 | ✅ |
| Node.js 26 LTS | ❌ Node 25 installed |
| MapLibre 6 symbol layer, OpenFreeMap tiles | ✅ |
| Indian boundary check on the map | 🟡 India's boundary from Survey of India data, as Government of India guidelines require (D-022); 👤 SoI written permission and legal review before switching it on publicly |
| Native WebSocket, versioned JSON | ✅ protocol v2 |
| Zustand, TanStack Query | ⏸ not needed yet |
| PostgreSQL 18 + PostGIS, Flyway, time partitions | ✅ |
| Valkey, Kafka | ⏸ |
| Docker Compose | ✅ whole app: database, backend, web (Caddy, HTTPS), backups (docs/deployment.md) |
| Git, GitHub | ✅ |
| GitHub Actions (CI) | ✅ tests, image build and a browser smoke test of the Docker stack on every push |
| Spring Data JPA | ⏸ JdbcClient used instead for now (D-014) |
| Map clustering at low zoom | ❌ level of detail used instead; needed above about 20,000 aircraft |

**Engineering tools:**

| Tool | Status |
| --- | --- |
| JUnit, Testcontainers | ✅ 157 backend tests |
| Vitest, Playwright | ✅ 36 unit tests, 8 browser tests |
| k6 load tests | 🟡 a Node load tester instead (k6 not installed) |
| Actuator, Micrometer | ✅ |
| Prometheus, Grafana | ✅ optional Compose stack with alert rules and a dashboard (D-031) |
| In-app monitoring page | ✅ messages per second, aircraft, connections, API time, failures, data freshness (D-035) |
| Aviation analytics panel | ✅ by type, altitude, country of registration, map squares, activity over time (D-036) |
| Flight analytics (per aircraft) | ✅ distance, time, speed, altitude, departure and arrival when observed (D-037); simulated traffic only until a source permits storage |
| Structured logs | ✅ JSON (ECS) in the prod profile |
| OpenTelemetry, central logging | ❌ Phase 6 |
| Sign-in (Spring Security + OpenID Connect) | ✅ Google; sessions in PostgreSQL; CSRF (D-026) |
| HTTPS (host TLS or Caddy/Nginx) | 🟡 Caddy with automatic HTTPS is ready; needs a server and domain |

**4.5 Prove the stack:**

| Test | Status |
| --- | --- |
| Map: 5,000 aircraft at about 30 fps on laptop and phone | 🟡 benchmark built (`?bench=5000`); 👤 run it on real hardware |
| Backend: 5,000 updates/s, under 50 ms p95 | ✅ 28.8 ms p95 |
| Live delivery: 100 then 1,000 clients, 95% within 2 s | ✅ 100% |
| Slow clients and reconnect storm | ✅ both tested (performance.md) |
| 50,000-aircraft stress test | ✅ limit recorded (ingest 208 ms p95) |
| 4.6 Delay budget measured per stage (p50/p95) | 🟡 delivery, dispatch and ingest measured; not end to end from the provider |

## 5. Production concerns

**Security and privacy:**

| Item | Status |
| --- | --- |
| Credentials only on the backend, never in Git | ✅ none needed yet; `.env` ignored |
| HTTPS and secure WebSockets | 🟡 ready in Caddy; switched on by setting a domain |
| Allowed-origin check, input and bbox validation | ✅ |
| WebSocket connection, message-size and subscription limits | ✅ |
| REST rate limits | ✅ per address (prod profile); WebSocket connections limited per address too |
| Established sign-in, data protection advice | 🟡 Google sign-in ✅; 👤 data protection advice |
| Policy for military and sensitive aircraft | ❌ 👤 legal advice |
| Indian boundary depiction; credits visible | 🟡 credits ✅; SoI boundary ready (D-022), 👤 SoI permission and legal review pending |

**Reliability:**

| Failure | Status |
| --- | --- |
| Provider errors: backoff with jitter, Retry-After, "feed delayed" | ✅ |
| Provider silent: age out, never invent movement, never show synthetic as live | ✅ (operator alerting ❌) |
| Backend restart: clients reconnect and get a snapshot | ✅ tested |
| Database down: live map continues, history gap recorded | ✅ tested |
| Broker or Valkey down | ⏸ no broker yet |
| Bad deployment: roll back | ✅ rehearsed on a copy of the stack (runbook.md); not on Render itself |

**Testing:** ✅ unit, adapter fixtures, API and WebSocket integration, fault-injected synthetic replay, load
tests, browser tests.

**Monitoring:** ✅ logs, Actuator, Micrometer, Prometheus/Grafana and alert rules (Compose), runbook. 👤 An outside
uptime monitor; ❌ central logs and error tracking.

**Proposed production targets:**

| Target | Status |
| --- | --- |
| 99.5% availability | ❌ nothing deployed |
| 95% of changes within 2 s | ✅ in the lab |
| 1,000 users and 5,000 aircraft | ✅ in the lab |
| Backups with a tested restore | 🟡 daily backups, 7 kept; restore tested locally |

## 6. Deployment

| Environment | Status |
| --- | --- |
| Local (Windows) | ✅ |
| Public demo | ❌ |
| Public beta | ❌ |
| Production | ❌ |
| Release path (build, tests, image, staging, approval, rollback) | 🟡 CI → automatic deploy → live smoke test → automatic rollback (D-021); no separate staging yet |

## 7. Infrastructure triggers

| Add | Status |
| --- | --- |
| PostgreSQL | ✅ added (history, airports) |
| Valkey, Kafka, more gateways, more ingestion instances | ⏸ not triggered |
| Database partitioning | ✅ designed in with the first history table |
| CDN, Kubernetes | ⏸ |

## 8. Roadmap phases

| Phase | Status | Left to do |
| --- | --- | --- |
| 0 Validate and design | 🟡 | 👤 coverage runs in the morning and late night; send provider emails; legal guidance (receivers, map boundaries); decide learning-only or commercial |
| 1 Basic tracking | ✅ | 👤 real-hardware map test |
| 2 Real-time streaming | ✅ | — |
| 3 Details and history | 🟡 | Public synthetic demo (needs the reviews) |
| 4 Performance | ✅ | Repeat tests on the real server |
| 5 Product features, second source | ✅ | Kafka evaluated: not needed (D-032) |
| 6 Production readiness and beta | 🟡 | ✅ CI/CD, monitoring, backups, runbook, self security review. 👤 signed data and map rights, legal and privacy review, independent security review |
| 7 Launch and operations | ❌ | After Phase 6 |
| 8 Growth | ❌ | After launch |

**Production launch checklist (HLD):**

| Item | Status |
| --- | --- |
| Written rights for display, caching, history, commercial use | ❌ 👤 |
| Legal review (user data, boundaries, sensitive aircraft, receivers) | ❌ 👤 |
| No synthetic or estimated value can be mistaken for live | ✅ reviewed, playback gap fixed (D-033) |
| Security review; secrets rotated | 🟡 self-review done (security-review.md); 👤 independent review |
| Load test at expected peak with spare capacity | 🟡 lab only |
| Alerts tested, owners and runbooks | 🟡 rules load and a runbook exists; 👤 name an owner, connect notifications |
| Backup restored; rollback rehearsed | ✅ restore tested, rollback rehearsed locally; 👤 repeat on the real server |
| Provider outage tested; attribution, terms, privacy notice published | 🟡 outage ✅; credits ✅; terms and privacy notice **drafts** in the About page (👤 legal review) |
| Monthly budget approved with spending alerts | ❌ 👤 |

## 9. Budget, risks and next five actions

| Item | Status |
| --- | --- |
| Scenario A (₹0 MVP) | ✅ no money spent |
| Risk: no affordable licence | 👤 enquiries drafted, not sent |
| Risk: weak coverage over India | ✅ measured (M-003); confirmed for Mumbai |
| Risk: free access or terms change | ✅ adapter design, synthetic mode |
| Risk: no schedule source | 🟡 routes from community data; schedules still none |
| Risk: receiver not permitted | ✅ design does not depend on it |
| Risk: scope too large | ✅ phased; infrastructure deferred |
| Action 1: Mumbai script at three times of day | 🟡 evening done; 👤 morning and late night |
| Action 2: usage questions to adsb.fi, OpenSky, JETNET | 🟡 drafted; 👤 send |
| Action 3: learning-only or commercial | ❌ 👤 |
| Action 4: Java 25, Node 26, Git | 🟡 Git ✅; Java 21 and Node 25 in use |
| Action 5: review and approve the design | 🟡 👤 |

## Built beyond the HLD

- Coverage comparison of free sources (adsb.fi, adsb.lol, OpenSky) across six Indian airports.
- Provider outreach emails with a comparison checklist.
- Airline, flight number and route lookup (community data, CC0).
- Airport status: holding, runway in use, arrivals, departures, go-arounds and live weather, plus a simulated
  Mumbai scenario to demonstrate it.

## What is left, in order (all need you)

1. 👤 **Decide learning-only or commercial.** It changes how much of the rest matters.
2. 👤 **Send the provider emails** (docs/outreach) and run the coverage script in the morning and late night. No
   public real data without written permission.
3. 👤 **Reviews before the site password comes off:** map boundary (Survey of India permission, legal check),
   privacy and data protection, sensitive-aircraft policy, an independent security check.
4. 👤 **Switch on what is built:** Neon, Google sign-in, e-mail (docs/deploy-render.md); an uptime monitor; GitHub
   secret scanning and Dependabot (docs/runbook.md, docs/security-review.md).
5. 👤 Run `?bench=5000` on a laptop and a phone; install Java 25 and Node 26.

Engineering that waits for a trigger (HLD section 7): Valkey or Kafka and several instances, map clustering above
about 20,000 aircraft, schedules and flight status (needs a licensed source), a staging environment (needs a second
server).
