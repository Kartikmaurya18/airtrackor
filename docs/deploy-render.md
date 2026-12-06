# Deploy on Render (free, no card)

The quickest way to put AeroTrack online: Render's free plan needs no payment card. The whole app runs in one
container (`deploy/render/Dockerfile`, blueprint `render.yaml`): live map with simulated traffic, aircraft details,
airline and route, airports and airport status, weather. Password protection stays on.

| | Render free | Oracle / Docker Compose (docs/deploy-oracle.md) |
|---|---|---|
| Card | not needed | needed for Oracle sign-up |
| Database | none | PostgreSQL + PostGIS |
| Airports, airport status | ✅ in memory | ✅ |
| Position history, playback | ✅ with a free Neon database (1 day) | ✅ (7 days) |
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
- **History:** playback needs the free Neon database (next section); without it, the Playback button says so.
- **Hours:** 750 free hours a month per workspace: enough for this one service running all month.

## Settings (service → Environment)

| Variable | Default | |
|---|---|---|
| `SITE_PASSWORD` | `on` | `off` makes the site public: only after the boundary and legal reviews (docs/map-boundaries.md) |
| `BASIC_AUTH_USER` / `BASIC_AUTH_HASH` | `aerotrack` / — | login |
| `AEROTRACK_PUBLIC_ORIGINS` | — | the site's exact address(es), comma-separated |
| `AEROTRACK_MAX_SESSIONS` | `100` | open map connections allowed |
| `AEROTRACK_GOOGLE_CLIENT_ID` / `AEROTRACK_GOOGLE_CLIENT_SECRET` | — | Google sign-in (needs the database) |

## Playback with Neon (free PostgreSQL, no card)

Playback replays recorded aircraft with a time slider (button **⏪ Playback**, top left). Recordings need a
database; Neon's free plan is enough: 1 GB storage, 100 compute-hours a month, and it sleeps after 5 minutes idle
(which happens whenever Render sleeps).

