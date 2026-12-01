#!/usr/bin/env python3
"""Sync football data: ESPN (primary, keyless, full tables + fixtures),
TheSportsDB (fallback), football-data.org (last resort, needs API key).

Output format v2 is what the app parses (see SoccerParse): table rows carry the
team crest URL ("lg") so the home card can show the favorite team's badge.
"""
import json, os, time, urllib.request, urllib.error
from datetime import datetime, timezone, timedelta

OUT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "data", "football")
UA = {"User-Agent": "Mozilla/5.0 (Linux; Android TV) SwadayaTV", "Accept": "application/json"}

# code -> (ESPN league slug, TheSportsDB league id, display name)
LEAGUES = [
    ("EPL", "eng.1", "4328", "English Premier League"),
    ("LL", "esp.1", "4335", "Spanish La Liga"),
    ("SA", "ita.1", "4332", "Italian Serie A"),
    ("BL", "ger.1", "4331", "German Bundesliga"),
    ("L1", "fra.1", "4334", "French Ligue 1"),
    ("IDN", "idn.1", "4790", "Indonesian Super League"),
    ("UCL", "uefa.champions", "4480", "UEFA Champions League"),
]

# Fixture window for the scoreboard: far enough back for the favorite's last-5
# form (about five matchweeks) and far enough ahead that the favorite's next
# match survives an international break.
DAYS_BACK = 35
DAYS_AHEAD = 45

KEY = "123"
BASE = "https://www.thesportsdb.com/api/v1/json/" + KEY
FD_KEY = os.environ.get("FOOTBALL_DATA_API_KEY", "")


def season_now():
    """European season label ("2026-2027") for the season running today (starts in August)."""
    now = datetime.now(timezone.utc)
    start = now.year if now.month >= 8 else now.year - 1
    return "%d-%d" % (start, start + 1)


SEASON = season_now()


def get(url, headers=None):
    try:
        req = urllib.request.Request(url, headers=headers or UA)
        with urllib.request.urlopen(req, timeout=30) as r:
            return json.loads(r.read().decode())
    except Exception as e:
        print("ERR", url, e)
        return None


def to_millis(date_str, time_str):
    if not date_str:
        return 0
    try:
        t = time_str or "00:00:00"
        if len(t) == 5:
            t += ":00"
        dt = datetime.strptime(date_str + " " + t, "%Y-%m-%d %H:%M:%S").replace(tzinfo=timezone.utc)
        return int(dt.timestamp() * 1000)
    except Exception:
        return 0


def iso_millis(s):
    if not s:
        return 0
    try:
        dt = datetime.fromisoformat(s.replace("Z", "+00:00"))
        return int(dt.timestamp() * 1000)
    except Exception:
        return 0


def signed32(v):
    return v - 2 ** 32 if v >= 2 ** 31 else v


# ---------------------------------------------------------------- ESPN (primary)

def espn_stat(stats, *names):
    for n in names:
        for s in stats or []:
            if (s.get("name") or "").lower() == n.lower() or (s.get("abbreviation") or "").lower() == n.lower():
                if s.get("value") is not None:
                    return float(s["value"])
                dv = s.get("displayValue")
                if dv:
                    try:
                        return float(str(dv).lstrip("+"))
                    except Exception:
                        pass
    return None


def espn_groups(node, out, depth=0):
    if node is None or depth > 4:
        return
    st = node.get("standings")
    if st and st.get("entries") is not None:
        out.append(node)
    for c in node.get("children") or []:
        espn_groups(c, out, depth + 1)


def espn_table(slug):
    data = get("https://site.api.espn.com/apis/v2/sports/soccer/%s/standings" % slug)
    if not data:
        return [], ""
    groups = []
    espn_groups(data, groups)
    rows = []
    for g in groups:
        entries = (g.get("standings") or {}).get("entries") or []
        part = []
        for e in entries:
            team = e.get("team") or {}
            name = team.get("displayName") or team.get("name") or team.get("shortDisplayName") or ""
            if not name:
                continue
            stats = e.get("stats") or []
            rank = espn_stat(stats, "rank") or 0
            gd = espn_stat(stats, "pointDifferential", "goalDifference")
            if gd is None:
                gd = (espn_stat(stats, "pointsFor", "goalsFor") or 0) - (espn_stat(stats, "pointsAgainst", "goalsAgainst") or 0)
            logo = ""
            for lg in team.get("logos") or []:
                if lg.get("href"):
                    logo = lg["href"]
                    break
            color = 0
            note = e.get("note") or {}
            hexv = (note.get("color") or "").lstrip("#")
            if len(hexv) == 6:
                try:
                    color = signed32(0xFF000000 | int(hexv, 16))
                except Exception:
                    color = 0
            try:
                tid = int(team.get("id") or 0)
            except Exception:
                tid = 0
            part.append({
                "n": name,
                "g": (g.get("name") or "") if len(groups) > 1 else "",
                "r": int(rank), "p": int(espn_stat(stats, "gamesPlayed") or 0),
                "w": int(espn_stat(stats, "wins") or 0), "d": int(espn_stat(stats, "ties", "draws") or 0),
                "l": int(espn_stat(stats, "losses") or 0), "gd": int(gd),
                "pt": int(espn_stat(stats, "points") or 0), "q": color, "tid": tid, "lg": logo,
            })
        if any(r["r"] > 0 for r in part):
            part.sort(key=lambda r: r["r"] if r["r"] > 0 else 999)
        else:
            for i, r in enumerate(part):
                r["r"] = i + 1
        rows.extend(part)
    season = ""
    s = data.get("season") or {}
    if s.get("year"):
        season = "%d-%d" % (int(s["year"]), int(s["year"]) + 1)
    return rows, season


