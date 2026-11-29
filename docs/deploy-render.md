# Deploy on Render (free, no card)

The quickest way to put AeroTrack online: Render's free plan needs no payment card. The whole app runs in one
container (`deploy/render/Dockerfile`, blueprint `render.yaml`): live map with simulated traffic, aircraft details,
airline and route, airports and airport status, weather. Password protection stays on.

| | Render free | Oracle / Docker Compose (docs/deploy-oracle.md) |
|---|---|---|
| Card | not needed | needed for Oracle sign-up |
| Database | none | PostgreSQL + PostGIS |
| Airports, airport status | ✅ in memory | ✅ |
| Position history, playback | ❌ | ✅ (7 days) |
| Always on | sleeps after 15 min without visitors | ✅ |
| Resources | 512 MB, 0.1 CPU | up to 4 CPUs, 24 GB (Ampere free) |

## Steps (about 15 minutes)

1. **Create an account** at <https://render.com>: *Get Started* → sign up with GitHub. No card is asked for.
2. **Choose a password** for the site and make its hash (on your PC, with Docker Desktop running):
   ```
   docker run --rm caddy:2-alpine caddy hash-password --plaintext "your-password"
   ```
   Copy the output (starts with `$2a$`).
3. In the Render dashboard: **New → Blueprint** → connect GitHub and pick the **airtrackor** repository. Render
   reads `render.yaml` and shows one service, **aerotrack** (free, Singapore). It asks for two values:
   - `BASIC_AUTH_HASH`: the hash from step 2.
   - `AEROTRACK_PUBLIC_ORIGINS`: `https://aerotrack.onrender.com` (if Render gives the service a different address,
     correct it in step 5).
4. **Apply**. The first build takes about 10 minutes. Then the app starts: about 2 minutes until the map works, about
   2 more until airports appear (the free plan has a tenth of a CPU).
5. Open the address shown at the top of the service page (`https://….onrender.com`). Log in as **aerotrack** with
   your password. If the map loads but no aircraft move, the address differs from `AEROTRACK_PUBLIC_ORIGINS`:
   service → **Environment** → fix it → **Save, rebuild and deploy**.

After that, every push to `main` redeploys automatically once GitHub CI has passed.

## What to expect on the free plan

- **Sleep:** with nobody on the site for 15 minutes, Render stops it. The next visitor waits for it to wake (about a
  minute) plus our startup (about 2 minutes). An open map tab keeps it awake.
- **Restarts:** Render may restart free services at any time; open maps reconnect by themselves.
- **No history:** playback and aircraft history answer "not enabled" until a database server is used.
- **Hours:** 750 free hours a month per workspace: enough for this one service running all month.

## Settings (service → Environment)

| Variable | Default | |
|---|---|---|
| `SITE_PASSWORD` | `on` | `off` makes the site public: only after the boundary and legal reviews (docs/map-boundaries.md) |
| `BASIC_AUTH_USER` / `BASIC_AUTH_HASH` | `aerotrack` / — | login |
| `AEROTRACK_PUBLIC_ORIGINS` | — | the site's exact address(es), comma-separated |
| `AEROTRACK_MAX_SESSIONS` | `100` | open map connections allowed |

## Private live mode (real aircraft, only you)

Shows real aircraft from adsb.fi instead of simulated ones. adsb.fi's data is for **personal, non-commercial use
only**, so this works only while the whole site is behind the password. If `SITE_PASSWORD` is ever set to `off`, the
server switches back to simulated traffic by itself (decision D-024). Don't share the login.

Service → **Environment** → add:

| Variable | Value |
|---|---|
| `AEROTRACK_SOURCE` | `adsbfi` |
| `AEROTRACK_PRIVATE_LIVE` | `true` |
| `AEROTRACK_ADSBFI_LAT` / `AEROTRACK_ADSBFI_LON` | centre: Delhi `28.5665` / `77.1031`; Mumbai `19.0896` / `72.8656` |
| `AEROTRACK_ADSBFI_DISTNM` | radius in nautical miles, at most `250` |

→ **Save, rebuild and deploy**. Back to simulated traffic: set `AEROTRACK_SOURCE` to `synthetic`.

In this mode: aircraft appear only within the circle; coverage depends on volunteers' receivers (Delhi good, Mumbai
patchy); live data is never stored. The simulated Mumbai airport scenario is off, so airport status shows real
traffic only.

India's boundary from Survey of India (`SOI_BOUNDARY`) is not available on Render: the file is never in Git and
Render builds from Git. Use a server deployment for it once permission is granted.

## Test the image locally (as Render runs it)

```
docker build -f deploy/render/Dockerfile -t aerotrack-render .
docker run --rm --memory=512m --cpus=0.1 -p 10010:10000 -e SITE_PASSWORD=off -e AEROTRACK_PUBLIC_ORIGINS=http://localhost:10010 aerotrack-render
```
Open http://localhost:10010 after about 2 minutes.
