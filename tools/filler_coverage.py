"""How much of the server's anime gets filler and recap marks (kodyfin.filler), read only.

Usage: python tools/filler_coverage.py [--most N] [--gap SECONDS] [--list]

Every series of the server's series libraries that Fribb's map knows as anime (one card per title:
copies merged by their TVDb and TMDb ids), each one's episodes (one request each), MyAnimeList's
episode lists from Jikan (paced, a page every --gap seconds, 2 by default, kept in the system's
temp folder so another run asks nothing again), matched as the service matches them. Prints how
many map to MyAnimeList, how many of those have filler or recap flags there, and how many episodes
of the server get a mark; --list names each series with marks.

Only GET requests: nothing on the server or anywhere else changes. Nothing is written in the repo.
"""

import argparse
import gzip
import json
import os
import sys
import tempfile
import time
import urllib.request

from devenv import REPO, Jellyfin

sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))
from kodyfin import filler, segmentsources  # noqa: E402

CACHE = os.path.join(tempfile.gettempdir(), "kodyfin-filler-coverage")


def fribb_map():
    path = os.path.join(CACHE, "anime.json")
    if not os.path.exists(path) or time.time() - os.path.getmtime(path) > 7 * 86400:
        request = urllib.request.Request(segmentsources.FRIBB, headers={"User-Agent": "kodyfin-dev",
                                                                       "Accept-Encoding": "gzip"})
        with urllib.request.urlopen(request, timeout=90) as response:
            body = response.read()
            if response.headers.get("Content-Encoding") == "gzip":
                body = gzip.decompress(body)
        rows = segmentsources.anime_rows(json.loads(body.decode("utf-8")))
        with open(path, "w", encoding="utf-8") as stored:
            json.dump(rows, stored)
    with open(path, encoding="utf-8") as stored:
        return segmentsources.AnimeMap(json.load(stored))


def server_series(server, user_id):
    """Every series of the user's series libraries: (library, item) with ProviderIds."""
    found = []
    for view in server.get("/UserViews", userId=user_id).get("Items", []):
        if view.get("CollectionType") != "tvshows":
            continue
        start = 0
        while True:
            page = server.get("/Items", userId=user_id, parentId=view["Id"], recursive="true",
                              includeItemTypes="Series", startIndex=start, limit=500, fields="ProviderIds",
                              enableImages="false", enableUserData="false",
                              enableTotalRecordCount="false").get("Items", [])
            found += [(view.get("Name", ""), item) for item in page]
            if len(page) < 500:
                break
            start += 500
    return found


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--most", type=int, default=600, help="Jikan pages to ask at most (default 600)")
    parser.add_argument("--gap", type=float, default=2.0, help="seconds between two Jikan requests (default 2)")
    parser.add_argument("--list", action="store_true", help="name each series with marks")
    args = parser.parse_args()
    os.makedirs(CACHE, exist_ok=True)
    amap = fribb_map()
    server = Jellyfin()
    user_id = server.get("/Users/Me")["Id"]
    titles = {}
    for library, item in server_series(server, user_id):
        ids = item.get("ProviderIds") or {}
        tvdb, tmdb = segmentsources._id(ids.get("Tvdb")), segmentsources._id(ids.get("Tmdb"))
        if amap.is_anime(tvdb, tmdb):
            titles.setdefault((tvdb, tmdb), []).append((library, item))
    print("{} anime series on the server ({} copies)".format(len(titles), sum(len(c) for c in titles.values())))
    cache = filler.Cache(os.path.join(CACHE, "jikan.json"))
    try:
        status, _ = filler._get(filler.jikan_url(1), 15)
    except OSError as error:
        status = str(error)
    if status not in (200, 404, 429):
        print("  Jikan does not answer ({}): MyAnimeList's lists as kept so far only".format(status))
        args.most = 0
    last = [0.0]

    def pace():
        wait = args.gap - (time.monotonic() - last[0])
        if wait > 0:
            time.sleep(wait)
        last[0] = time.monotonic()
        return False

    asked, rows, limited = 0, [], False
    for (tvdb, tmdb), copies in sorted(titles.items(), key=lambda pair: pair[1][0][1].get("Name") or ""):
        library, item = copies[0]
        mals = filler.mal_ids(amap, tvdb, tmdb)
        for mal in mals:
            if limited or asked >= args.most or not cache.due(mal):
                continue
            entry, requests = filler.fetch(mal, pace=pace, budget=args.most - asked)
            asked += requests
            if entry is None:
                continue
            cache.put(mal, entry)
            cache.save()
            if entry["state"] == filler.LIMITED:
                print("  Jikan's limit (429): stopping its requests")
                limited = True
        episodes = server.get("/Shows/{}/Episodes".format(item["Id"]), userId=user_id, fields="",
                              isMissing="false", enableImages="false", enableUserData="false").get("Items", [])
        lists = {mal: cache.episodes(mal) for mal in mals if cache.episodes(mal)}
        flagged = sum(len(entry.get("filler") or []) + len(entry.get("recap") or []) for entry in lists.values())
        absolute = str(item.get("DisplayOrder") or "").lower() == "absolute"
        entry = filler.series_entry(episodes, amap, tvdb, tmdb, lists, absolute)
        matched = filler.match(filler.regular(episodes), amap, tvdb, tmdb, lists, absolute)
        marks = entry["marks"]
        rows.append({"name": item.get("Name") or "", "library": library, "mals": len(mals), "lists": len(lists),
                     "flagged": flagged, "episodes": len(filler.regular(episodes)), "matched": len(matched),
                     "filler": sum(1 for kind in marks.values() if kind == filler.FILLER),
                     "recap": sum(1 for kind in marks.values() if kind == filler.RECAP),
                     "runs": len(entry["runs"]), "pending": len(mals) - len(lists) - sum(
                         1 for mal in mals if (cache.get(mal) or {}).get("state") == filler.NONE)})
    mapped = [row for row in rows if row["mals"]]
    read = [row for row in mapped if row["lists"]]
    flagged = [row for row in read if row["flagged"]]
    marked = [row for row in rows if row["filler"] or row["recap"]]
    print("{} map to MyAnimeList (Fribb's entries, specials left out); Jikan read for {}{}".format(
        len(mapped), len(read), "" if not any(row["pending"] for row in mapped)
        else ", {} still to read (run again)".format(sum(1 for row in mapped if row["pending"]))))
    print("{} with filler or recap episodes flagged on MyAnimeList; {} with marks on the server's episodes".format(
        len(flagged), len(marked)))
    print("Episodes: {} matched of {} regular ones; {} marked filler, {} recap, in {} runs".format(
        sum(row["matched"] for row in read), sum(row["episodes"] for row in read),
        sum(row["filler"] for row in rows), sum(row["recap"] for row in rows), sum(row["runs"] for row in rows)))
    print("Jikan: {} requests this run".format(asked))
    if args.list:
        for row in sorted(flagged, key=lambda r: -(r["filler"] + r["recap"])):
            print("  {name} ({library}): {filler} filler, {recap} recap of {episodes} episodes; {matched} matched; "
                  "{flagged} flagged on MyAnimeList".format(**row))


if __name__ == "__main__":
    main()
