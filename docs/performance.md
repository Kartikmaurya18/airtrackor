# Performance report (Phase 4)

Measured 29 Nov 2026 on the development PC (12 logical CPUs, 8 GB RAM, Windows 11, Java 21). The load generator
(`scripts/loadtest-ws.mjs`, Node, 6 worker threads) ran **on the same PC** as the backend, so CPU figures include
competition from it. Synthetic data only. These are measurements of this build on this machine, not capacity
promises; repeat on the target server before relying on them.

## Setup

- Backend: `--aerotrack.synthetic.aircraft-count=5000 --aerotrack.synthetic.center-lat=21 --aerotrack.synthetic.center-lon=79 --aerotrack.synthetic.radius-nm=900 --aerotrack.realtime.max-sessions=2000`
  (5,000 aircraft spread over India, each updated every second).
- Clients: 70% city view (1.5°, zoom 9), 20% regional (6°, zoom 6), 10% country (25°, zoom 4.2); 20% pan every 30 s.
- "Payload" is WebSocket payload before compression. Browsers negotiate permessage-deflate with Tomcat, which
  cuts protocol v2 traffic by a further **3.3×** (measured on a 4,232-aircraft snapshot: 89 → 27 bytes per aircraft).

## Before and after

| 1,000 clients, 5,000 aircraft | Before (protocol v1) | After (v2 + LOD + grid) | Change |
| --- | --- | --- | --- |
| Total payload | 76.2 MB/s (639 Mbit/s) | **5.1 MB/s (43 Mbit/s)** | **15× less** |
| Country-zoom client | 675 KB/s* | **33.5 KB/s** | 20× less |
| Regional client | 43.4 KB/s* | 5.6 KB/s | 8× less |
| City client | 2.6 KB/s* | 1.1 KB/s | 2.4× less |
| Backend CPU (avg) | 0.30 | **0.12** | 2.5× less |
| Delivered within 2 s of sending | 100% | 100% | |

\* In the "before" run the load generator could not read 76 MB/s; the server's per-client coalescing then sent
fewer, newest-state updates (0.41 per second instead of about 0.9). The true "before" demand is higher. At 100
clients, where nothing saturated, the country client needed **1,351 KB/s** before and **31.7 KB/s** after (43×).

| 100 clients, 5,000 aircraft | Before | After |
| --- | --- | --- |
| Total payload | 12.5 MB/s | **0.51 MB/s** (25× less) |

What changed (decision D-016):
1. **Protocol v2 compact encoding:** aircraft as arrays, epoch-ms times, 5-decimal coordinates, details via REST:
   about 380 → 89 bytes per aircraft.
2. **Level of detail:** below zoom 5, updates at most every 10 s; below zoom 7, every 3 s; newest state is kept.
3. **Grid index:** 1° cells in the state store (snapshots, nearby) and per batch for the fan-out.

## HLD 4.5 tests

| Test | Proposed pass mark | Result | Status |
| --- | --- | --- | --- |
| Backend: 5,000 position updates per second | Under 50 ms p95 per batch; stable memory | **28.8 ms p95** (13.6 ms p50); heap 100–500 MB | Pass |
| Live delivery: 100 then 1,000 clients | 95% within 2 s of backend receipt | 100% within 2 s of sending (p95 3–194 ms by tier) + up to 1 s batching + about 3 ms dispatch | Pass |
| Reconnect storm | Bounded memory; clients recover by snapshot | 1,000 clients in 2 s: 0 errors; snapshot p95 25 ms (city), 28 ms (regional), 139 ms (country) | Pass |
| Slow clients | Others unaffected | Designed for (per-client sender thread, newest-state coalescing, 10 s send timeout) and covered by unit tests; **not yet load-tested with deliberately stalled clients** | Open |
| Map: 5,000 moving aircraft in the browser | About 30 fps on target laptop and mid-range phone | `?bench=5000` works; **not yet measured on real hardware** (headless software rendering is not representative) | Open |
| Stress: 50,000 aircraft | Find the limit | Works with 300 clients, 100% within 2 s, 1.25 GB heap. **Ingest p95 208 ms** (single-threaded processing is the first limit) and a country-zoom client needs 318 KB/s | Limit found |

Change dispatch (drain + fan-out to 1,000 clients) measured **2.7 ms p50, 3.6 ms p95**.

## Phase 6 checks (4 December 2026, same Windows PC)

**Slow viewers** (`scripts/slowclient-test.mjs` next to `loadtest-ws.mjs`; 5,000 synthetic aircraft over India):
50 clients subscribed to a country-wide view and then stopped reading. The server closed all 50 after about 14 s
(10 s send timeout once the buffers filled). The 200 normal viewers saw no difference:

| 200 normal viewers | Without slow clients | With 50 stalled clients |
| --- | --- | --- |
| Delay p95, city / regional / country | 2 / 5 / 53 ms | 2 / 5 / 58 ms |
| Delivered within 2 s | 100% | 100% |
| Early closes of normal viewers | 0 | 0 |
| Backend heap after | 155 MB | 254 MB |

This closes the "slow clients" item that was open above.

**Through the web server** (Docker Compose production stack: Caddy, backend, database; default simulated traffic
around Mumbai): 450 viewers for 55 s: delay p95 58 to 71 ms, 100% within 2 s, no errors or early closes;
backend container about 640 MB. A short test on a shared PC, not a capacity limit.

## What to do next at larger scale

1. **Above roughly 20,000 aircraft:** parallelize ingestion (partition reports by ICAO24 across threads; the
   store is already concurrent) or move ingestion to its own instance (HLD section 7).
2. **Country view at 50,000 aircraft:** cluster or aggregate at low zoom instead of sending each aircraft.
3. **More than one instance:** ChangeDispatcher becomes the publisher to Valkey Pub/Sub; WebSocket gateways keep
   their own in-memory copy and serve snapshots locally (see the scaling notes in the decision log).
4. Re-measure on the real server with the load generator on a separate machine.

## How to repeat

```powershell
cd backend; java -jar target\aerotrack-backend-0.2.0-SNAPSHOT.jar --aerotrack.synthetic.aircraft-count=5000 `
  --aerotrack.synthetic.center-lat=21 --aerotrack.synthetic.center-lon=79 --aerotrack.synthetic.radius-nm=900 `
  --aerotrack.realtime.max-sessions=2000
node scripts/loadtest-ws.mjs --clients 1000 --duration 60 --workers 6 --ramp 15   # normal
node scripts/loadtest-ws.mjs --clients 1000 --duration 20 --workers 6 --ramp 2    # reconnect storm
```
