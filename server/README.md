# LinxLogger home server

Self-hosted [Nightscout](https://nightscout.github.io/) in Docker, **one site per user**, for LinxLogger to upload readings to. Runs on any Docker host on the home network (first a notebook with Docker Desktop, later a Synology NAS).

- One MongoDB 4.4 container (not reachable from outside the Docker network) and one Nightscout 15.0.9 container per user, each on its own port with its own database, API secret and title.
- Plain HTTP on the home network; **nobody can read the data without the user's API secret.**
- Display in **mmol/L**. Uploads are always mg/dL (Nightscout's storage unit).
- **Range 3.9–10.0 mmol/L** (very low < 3.0, very high > 13.9) — the international consensus, same as the app. Used by the chart lines and the reports: ☰ → **Reports** → *Distribution* shows time in range / above / below (TIR, TAR, TBR).
- **Silent:** every Nightscout alarm and sound is off (glucose, stale-data, predictive, announcement and error-code alarms; the plugins that could still alarm are disabled). The Linx app stays the alarm source.

## Start

```sh
cd server
cp .env.example .env          # then edit: names, ports, secrets (≥ 12 characters, e.g. `openssl rand -hex 12`)
docker compose up -d          # start / apply changes
docker compose ps             # status
docker compose logs -f nightscout-user1
docker compose down           # stop — data stays in the "linxlogger_mongo-data" volume
```

`.env` is git-ignored — never commit it. Quote names with spaces (`USER1_NAME="Jane Doe"`).

## Open a user's site

- On the same computer: `http://localhost:1337` (user 1), `http://localhost:1338` (user 2).
- From the phone or another device on the Wi-Fi: `http://<computer's IP>:1337`. On a Mac: `ipconfig getifaddr en0`.
  The IP can change — reserve it in the router (DHCP reservation).
- The site shows nothing until you log in: menu (☰) → **Authenticate** → enter the user's API secret (the plaintext from `.env`).

## Test it (no app needed)

```sh
./smoke-test.sh                # against localhost
./smoke-test.sh 192.168.1.20   # against another host / via the network
```
For every user: status (version, mmol/L, title), data refused without the secret, upload 3 readings, read them back, the same upload again (no duplicates), a wrong secret refused; then that no user sees another user's readings, and clean-up. Prints `ALL PASSED` or `FAILED` (exit code 1).

Something to look at:
```sh
./seed.sh 1 2          # 2 days of synthetic readings for user 1 (tagged "LinxLogger · seed")
./seed.sh 1 --delete   # remove them
```

## Add a user

1. In `docker-compose.yml` copy the `nightscout-user2` block as `nightscout-user3`: port `${USER3_PORT:-1339}:1337`, database `ns_user3`, `USER3_*` variables.
2. Add `USER3_NAME`, `USER3_PORT`, `USER3_API_SECRET` to `.env`.
3. `docker compose up -d`, then `./smoke-test.sh`.

## What the app sends (M10b)

`POST /api/v1/entries` with header `API-SECRET: <SHA-1 hex of the secret>` and a JSON array of
`{"type":"sgv","sgv":92,"date":<epoch ms>,"dateString":"…","direction":"Flat","device":"LinxLogger · <user name>"}`.
Nightscout de-duplicates on `date` + `type`, so re-sending is safe.

## Data

All users' data is in the Docker volume `linxlogger_mongo-data` (one database per user: `ns_user1`, `ns_user2`, …).
Backup: `docker compose exec mongo mongodump --archive --gzip > backup.gz`
Restore: `docker compose exec -T mongo mongorestore --archive --gzip < backup.gz` (also how the data moves to the NAS, M12).