1. Sign up at <https://neon.com> (GitHub or Google; no card).
2. **Create project**: name `aerotrack`, region **AWS Asia Pacific (Singapore)** (next to Render's Singapore), the
   default Postgres version.
3. Project dashboard → **Connect**. Switch **Connection pooling off** (the host name must *not* contain
   `-pooler`; the database setup needs a direct connection). Note the host, database (`neondb`), user
   (`neondb_owner`) and password.
4. Optional, to save compute-hours: **Branches → main → compute → Edit**: maximum size 0.25 CU.
5. Render → service → **Environment** → add (replace `HOST` and the password):

   | Key | Value |
   |---|---|
   | `SPRING_PROFILES_ACTIVE` | `db,prod` |
   | `AEROTRACK_DB_URL` | `jdbc:postgresql://HOST/neondb?sslmode=require&reWriteBatchedInserts=true` |
   | `AEROTRACK_DB_USER` | `neondb_owner` |
   | `AEROTRACK_DB_PASSWORD` | the Neon password |
   | `AEROTRACK_HISTORY_RETENTION` | `1d` |
   | `AEROTRACK_HISTORY_SAMPLEINTERVAL` | `30s` |
   | `SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE` | `3` |

   → **Save, rebuild and deploy**. The tables, PostGIS and daily partitions are created automatically on start.

What gets recorded: one position per aircraft every 30 s (sooner on turns and climbs), about 15 rows a second
with the simulated traffic: roughly 250 MB per day recorded. With `1d` retention, at most about two days are kept
(whole days are deleted), which stays within the 1 GB. Recording happens only while Render is awake.

**Live mode and playback:** adsb.fi's terms do not allow storing its data, so in private live mode nothing new is
recorded; playback shows only earlier recordings (of simulated traffic) and says so. Real aircraft will be
recorded once a source that permits storage is used.

## Sign-in with Google

Accounts are optional (the map works without one) and need the Neon database (previous section). Users sign in
with Google; the site stores only their Google account ID, name and e-mail. Sessions are kept in the database, so
nobody is signed out when Render sleeps or redeploys.

1. Go to <https://console.cloud.google.com> and sign in. Top bar → project list → **New project** → name
   `AeroTrack` → **Create**, then select it.
2. Menu → **Google Auth Platform** (or *APIs & Services → OAuth consent screen*) → **Get started**:
   - App name `AeroTrack India`, your e-mail as support e-mail → **Next**
   - Audience: **External** → **Next**; contact e-mail → **Next**; agree → **Create**.
3. **Audience** → **Test users** → **Add users**: your own Gmail address (and anyone else who should try it).
   While the app is in *Testing*, only these users (up to 100) can sign in. The app asks only for name, e-mail and
   account ID (the basic `openid`, `email`, `profile` scopes), so **Publish app** later needs no Google review.
4. **Clients** → **Create client** → type **Web application**, name `AeroTrack Render`:
   - Authorised JavaScript origins: `https://aerotrack-xv23.onrender.com`
   - Authorised redirect URIs: `https://aerotrack-xv23.onrender.com/api/v1/auth/oauth2/code/google`
   - **Create**, then copy the **Client ID** and **Client secret**.
5. Render → service → **Environment** → add `AEROTRACK_GOOGLE_CLIENT_ID` and `AEROTRACK_GOOGLE_CLIENT_SECRET` →
   **Save, rebuild and deploy**.

A **Sign in with Google** button then appears under the title. Account menu: sign out, delete account (deletes the
account and its sessions at once). If you use another address (own domain), add it to both lists in step 4.

## E-mail alerts

Alerts always show inside the app. This optional step also lets people turn on **e-mail alerts** (a switch in the
Alerts panel, off until they choose it). It needs an SMTP server to send through. Two free ways, no card:

**Option A: Gmail (simplest, for you and a few friends).** Turn on 2-step verification for the Gmail account, then
create an *app password* (Google Account, Security, 2-Step Verification, App passwords). Use these settings:

| Render environment variable | Value |
| --- | --- |
| `SPRING_MAIL_HOST` | `smtp.gmail.com` |
| `SPRING_MAIL_PORT` | `587` |
| `SPRING_MAIL_USERNAME` | the Gmail address |
| `SPRING_MAIL_PASSWORD` | the app password (not your normal password) |
| `SPRING_MAIL_PROPERTIES_MAIL_SMTP_AUTH` | `true` |
| `SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE` | `true` |
| `AEROTRACK_MAIL_FROM` | the same Gmail address |

**Option B: Brevo (free: 300 e-mails a day, for a public launch).** Sign up at brevo.com, add and verify your sender
address (Senders), then open SMTP & API and create an SMTP key. Host `smtp-relay.brevo.com`, port `587`, the
username shown on that page and the SMTP key as password. For good delivery to inboxes (not spam) send from an
address on your own domain, with the SPF and DKIM records Brevo shows you; a free Gmail sender works for testing
but is often filtered.

Both options also need these two values:

| Render environment variable | Value |
| --- | --- |
| `AEROTRACK_PUBLIC_URL` | the site address, e.g. `https://aerotrack-xv23.onrender.com` (used for links in e-mails) |
| `AEROTRACK_MAIL_SECRET` | a long random secret that signs the unsubscribe links. Make one with `node -e "console.log(require('crypto').randomBytes(32).toString('hex'))"` and keep it private |

Save and let Render redeploy. The server refuses to start if the SMTP host is set but the sender, an `https://`
site address or a secret of 32+ characters is missing, so a half-set-up mail can never go live. To check it: open
the Alerts panel, tick **Also e-mail me my alerts**, create an alert, and wait for it to fire.

Good to know: every e-mail has an unsubscribe link (also the one-click header mail apps show). At most 20 e-mails
per account per day are sent; alerts beyond that still show in the app. While the site password is on, the
unsubscribe link asks for the site password first, as everything else does. Accounts only get e-mail at the address
Google has verified.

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

**Several cities:** instead of one centre, set `AEROTRACK_ADSBFI_REGIONS` to `india-metros` (Delhi, Mumbai,
Bengaluru, Chennai, Kolkata, 250 nm each) or your own list, `Name:lat:lon:distNm;Name:lat:lon:distNm` (at most 8).
Circles are asked one after another to respect adsb.fi's 1 request per second, so each cycle takes a few seconds
longer (decision D-039). `AEROTRACK_ADSBFI_LAT`, `LON` and `DISTNM` are then ignored.

**Optional second source:** also set `AEROTRACK_ADSBLOL_ENABLED=true` to fill gaps in adsb.fi's coverage with
adsb.lol (data under the ODbL). It is asked only every 3 minutes (daily limit), so an aircraft seen only there
appears briefly and fades. The same private, non-commercial rules apply.

**Optional third source:** set `AEROTRACK_OPENSKY_ENABLED=true` to fill what adsb.fi and adsb.lol miss with the OpenSky
Network (decision D-040). Without an account it is asked every 10 minutes by default; the app refuses an interval
that would use more than 90% of the daily credits (about 8 minutes for a 250 nm circle). With a free OpenSky account
(create an API client there, then set `AEROTRACK_OPENSKY_CLIENT_ID` and `AEROTRACK_OPENSKY_CLIENT_SECRET`) the budget is
about ten times larger. With `india-metros` every city circle costs credits, so the shortest interval is about 4 minutes signed in (set `AEROTRACK_OPENSKY_POLL_INTERVAL=4m`) and 40 minutes anonymous; for one circle it is about 1 minute. OpenSky's data is for research and
non-commercial use; credit it and keep it private.

## Test the image locally (as Render runs it)

```
docker build -f deploy/render/Dockerfile -t aerotrack-render .
docker run --rm --memory=512m --cpus=0.1 -p 10010:10000 -e SITE_PASSWORD=off -e AEROTRACK_PUBLIC_ORIGINS=http://localhost:10010 aerotrack-render
```
Open http://localhost:10010 after about 2 minutes.
