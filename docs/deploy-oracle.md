# Deploy on Oracle Cloud (Always Free)

Week 2 of the plan: AeroTrack on a free Oracle Cloud server, with HTTPS and a password, running simulated traffic.
Steps 1–4 are done by you in Oracle's console (they need your account); step 5 is one script.

**What you get for free:** an Ampere A1 (ARM) virtual machine with up to 4 CPU cores and 24 GB memory, and up to
200 GB of disk, in your "home region". AeroTrack's images are built for ARM (checked on 29 Nov 2026).

## 1. Create the account

1. Sign up at oracle.com/cloud/free. A card is needed for identity checks; Always Free resources are not charged.
2. **Choose the home region carefully: India West (Mumbai) or India South (Hyderabad).** It cannot be changed
   later, and free servers can only be created in the home region.

## 2. Create an SSH key (on your Windows PC)

```powershell
ssh-keygen -t ed25519 -f $HOME\.ssh\aerotrack
type $HOME\.ssh\aerotrack.pub      # copy this line for step 3
```

## 3. Create the server

Console → **Compute → Instances → Create instance**:

| Setting | Value |
| --- | --- |
| Name | `aerotrack` |
| Image | **Canonical Ubuntu 24.04** |
| Shape | **VM.Standard.A1.Flex** (Ampere): **2 OCPU, 12 GB** memory (plenty; the free limit is 4 / 24) |
| Networking | Create a new virtual cloud network and public subnet; **assign a public IPv4 address** |
| SSH keys | Paste the public key from step 2 |
| Boot volume | 50 GB |

If Oracle says **"Out of capacity"**, try another availability domain, try again later in the day, or use 1 OCPU /
6 GB. This is common for the free ARM shape.

Write down the **public IP address** shown on the instance page.

## 4. Open web ports in Oracle's network

Instance page → subnet → **Security List** → **Add ingress rules**:

| Source CIDR | Protocol | Destination port |
| --- | --- | --- |
| `0.0.0.0/0` | TCP | 80 |
| `0.0.0.0/0` | TCP | 443 |
| `0.0.0.0/0` | UDP | 443 (optional, HTTP/3) |

(Port 22 for SSH is already open. The server's own firewall is opened by the setup script.)

## 5. Run the setup script

```powershell
ssh -i $HOME\.ssh\aerotrack ubuntu@<public-ip>
```

On the server:

```bash
curl -fsSL https://raw.githubusercontent.com/Kartikmaurya18/airtrackor/main/deploy/server-setup.sh -o setup.sh
less setup.sh        # read it first
bash setup.sh
```

It updates Ubuntu, turns on automatic security updates, opens ports 80/443, adds swap, installs Docker, downloads
AeroTrack, creates `.env` (random database password, HTTPS address, **site password printed once: write it
down**) and starts everything. The first build takes about 5–10 minutes.

When it finishes, open **`https://<ip-with-dashes>.sslip.io`** (for example `https://140-238-1-2.sslip.io`).
sslip.io is a free service that turns an IP address into a name, so Caddy can get a real HTTPS certificate. A
proper domain can replace it later (see "Use your own domain").

## 6. Check it

From your PC:

```powershell
cd frontend
$env:AEROTRACK_URL="https://<ip-with-dashes>.sslip.io"; $env:AEROTRACK_PASSWORD="<site password>"
npx playwright test e2e/prod-smoke.spec.js
```

## 7. Monitoring (free)

Create a free uptime monitor (for example UptimeRobot) for `https://<site>/api/v1/health`: it is reachable
without the password, and you get an email if the site goes down.

## Daily operation

| Task | Command (on the server) |
| --- | --- |
| Update to the latest code | `bash ~/airtrackor/deploy/update.sh` |
| Roll back to a version | `bash ~/airtrackor/deploy/update.sh <commit>` |
| Status | `cd ~/airtrackor && sudo docker compose -f docker-compose.prod.yml ps` |
| Logs | `sudo docker compose -f docker-compose.prod.yml logs -f backend` |
| Copy backups to your PC | `scp -i $HOME\.ssh\aerotrack ubuntu@<ip>:airtrackor/backups/*.dump .` (run on your PC) |
| Disk space | `df -h /` |

More detail (settings, restore, troubleshooting): [deployment.md](deployment.md).

## Automatic deploys (after the server works)

Every push to `main` that passes CI can be deployed automatically: GitHub deploys that exact commit, runs the
browser smoke test against the live site, and rolls back to the previous version if anything fails
(`.github/workflows/deploy.yml`). Until the secrets below exist, the workflow just reports "Deploy skipped".

1. On your PC, create a key pair used **only** for deploys:
   ```powershell
   ssh-keygen -t ed25519 -N '""' -f $HOME\.ssh\aerotrack-deploy
   type $HOME\.ssh\aerotrack-deploy.pub
   ```
2. On the server, add that public key on a new line in `~/.ssh/authorized_keys`.
3. On your PC: `ssh-keyscan <public-ip>` and copy the output.
4. On GitHub: repository **Settings → Secrets and variables → Actions → New repository secret**:

   | Secret | Value |
   | --- | --- |
   | `DEPLOY_HOST` | the server's public IP |
   | `DEPLOY_USER` | `ubuntu` |
   | `DEPLOY_SSH_KEY` | contents of `$HOME\.ssh\aerotrack-deploy` (the private key) |
   | `DEPLOY_KNOWN_HOSTS` | output of step 3 |
   | `SITE_URL` | `https://<ip-with-dashes>.sslip.io` |
   | `SITE_PASSWORD` | the site password (while `SITE_PASSWORD=on`) |

5. Test it: GitHub → **Actions → Deploy → Run workflow**.

## Use your own domain later

Point the domain's DNS A record at the server's IP, then on the server edit `~/airtrackor/.env`:

```
SITE_ADDRESS=aerotrack.example.in
AEROTRACK_PUBLIC_ORIGINS=https://aerotrack.example.in
```

and run `bash ~/airtrackor/deploy/update.sh`.

## Making the site public (Week 3)

After Survey of India's written permission and the legal review (docs/map-boundaries.md), set in `.env`:

```
SOI_BOUNDARY=on       # draw India's official boundary from Survey of India data
SITE_PASSWORD=off     # public
```

and run `bash ~/airtrackor/deploy/update.sh`.

## Things to know about Oracle's free tier

- **Idle servers can be reclaimed.** Oracle may reclaim Always Free instances that stay mostly idle (very low CPU,
  network and memory use) for a week. AeroTrack keeps working constantly, which helps, but the safest option is to
  upgrade the account to "Pay As You Go": Always Free resources stay free, and idle reclamation no longer applies.
  If you do, **set a budget alert** (for example ₹100) so nothing paid is created by mistake.
- Check Oracle's current Always Free terms; they change from time to time.
- The server is reachable only through ports 22, 80 and 443. Keep the SSH key safe; password login is off by default.
