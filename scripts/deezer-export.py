#!/usr/bin/env python3
"""Exports a Deezer account's playlists (and loved tracks) to JSON and CSV.

    scripts/deezer-export.py <user-id | profile URL> [-o DIR]
    DEEZER_ARL=<cookie> scripts/deezer-export.py --private [-o DIR]

Without --private it reads Deezer's public API: public playlists only (no sign-in).
With --private it signs in with your `arl` cookie (deezer.com > developer tools >
Application > Cookies > arl), read from DEEZER_ARL so it stays out of your shell
history, and also gets private playlists and loved tracks.

Writes DIR/playlists.json (every playlist with its tracks) and DIR/tracks.csv (one row
per playlist entry, with ISRC, for finding the files). Python 3 standard library only.
"""

import argparse
import csv
import http.cookiejar
import json
import os
import re
import sys
import time
import urllib.parse
import urllib.request

API = "https://api.deezer.com"
GW = "https://www.deezer.com/ajax/gw-light.php"
USER_AGENT = "deezer-export/1.0"
QUOTA_ERROR = 4  # public API: more than 50 requests per 5 s
RETRIES = 5


class DeezerError(Exception):
    pass


def track(deezer_id, title, artist, album, duration, isrc):
    return {
        "deezer_id": int(deezer_id),
        "title": title,
        "artist": artist,
        "album": album,
        "duration": int(duration or 0),
        "isrc": isrc or None,
    }


# --- public API -------------------------------------------------------------------------


def get_json(opener, url):
    for attempt in range(RETRIES):
        request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
        with opener.open(request, timeout=30) as response:
            body = json.load(response)
        error = body.get("error") if isinstance(body, dict) else None
        if not error:
            return body
        if isinstance(error, dict) and error.get("code") == QUOTA_ERROR:
            time.sleep(2 ** attempt)
            continue
        raise DeezerError(f"{url}: {error}")
    raise DeezerError(f"{url}: still over quota after {RETRIES} tries")


def paged(opener, url):
    while url:
        page = get_json(opener, url)
        yield from page.get("data", [])
        url = page.get("next")


def public_export(opener, user_id):
    user = get_json(opener, f"{API}/user/{user_id}")
    playlists = []
    for p in paged(opener, f"{API}/user/{user_id}/playlists?limit=100"):
        print(f"  {p['title']} ({p['nb_tracks']})", file=sys.stderr)
        tracks = [
            track(t["id"], t["title"], t["artist"]["name"], t["album"]["title"],
                  t["duration"], t.get("isrc"))
            for t in paged(opener, f"{API}/playlist/{p['id']}/tracks?limit=100")
        ]
        playlists.append({
            "deezer_id": p["id"],
            "title": p["title"],
            "loved_tracks": p.get("is_loved_track", False),
            "public": p.get("public", True),
            "owner": p["creator"]["name"],
            "mine": p["creator"]["id"] == user["id"],
            "tracks": tracks,
        })
    return user["name"], playlists


# --- signed in (gw-light, the API deezer.com itself uses) -------------------------------


class Gateway:
    def __init__(self, opener):
        self.opener = opener
        self.token = ""

    def call(self, method, params=None):
        query = urllib.parse.urlencode(
            {"method": method, "input": "3", "api_version": "1.0", "api_token": self.token})
        request = urllib.request.Request(
            f"{GW}?{query}", data=json.dumps(params or {}).encode(),
            headers={"User-Agent": USER_AGENT, "Content-Type": "application/json"})
        with self.opener.open(request, timeout=30) as response:
            body = json.load(response)
        if body.get("error"):
            raise DeezerError(f"{method}: {body['error']}")
        return body["results"]


