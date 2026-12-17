#!/usr/bin/env python3
"""Dummy glucose readings for the LOCAL test stack (run through ./fake-data.sh, which reads .env).

Writes one reading per minute exactly like the phone (measurement `glucose`, tag `user`, fields sgv_mgdl, mmol,
direction, status, warning; ms precision) — first the history (--days), then live every minute until Ctrl-C.
Deterministic: the same seed gives the same value for the same minute, so re-running overwrites instead of
duplicating. Patterns so every dashboard feature shows up:
  - normal days: night dip, dawn rise, three meal peaks of varying size, slow wobble
  - every 9th day a night low (down to ~2.6), every 6th a high dinner (~15), every 4th a 30-min gap at 15:00,
    every 11th an 8-hour gap from 01:00 (that day stays under 70 % recorded ⇒ faded bar, "–" values)
Never touches real users (refuses a name from USERS). Only the local test stack: fake-data.sh checks the
compose container + file mode (on the NAS InfluxDB is localhost too), this script also requires localhost.
Env (from .env via the wrapper): INFLUX_URL, INFLUX_ORG, INFLUX_BUCKET, TIMEZONE, USERS, FAKE_WRITE_TOKEN,
FAKE_ADMIN_TOKEN (only for --delete). Tokens never printed.
"""
import argparse, hashlib, json, math, os, sys, time, urllib.error, urllib.parse, urllib.request
from datetime import datetime, timedelta, timezone
from zoneinfo import ZoneInfo

MGDL_PER_MMOL = 18.0182
SECOND = 38                       # readings at :38 of each minute, like the real sensor


def env(name):
    v = os.environ.get(name, "")
    if not v:
        sys.exit(f"  ✗ {name} is empty in .env")
    return v


def rnd(seed, *key):
    """Deterministic 0..1 from (seed, key…)."""
    h = hashlib.sha256(("%s|" % seed + "|".join(map(str, key))).encode()).digest()
    return int.from_bytes(h[:8], "big") / 2 ** 64


class Model:
    def __init__(self, seed, tz):
        self.seed, self.tz = seed, tz

    def day_no(self, local):
        return local.date().toordinal()

    def gap(self, local):
        d, h = self.day_no(local), local.hour + local.minute / 60
        if d % 4 == 0 and 15.0 <= h < 15.5:
            return True
        if d % 11 == 0 and 1.0 <= h < 9.0:
            return True
        return False

    def mmol(self, utc):
        """True (unrounded) glucose at a UTC moment."""
        local = utc.astimezone(self.tz)
        d, h = self.day_no(local), local.hour + local.minute / 60 + local.second / 3600
        s = self.seed
        v = 6.0 + 0.4 * math.sin(d * 1.7 + rnd(s, "base") * 6)                  # day-to-day level
        v -= 0.5 * math.exp(-((h - 3.0) ** 2) / 3.0)                            # night dip
        v += 0.7 / (1 + math.exp(-(h - 5.5) * 2)) * math.exp(-max(0, h - 8) / 2)  # dawn rise
        for name, t0, lo, hi in (("bf", 7.5, 1.5, 3.5), ("lu", 12.5, 1.0, 3.0), ("di", 19.0, 1.5, 4.0)):
            amp = lo + (hi - lo) * rnd(s, name, d)
            t = t0 + (rnd(s, name + "t", d) - 0.5)                               # ±30 min
            if name == "di" and d % 6 == 0:
                amp = 8.5                                                       # high dinner ⇒ ~15
            x = h - t
            if x > 0:
                v += amp * (x / 1.0) * math.exp(1 - x / 1.0)                    # rise ~1 h, slow fall
        if d % 9 == 0:
            v -= 3.2 * math.exp(-((h - 3.2) ** 2) / 0.35)                       # night low ⇒ ~2.6
        m = utc.timestamp() / 60
        for k, period in enumerate((47, 113, 23)):                              # wobble + small noise
            v += (0.25 if k < 2 else 0.08) * math.sin(m / period * 2 * math.pi + rnd(s, "w", k) * 6.3)
        return min(22.2, max(2.2, v))

    def direction(self, utc):
        slope = (self.mmol(utc) - self.mmol(utc - timedelta(minutes=15))) / 15  # mmol/L per minute
        a = abs(slope)
        if a < 0.056:
            return "Flat"
        word = "FortyFive" if a < 0.11 else "Single" if a < 0.17 else "Double"
        return word + ("Up" if slope > 0 else "Down")

    def line(self, user_tag, utc):
        if self.gap(utc.astimezone(self.tz)):
            return None
        mgdl = round(self.mmol(utc) * MGDL_PER_MMOL)
        return 'glucose,user=%s sgv_mgdl=%di,mmol=%.1f,direction="%s",status=0i,warning=0i %d' % (
            user_tag, mgdl, mgdl / MGDL_PER_MMOL, self.direction(utc), int(utc.timestamp() * 1000))


