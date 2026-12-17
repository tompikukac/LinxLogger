# Server project (InfluxDB + Grafana)

Moved from CLAUDE.md on 2026-12-11. NAS deploy steps: M12b in [milestones.md](milestones.md); Tailscale: M13. Section names such as "Protocol Reference", "Development workflow" or "Conventions" refer to CLAUDE.md.

(Merged 2026-12-05 from the user's server plan; **option A** 2026-12-05 — the app writes **directly to InfluxDB**; **2026-12-07: Nightscout and MongoDB removed entirely**, InfluxDB + Grafana are the only server. App milestones stay below.)

## Goal
Glucose data in the user's **existing InfluxDB 2.8 + Grafana 10.0.3** on the Synology NAS, reusing that stack as much as possible — **no new containers on the NAS**. **Fully reproducible:** one `setup.sh` restores the whole server configuration from scratch after a disaster.

## Decision (2026-12-05)
- **Option A chosen:** InfluxDB is the upload target. (Keeping Nightscout as a second target was the plan until 2026-12-07, when the user removed it — no "server type" choice in Settings.)
- **Why not Nightscout + MongoDB as the main path:** Nightscout can only store in MongoDB (mandatory), and there is no standard way to get its data into InfluxDB — it needed a copy job (Telegraf or a Flux task) and 2 new images (MongoDB + one Nightscout per user). Grafana reading Nightscout directly (Infinity plugin) can't aggregate (90-day TIR = ~130 k readings per refresh) and wouldn't use InfluxDB. The user only needs Grafana; Nightscout's site and follower apps are not needed now.
- **Given up:** Nightscout website/reports, follower apps (xDrip+, Nightguard, GlucoDataHandler), treatments.

## Infrastructure
- **Existing on the NAS:** InfluxDB 2.8, Grafana 10.0.3 with a provisioning folder structure, all in Docker. **Nothing new to run** — only a bucket, tokens, a datasource and a dashboard.
- **Networking:** Tailscale for remote access — the phone is behind double NAT (mobile network / CGNAT), so no port forwarding is possible; Tailscale's NAT traversal (relay as fallback) handles it.
- **Data flow:** LinxLogger app → `POST /api/v2/write` (line protocol) → InfluxDB bucket → Grafana (Flux datasource).
- **Notes (2026-12-17):** the app also writes measurement `note` into the same bucket (no InfluxDB change needed — schemaless, same write token): `note,user=U,id=N text="…",deleted=false,category="<key or empty>",bg_mgdl=<meter mg/dL, 0 = none> <ms>` (category and bg_mgdl always written since 2026-12-17; older notes lack them); deletions and moves add `deleted=true` tombstones at the old time. Grafana (2026-12-17): a **Notes** annotation on the glucose graph (mauve dashed line, hover = text) a **notes strip** right under the graph (each note's category and text — "Meal · Pizza" — in a mauve box from its time until the next note, at most 3 h, only notes in the time range, same time axis as the graph) and a **Notes** table under that (newest first, glucose of the same minute, line breaks as " / ", deleted/moved-away points hidden). `server/dev/fake-data.sh` writes one test note a day for `dummy` (one moved, one deleted).
- **InfluxDB is the source of truth** ⇒ it needs a real backup (see Disaster recovery).
- **Local testing:** `server/influx/docker-compose.local.yml` runs `influxdb:2.8` + `grafana/grafana:10.0.3` on the notebook (the user's exact versions) with the **same provisioning folder layout** as the NAS, so `setup.sh` and the dashboard are tested against identical software.

## Server milestones (user's MS1–MS5 → roadmap IDs)
| User's plan | Roadmap | Status |
|---|---|---|
| MS1 — docker-compose with env-file config | **M12a** local InfluxDB/Grafana compose (the M10a Nightscout compose was removed 2026-12-07) | ✅ 2026-12-07 |
| MS2 — `setup.sh`: Grafana datasource yaml, InfluxDB bucket (+ tokens, dashboard) | **M12a** | ✅ 2026-12-07 |
| MS3 — Local test: POST to the server, data in InfluxDB + Grafana | **M12a** | ✅ 2026-12-07 phone → InfluxDB, dashboard, catch-up after an outage, wrong token |
| MS4 — Deploy to Synology, same `setup.sh` with Synology paths | **M12b** | planned |
| MS5 — Tailscale access verified from the Android phone | **M13** | planned |

## File structure
```
server/influx/                       # M12a — the only server (InfluxDB + Grafana)
├── docker-compose.local.yml         # local test only: influxdb:2.8 + grafana:10.0.3 (the NAS uses its existing ones)
├── .env.example                     # committed template (URLs, org, bucket, admin token, users, Grafana paths, TIMEZONE)
├── .env                             # git-ignored (**/.env): admin token/passwords + tokens written back by setup.sh
├── .gitignore                       # run/ (generated provisioning, holds the read token), backups/
├── setup.sh                         # idempotent: checks, bucket, tokens (kept / replaced), provisioning files, Grafana reload, smoke test
├── smoke-test.sh                    # write like the app → read back (read token) → no duplicate → wrong/read token refused → delete
├── update.sh                        # git pull + setup.sh --grafana-only (dashboard/datasource only, asks only the Grafana password)
├── count.sh                         # readings per user: count, first/last, minutes since the last (read token)
├── backup.sh                        # influx backup (CLI in the container) → backups/<time>/
├── grafana/templates/               # datasource.yaml.tmpl (Flux, read token), dashboards.yaml.tmpl (provider)
├── grafana/dashboards/linxlogger.json   # generated — edit grafana/make_dashboard.py, not the JSON
├── grafana/make_dashboard.py        # dashboard generator (colours/bands/formulas as in the app)
├── grafana/screenshot.mjs           # headless Chrome screenshot with basic auth (visual check)
└── README.md                        # local test, phone settings, data layout, tokens, backup/restore
server/dev/                          # NOT on the NAS (its sparse checkout is server/influx only)
└── fake-data.sh + fake_data.py     # LOCAL stack only (checks the running compose container linxlogger-influxdb + file mode — localhost alone isn't enough, the NAS is localhost too): dummy readings for user `dummy` (history --days, then live each minute; lows, highs, gaps; --delete); reads server/influx/.env
```


## Disaster recovery
`git clone` + fill `server/influx/.env` + `./setup.sh` = **full restore of the configuration** (bucket, tokens, datasource, dashboard), no manual steps. **Data:**
- **InfluxDB** is the original: regular `influx backup` (operator token, via `backup.sh` / scheduled) and Hyper Backup of InfluxDB's data folder; restore with `influx restore`.
- Without a backup, the phones re-send what they still hold (90 days raw, up to 180 days if not yet uploaded — "Re-sync all").
- New tokens after a restore ⇒ the phones need the new write token (Settings).

