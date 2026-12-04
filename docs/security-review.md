# Security review (3 December 2026)

A self-review of the code and configuration by the developer's AI assistant. **It is not an independent security
audit**; have one done before handling many users or payments.

## Checked

| Area | Finding |
| --- | --- |
| Secrets in the repository | The full Git history was searched for API keys, passwords, private keys, database dumps and boundary data: none found. The repository is public |
| Dependencies | `npm audit`: 0 known vulnerabilities. Java dependencies come from the Spring Boot bill of materials; no vulnerability scanner has been run on them |
| Sign-in | Google OpenID Connect only; no passwords stored; session ID changed at sign-in; cookie HttpOnly, SameSite=Lax, Secure on servers; test login refused on servers |
| CSRF | Required on every state-changing request; the only exception is the signed one-click unsubscribe |
| Access to other users' data | Every query for filters, watchlist, alerts and events is scoped to the signed-in account; tests check another user gets 404 |
| Input | Server-side validation with length and range limits; SQL uses parameters; e-mail subjects have no line breaks |
| Abuse | Per-address and per-account rate limits, caps on saved items and on accounts, WebSocket limits, 64 KB request bodies |
| Web headers | HSTS, CSP without third-party scripts, no framing, nosniff, referrer policy |
| Exposure | The web server routes only `/api` and `/ws`; `/actuator` (health and metrics) is not reachable from outside |
| Live data | A server refuses to start with a live source unless private mode and the site password are on; live data is never stored |

## Fixed during this review

- One signed-in account could write without its own limit: added a per-account limit.
- Nothing capped the number of accounts on a 1 GB free database: added `AEROTRACK_MAX_USERS` (2000).
- Request bodies up to megabytes were accepted: limited to 64 KB at the web server.
- A backup job on a public repository would have published encrypted user data: the job now refuses to run there.

## Accepted for now (revisit before a public launch)

- Rate limits, alert checks and sessions assume **one server instance**.
- The account cap can be passed by a few if many sign up in the same instant.
- Anyone with a Google account can sign up once the Google app is published (in "Testing" mode only listed users).
- The unsubscribe link changes a setting with a GET request, as mail clients expect; the worst case is that e-mail
  alerts are switched off.
- CSP allows inline styles (the map library needs them).
- The Render free plan has no firewall or DDoS controls beyond Render's own.

## Automatic checks added (4 December 2026)

CodeQL code scanning (`.github/workflows/codeql.yml`: every push to main and weekly) and Dependabot updates
(`.github/dependabot.yml`). Their findings are under the repository's Security and Pull requests tabs and still
need someone to read them.

## Needs you

- A legal and privacy review (India's DPDP Act: notice, consent, deletion, grievance contact).
- A policy for military and sensitive aircraft before showing real data.
- Turn on GitHub secret scanning and Dependabot alerts (repository Settings → Code security; free for public
  repositories), and look at the CodeQL results there.
- Decide whether the repository should stay public.
