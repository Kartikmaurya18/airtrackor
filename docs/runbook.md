# Runbook

What to do when something goes wrong, and the routine jobs. For setup see [deploy-render.md](deploy-render.md) and
[deployment.md](deployment.md).

## Is it working?

| Check | How |
| --- | --- |
| Site and feed | `GET /api/v1/health`: `app` is `UP`, `feed.status` is `OK`. Stays open when the site password is on |
| Live updates | The map shows "Connected (websocket)" and a data age of a few seconds |
| Logs | Render: service → Logs. Compose: `docker compose -f docker-compose.prod.yml logs -f backend web` |
| Metrics (Compose only) | Grafana at `127.0.0.1:3000`, Prometheus alerts at `127.0.0.1:9090/alerts` |

## Monitoring

**Docker Compose server:**

```
# set GRAFANA_ADMIN_PASSWORD in .env first
docker compose -f docker-compose.prod.yml -f docker-compose.monitoring.yml up -d
```

Prometheus and Grafana listen on the server itself only. From your computer use a tunnel:
`ssh -L 3000:127.0.0.1:3000 -L 9090:127.0.0.1:9090 user@server`. The dashboard is "AeroTrack India"; alert rules
are in `deploy/monitoring/alerts.yml`.

**Render free plan:** there is no room for Prometheus. Use the **Monitor** button in the app (live numbers for the last
10 minutes, D-035), Render's own metrics and logs, plus an outside uptime monitor (below). Note that a monitor calling every few minutes also stops the free service from sleeping.

### Getting notified

Prometheus shows alerts but does not send messages by itself. Simplest option: a free uptime monitor (for example
UptimeRobot or Better Stack) that requests `https://<your-site>/api/v1/health` every 5 minutes, expects the text
`"status":"OK"` and e-mails you when it fails. For messages from the Prometheus rules, add an Alertmanager.

## When an alert fires

### Backend down
1. Look at the logs for the last start: a configuration error stops the server on purpose (`ProductionGuard`
   names the setting that is wrong).
2. Render: check the deploy in the dashboard; **Rollback** to the last good deploy. Compose: `docker compose ps`,
   then `docker compose -f docker-compose.prod.yml up -d`.
3. Out of memory (exit code 137): see "Memory high".

### Feed delayed
1. Simulated source: the ingestion thread has stopped; restart the backend.
2. Live source (private mode only): check `feed.lastError` in `/api/v1/health`. HTTP 429 means we were too fast;
   the adapter backs off by itself. Do not lower the poll interval below the provider's limit.
3. The app must keep saying that data is delayed. Never switch to simulated data without the "simulated" label.

### Database down or full
The live map keeps working; history, accounts and airports pause, and history gaps are recorded.
- Neon free: check storage and compute hours in the Neon console. If storage is near 1 GB, lower
  `AEROTRACK_HISTORY_RETENTION` (e.g. `1d`). If compute hours are used up, history stops until the month ends.
- Compose: `docker compose logs db`; check disk space with `df -h`.

### Server errors
Read the backend log around the time of the first error. If it started with a deploy, roll back first and
investigate afterwards.

### Abuse or heavy traffic
Rate limits already apply (per address: 300 requests a minute; per account: 60 changes a minute; 10 live
connections per address). To tighten: `AEROTRACK_RATE_LIMIT_PER_MINUTE`, `AEROTRACK_MAX_SESSIONS`,
`AEROTRACK_MAX_USERS`. To close the site to the public at once: set `SITE_PASSWORD=on` with `BASIC_AUTH_HASH`.

### E-mail alerts failing
Check `Alert e-mail not sent` in the log. Usual causes: wrong app password or SMTP key, the sender not verified,
the provider's daily limit. Alerts still appear in the app. To switch e-mail off completely, remove
`SPRING_MAIL_HOST` and redeploy.

### Memory high
Render free has 512 MB. Lower `AEROTRACK_MAX_SESSIONS`; if it keeps happening, move to a larger instance.

## Rollback

- **Render:** service → Events or Deploys → pick the last good one → **Rollback**. Turn auto-deploy off until the
  cause is fixed, otherwise the next push redeploys the bad version.
- **Compose server:** `deploy/update.sh` rolls back by itself when the new version fails its health check. By
  hand: `git checkout <last good commit>` and `docker compose -f docker-compose.prod.yml up -d --build`.
- **Database:** migrations only add things, so an older app runs against a newer database. Never edit an applied
  migration file.
- **Rehearsed 4 December 2026** on a separate copy of the Compose stack: the current version with data, back to
  the Week 7 version (healthy in 70 s, data intact; Flyway warns that the database is newer and carries on), then
  forward again. Not rehearsed on Render or a real server.

## Backup and restore

**Compose server:** the `backup` service writes a daily dump to `./backups` (7 kept). Copy them off the server.

**Neon (Render):** Neon keeps a short restore window itself. For your own copies:

```
DATABASE_URL='<Neon direct connection string>' BACKUP_PASSPHRASE='<long secret>' bash scripts/backup-db.sh
DATABASE_URL='<empty database>' BACKUP_PASSPHRASE='<same>' bash scripts/restore-db.sh backups/<file>.dump.enc
```

Backups are encrypted and contain personal data (names, e-mail addresses). Keep the passphrase in a password
manager; without it a backup is useless. Delete copies older than you need.

A daily GitHub job (`.github/workflows/backup-database.yml`) does the same, **only if the repository is private**
(files from public repositories can be downloaded by others) and the secrets `NEON_DATABASE_URL` and
`BACKUP_PASSPHRASE` are set.

Test a restore every few months; an untested backup is not a backup.

## Secrets: where they are and how to change them

| Secret | Where | Changing it |
| --- | --- | --- |
| Site password (`BASIC_AUTH_HASH`) | Render / `.env` | Make a new hash, redeploy |
| Database password | Neon / `.env` | Reset in Neon, update `AEROTRACK_DB_PASSWORD`, redeploy |
| Google client secret | Google Cloud, Render / `.env` | Add a new secret, update, redeploy, delete the old one |
| SMTP password | Gmail or Brevo, Render / `.env` | Revoke and create a new one |
| `AEROTRACK_MAIL_SECRET` | Render / `.env` | Changing it breaks the unsubscribe links in e-mails already sent: change only if leaked |
| `BACKUP_PASSPHRASE` | GitHub secrets, your password manager | Old backups still need the old passphrase |

Never put any of these in the repository (it is public) or paste them into chats or screenshots.

## Personal data requests

- **Delete my account:** the user can do it in the account menu; it removes everything at once. By hand:
  `DELETE FROM app_user WHERE email = '...';` (saved items go with it), then delete that user's sessions.
- Old backups still contain the data until they are deleted (7 days on a Compose server, 14 days for the GitHub
  job). Say so if asked.

## After an incident

Write down: when it started and ended, what users saw, the cause, what fixed it, and one change that would have
prevented or shortened it.