def tag_escape(s):
    return "".join("\\" + c if c in ", =\\" else c for c in s)


def request(url, token, path, body, content_type):
    req = urllib.request.Request(url + path, data=body.encode(), method="POST",
                                 headers={"Authorization": "Token " + token, "Content-Type": content_type})
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return r.status
    except urllib.error.HTTPError as e:
        return e.code
    except urllib.error.URLError as e:
        sys.exit(f"  ✗ InfluxDB not reachable at {url} ({e.reason}) — is the local stack up?")


NOTES = [("Breakfast: porridge, coffee", "meal", 0), ("Lunch, pasta", "meal", 0), ("Walk 30 min", "exercise", 0),
         ("Pizza, 2 slices\nand a beer", "alcohol", 0), ("", "bg_check", 169.4)]   # (text, category, meter mg/dL)


def note_text(t):
    return t.replace("\\", "\\\\").replace('"', '\\"').replace("\r", "").replace("\n", "\\n")


def note_lines(tag, now, days, tz):
    """Notes like the phone writes them (measurement `note`): one per day at a fixed local time, cycling through
    NOTES (categories, one with a line break, one BG check with only a meter value of 9.4 mmol/L). The newest one was 'moved' by 30 min and the second newest 'deleted':
    both leave a deleted=true tombstone at their old time, exactly as NoteSync does."""
    out, today = [], now.astimezone(tz).replace(hour=0, minute=0, second=0, microsecond=0)
    for d in range(days, -1, -1):
        local = today - timedelta(days=d) + timedelta(hours=8 + (d % 5) * 3, minutes=12)
        if local.astimezone(timezone.utc) > now:
            continue
        ms, nid, (text, cat, bg) = int(local.timestamp() * 1000), 9000 + d, NOTES[d % len(NOTES)]
        fields = 'deleted=false,category="%s",bg_mgdl=%s' % (cat, bg)
        out.append('note,user=%s,id=%d text="%s",%s %d' % (tag, nid, note_text(text), fields, ms))
        if d == 1:      # deleted: the note, then its tombstone
            out.append('note,user=%s,id=%d deleted=true %d' % (tag, nid, ms))
        if d == 2:      # moved 30 min later: tombstone at the old time + the note at the new one
            out.append('note,user=%s,id=%d deleted=true %d' % (tag, nid, ms))
            out.append('note,user=%s,id=%d text="%s (moved)",%s %d' % (tag, nid, note_text(text), fields, ms + 1800000))
    return out


def minute_moment(dt):
    return dt.replace(second=SECOND, microsecond=0)