def espn_score_text(c):
    score = c.get("score")
    if isinstance(score, dict):
        v = score.get("displayValue")
        if v is None and score.get("value") is not None:
            v = score["value"]
        if isinstance(v, float) and v == int(v):
            v = int(v)
        return "" if v is None else str(v)
    return "" if score is None else str(score)


def espn_matches(slug):
    today = datetime.now(timezone.utc).date()
    seen = {}
    for off in range(-DAYS_BACK, DAYS_AHEAD + 1):
        day = today + timedelta(days=off)
        data = get("https://site.api.espn.com/apis/site/v2/sports/soccer/%s/scoreboard?dates=%s&limit=200"
                   % (slug, day.strftime("%Y%m%d")))
        if not data:
            continue
        for e in data.get("events") or []:
            comps = e.get("competitions") or []
            comp = comps[0] if comps else None
            if comp is None:
                continue
            mid = str(e.get("id") or "")
            if mid and mid in seen:
                continue
            home = away = hs = as_ = ""
            hid = aid = 0
            for k, c in enumerate(comp.get("competitors") or []):
                side = c.get("homeAway") or ""
                is_home = side == "home" or (not side and k == 0)
                team = c.get("team") or {}
                name = team.get("displayName") or team.get("shortDisplayName") or team.get("name") or ""
                try:
                    tid = int(team.get("id") or 0)
                except Exception:
                    tid = 0
                if is_home:
                    home, hs, hid = name, espn_score_text(c), tid
                else:
                    away, as_, aid = name, espn_score_text(c), tid
            if not home or not away:
                continue
            status = e.get("status") or comp.get("status") or {}
            typ = status.get("type") or {}
            state_name = (typ.get("name") or "").upper()
            state = typ.get("state") or ""
            short = typ.get("shortDetail") or ""
            clock = status.get("displayClock") or ""
            if any(x in state_name for x in ("POSTPONED", "CANCEL", "SUSPENDED", "ABANDON", "FORFEIT")):
                st, detail = 3, (typ.get("description") or "Ditunda")
            elif state == "in":
                st = 1
                detail = "HT" if "HALFTIME" in state_name else (clock if clock and clock != "0'" else (short or "LIVE"))
            elif state == "post" or typ.get("completed"):
                st, detail = 2, (short or "FT")
            else:
                st, detail = 0, ""
            if st in (0, 3):
                hs = as_ = ""
            m = {"id": mid, "h": home, "a": away, "t": iso_millis(e.get("date") or comp.get("date")),
                 "s": st, "hs": hs, "as": as_, "dt": detail, "hid": hid, "aid": aid}
            seen[mid or (home + away + str(m["t"]))] = m
    out = list(seen.values())
    out.sort(key=lambda m: m["t"])
    return out


def fetch_espn(code, slug):
    table, season = espn_table(slug)
    matches = espn_matches(slug)
    if not table and not matches:
        return None
    return {"v": 2, "season": season or SEASON, "source": "ESPN", "fetchedAt": int(time.time() * 1000),
            "table": table, "matches": matches}


# ---------------------------------------------------------------- TheSportsDB (fallback)

def state_from_status(s):
    s = (s or "").lower()
    if "finish" in s or s == "ft":
        return 2
    if "live" in s or "in play" in s or "half" in s:
        return 1
    if "postpon" in s or "cancel" in s or "suspend" in s:
        return 3
    return 0