def private_export(opener, arl):
    domain = ".deezer.com"
    cookie = http.cookiejar.Cookie(
        0, "arl", arl, None, False, domain, True, True, "/", True, True, None, False,
        None, None, {})
    next(h for h in opener.handlers if isinstance(h, urllib.request.HTTPCookieProcessor)) \
        .cookiejar.set_cookie(cookie)
    gw = Gateway(opener)
    me = gw.call("deezer.getUserData")
    user = me["USER"]
    if not user.get("USER_ID"):
        raise DeezerError("not signed in: the arl cookie is wrong or expired")
    gw.token = me["checkForm"]
    user_id = str(user["USER_ID"])
    loved_id = str(user.get("LOVEDTRACKS_ID") or "")

    profile = gw.call("deezer.pageProfile",
                      {"user_id": user_id, "tab": "playlists", "nb": 10000})
    listed = profile["TAB"]["playlists"]["data"]
    if loved_id and all(str(p["PLAYLIST_ID"]) != loved_id for p in listed):
        listed = [{"PLAYLIST_ID": loved_id, "TITLE": "Loved tracks",
                   "PARENT_USER_ID": user_id, "PARENT_USERNAME": user["BLOG_NAME"],
                   "STATUS": 1}] + listed

    playlists = []
    for p in listed:
        songs = gw.call("playlist.getSongs", {"playlist_id": p["PLAYLIST_ID"], "nb": -1})
        tracks = [
            track(s["SNG_ID"],
                  f"{s['SNG_TITLE']} {s['VERSION']}".strip() if s.get("VERSION") else s["SNG_TITLE"],
                  s["ART_NAME"], s.get("ALB_TITLE", ""), s.get("DURATION"), s.get("ISRC"))
            for s in songs["data"]
        ]
        print(f"  {p['TITLE']} ({len(tracks)})", file=sys.stderr)
        playlists.append({
            "deezer_id": int(p["PLAYLIST_ID"]),
            "title": p["TITLE"],
            "loved_tracks": str(p["PLAYLIST_ID"]) == loved_id,
            "public": str(p.get("STATUS")) == "0",
            "owner": p.get("PARENT_USERNAME", ""),
            "mine": str(p.get("PARENT_USER_ID")) == user_id,
            "tracks": tracks,
        })
    return user["BLOG_NAME"], playlists


# --- output -----------------------------------------------------------------------------


def write(out_dir, account, playlists):
    os.makedirs(out_dir, exist_ok=True)
    with open(os.path.join(out_dir, "playlists.json"), "w", encoding="utf-8") as f:
        json.dump({"account": account, "playlists": playlists}, f, ensure_ascii=False, indent=2)
    with open(os.path.join(out_dir, "tracks.csv"), "w", encoding="utf-8", newline="") as f:
        rows = csv.writer(f)
        rows.writerow(["playlist", "position", "artist", "title", "album", "duration", "isrc",
                       "deezer_id"])
        for p in playlists:
            for position, t in enumerate(p["tracks"], 1):
                rows.writerow([p["title"], position, t["artist"], t["title"], t["album"],
                               t["duration"], t["isrc"] or "", t["deezer_id"]])


def user_id_from(value):
    match = re.search(r"(?:profile/)?(\d+)/?$", value.strip())
    if not match:
        raise SystemExit(f"deezer-export: no user id in {value!r} (want 12345 or a profile URL)")
    return match.group(1)


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("user", nargs="?", help="Deezer user id or profile URL (public mode)")
    parser.add_argument("--private", action="store_true",
                        help="sign in with the arl cookie in DEEZER_ARL")
    parser.add_argument("-o", "--out", default="deezer-export", help="output directory")
    args = parser.parse_args()

    opener = urllib.request.build_opener(
        urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
    try:
        if args.private:
            arl = os.environ.get("DEEZER_ARL", "").strip()
            if not arl:
                raise SystemExit("deezer-export: set DEEZER_ARL to your arl cookie")
            account, playlists = private_export(opener, arl)
        elif args.user:
            account, playlists = public_export(opener, user_id_from(args.user))
        else:
            parser.error("give a user id or profile URL, or --private")
    except (DeezerError, OSError) as error:
        raise SystemExit(f"deezer-export: {error}")

    write(args.out, account, playlists)
    total = sum(len(p["tracks"]) for p in playlists)
    unique = len({t["deezer_id"] for p in playlists for t in p["tracks"]})
    print(f"{account}: {len(playlists)} playlists, {total} entries, {unique} distinct tracks"
          f" -> {args.out}/", file=sys.stderr)


if __name__ == "__main__":
    main()