def main():
    p = argparse.ArgumentParser(description="Dummy glucose readings for the local test stack.")
    p.add_argument("--user", default="dummy", help="user tag (default: dummy)")
    p.add_argument("--days", type=int, default=14, help="history to write first, in days (default 14, max 120)")
    p.add_argument("--seed", type=int, default=1, help="same seed ⇒ same values (default 1)")
    p.add_argument("--no-live", action="store_true", help="write the history and stop")
    p.add_argument("--delete", action="store_true", help="delete all readings of --user and stop")
    a = p.parse_args()

    if os.environ.get("FAKE_DATA_LOCAL_STACK") != "1":
        sys.exit("  ✗ run it through ./fake-data.sh (it checks that this is the local test stack)")
    url = env("INFLUX_URL").rstrip("/")
    host = urllib.parse.urlparse(url).hostname
    if host not in ("localhost", "127.0.0.1", "::1"):
        sys.exit(f"  ✗ INFLUX_URL points to '{host}' — this script only writes to the local test stack")
    real = os.environ.get("USERS", "").split()
    if a.user in real:
        sys.exit(f"  ✗ '{a.user}' is a real user in USERS — pick another name (default: dummy)")
    if not 1 <= a.days <= 120:
        sys.exit("  ✗ --days must be 1–120")
    org, bucket = env("INFLUX_ORG"), env("INFLUX_BUCKET")
    q = "?org=%s&bucket=%s" % (urllib.parse.quote(org), urllib.parse.quote(bucket))

    if a.delete:
        token = env("FAKE_ADMIN_TOKEN")
        stop = (datetime.now(timezone.utc) + timedelta(days=1)).strftime("%Y-%m-%dT%H:%M:%SZ")
        ok = True
        for m in ("glucose", "note"):
            pred = '_measurement="%s" AND "user"="%s"' % (m, a.user.replace('"', '\\"'))
            body = json.dumps({"start": "1970-01-01T00:00:00Z", "stop": stop, "predicate": pred})
            code = request(url, token, "/api/v2/delete" + q, body, "application/json")
            print(f"  {'✓' if code == 204 else '✗'} delete {m} points of '{a.user}' → HTTP {code}")
            ok = ok and code == 204
        sys.exit(0 if ok else 1)

    token = env("FAKE_WRITE_TOKEN")
    model = Model(a.seed, ZoneInfo(env("TIMEZONE")))
    tag = tag_escape(a.user)
    write_path = "/api/v2/write" + q + "&precision=ms"

    def write(lines):
        if not lines:
            return
        code = request(url, token, write_path, "\n".join(lines), "text/plain; charset=utf-8")
        if code != 204:
            sys.exit(f"  ✗ write → HTTP {code} (token for bucket '{bucket}'?)")

    now = datetime.now(timezone.utc)
    t = minute_moment(now - timedelta(days=a.days))
    last = minute_moment(now) if now.second >= SECOND else minute_moment(now) - timedelta(minutes=1)
    batch, n = [], 0
    while t <= last:
        ln = model.line(tag, t)
        if ln:
            batch.append(ln); n += 1
        if len(batch) >= 5000:
            write(batch); batch = []
        t += timedelta(minutes=1)
    write(batch)
    notes = note_lines(tag, now, a.days, model.tz)
    write(notes)
    print(f"  ✓ notes: {len(notes)} note points (incl. one moved and one deleted note, tombstones like the phone)")
    print(f"  ✓ history: {n} readings for '{a.user}' over {a.days} days (seed {a.seed}), up to "
          f"{last.astimezone(model.tz):%Y-%m-%d %H:%M:%S}")
    if a.no_live:
        return
    print("  live: one reading per minute at :%02d — Ctrl-C to stop" % SECOND)
    try:
        while True:
            nxt = last + timedelta(minutes=1)
            time.sleep(max(0.0, (nxt - datetime.now(timezone.utc)).total_seconds()))
            ln = model.line(tag, nxt)
            if ln:
                write([ln])
                mmol = ln.split("mmol=")[1].split(",")[0]
                print(f"    {nxt.astimezone(model.tz):%H:%M:%S}  {mmol} mmol/L  {model.direction(nxt)}", flush=True)
            else:
                print(f"    {nxt.astimezone(model.tz):%H:%M:%S}  (gap)", flush=True)
            last = nxt
    except KeyboardInterrupt:
        print("\n  stopped")


if __name__ == "__main__":
    main()