def fetch_thesportsdb(code, lid):
    table = []
    data = get(BASE + "/lookuptable.php?l=%s&s=%s" % (lid, SEASON))
    if data and data.get("table"):
        for r in data["table"]:
            table.append({
                "n": r.get("strTeam", ""),
                "g": r.get("strGroup", "") or "",
                "r": int(r.get("intRank", 0) or 0),
                "p": int(r.get("intPlayed", 0) or 0),
                "w": int(r.get("intWin", 0) or 0),
                "d": int(r.get("intDraw", 0) or 0),
                "l": int(r.get("intLoss", 0) or 0),
                "gd": int(r.get("intGoalDifference", 0) or 0),
                "pt": int(r.get("intPoints", 0) or 0),
                "q": 0,
                "tid": int(r.get("idTeam", 0) or 0),
                "lg": r.get("strBadge", "") or "",
            })
    time.sleep(1)
    matches = []
    ev = get(BASE + "/eventsseason.php?id=%s&s=%s" % (lid, SEASON))
    if ev and ev.get("events"):
        for e in ev["events"]:
            hs = e.get("intHomeScore")
            as_ = e.get("intAwayScore")
            matches.append({
                "id": e.get("idEvent", ""),
                "h": e.get("strHomeTeam", ""),
                "a": e.get("strAwayTeam", ""),
                "t": to_millis(e.get("dateEvent"), e.get("strTime")),
                "s": state_from_status(e.get("strStatus")),
                "hs": "" if hs is None else str(hs),
                "as": "" if as_ is None else str(as_),
                "dt": e.get("strStatus", "") or "",
                "hid": int(e.get("idHomeTeam", 0) or 0),
                "aid": int(e.get("idAwayTeam", 0) or 0),
            })
    if not table and not matches:
        return None
    return {"v": 2, "season": SEASON, "source": "TheSportsDB", "fetchedAt": int(time.time() * 1000),
            "table": table, "matches": matches}


# ---------------------------------------------------------------- football-data.org (last resort)

def fetch_football_data(code, lid):
    # football-data.org fallback: only if API key present
    if not FD_KEY:
        return None
    # Map our codes to football-data competition codes
    fd_map = {"EPL": "PL", "LL": "PD", "SA": "SA", "BL": "BL1", "L1": "FL1", "UCL": "CL"}
    comp = fd_map.get(code)
    if not comp:
        return None
    headers = {"X-Auth-Token": FD_KEY}
    table = []
    data = get("https://api.football-data.org/v4/competitions/%s/standings" % comp, headers)
    if data:
        for st in data.get("standings", []):
            for r in st.get("table", []):
                t = r.get("team", {})
                table.append({
                    "n": t.get("shortName") or t.get("name", ""),
                    "g": "",
                    "r": r.get("position", 0),
                    "p": r.get("playedGames", 0),
                    "w": r.get("won", 0),
                    "d": r.get("draw", 0),
                    "l": r.get("lost", 0),
                    "gd": r.get("goalDifference", 0),
                    "pt": r.get("points", 0),
                    "q": 0,
                    "tid": t.get("id", 0),
                    "lg": t.get("crest", "") or "",
                })
    matches = []
    data = get("https://api.football-data.org/v4/competitions/%s/matches" % comp, headers)
    if data:
        for m in data.get("matches", []):
            hs = m.get("score", {}).get("fullTime", {}).get("home")
            as_ = m.get("score", {}).get("fullTime", {}).get("away")
            status = m.get("status", "")
            st = 2 if status == "FINISHED" else (1 if status in ("IN_PLAY", "PAUSED", "LIVE") else (3 if status in ("POSTPONED", "CANCELLED") else 0))
            if st in (0, 3):
                hs = ""; as_ = ""
            matches.append({
                "id": str(m.get("id", "")),
                "h": m.get("homeTeam", {}).get("shortName") or m.get("homeTeam", {}).get("name", ""),
                "a": m.get("awayTeam", {}).get("shortName") or m.get("awayTeam", {}).get("name", ""),
                "t": to_millis(m.get("utcDate", "")[:10], m.get("utcDate", "")[11:19]),
                "s": st,
                "hs": "" if hs is None else str(hs),
                "as": "" if as_ is None else str(as_),
                "dt": status,
                "hid": m.get("homeTeam", {}).get("id", 0),
                "aid": m.get("awayTeam", {}).get("id", 0),
            })
    if not table and not matches:
        return None
    return {"v": 2, "season": SEASON, "source": "football-data.org", "fetchedAt": int(time.time() * 1000),
            "table": table, "matches": matches}


os.makedirs(OUT, exist_ok=True)
ONLY = {s.strip() for s in os.environ.get("SYNC_ONLY", "").split(",") if s.strip()}
for code, slug, lid, name in LEAGUES:
    if ONLY and code not in ONLY:
        continue
    print("Fetching", code, name, flush=True)
    d = fetch_espn(code, slug)
    if d is not None and not d["matches"]:
        # ESPN has the table but no fixtures for this league (e.g. Liga 1
        # Indonesia): borrow the fixture list from TheSportsDB if it has one.
        alt = fetch_thesportsdb(code, lid)
        if alt is not None and alt["matches"]:
            d["matches"] = alt["matches"]
            d["source"] = "ESPN+TheSportsDB"
            print("  fixtures supplemented from TheSportsDB:", len(d["matches"]))
    if d is None:
        print("  ESPN failed, trying TheSportsDB")
        d = fetch_thesportsdb(code, lid)
    if d is None:
        print("  TheSportsDB failed, trying football-data.org fallback")
        d = fetch_football_data(code, lid)
    if d is None:
        print("  all sources failed, keeping existing file")
        continue
    path = os.path.join(OUT, code + ".json")
    with open(path, "w") as f:
        json.dump(d, f)
    print("  wrote", path, "rows=", len(d["table"]), "matches=", len(d["matches"]), "source=", d["source"])
