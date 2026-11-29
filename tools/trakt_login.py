"""Trakt from the dev computer: its device login, and a dry run of the sync, both ways.

Usage: python tools/trakt_login.py [--refresh | --plan [--list] | --revoke]

  (nothing)   Trakt's device login, as Ajustes runs it on Kodi: it prints Trakt's address and a
              code; approve it there with the account kodyfin uses. The token goes to .env
              (TRAKT_ACCESS_TOKEN, TRAKT_REFRESH_TOKEN, TRAKT_EXPIRES_AT) and is never printed.
  --refresh   renew the token once, with the Client ID alone, as the service does every few days
  --plan      read only: what the first sync would do, both ways. Trakt to Jellyfin: the films and
              episodes Trakt has watched that Jellyfin would mark played (each copy), and what is
              skipped as ambiguous or not on the server. Jellyfin to Trakt: Jellyfin's played films
              and episodes Trakt lacks (JELLYFIN_TOKEN). It reads the desktop Kodi's server index
              when it is whole for this server and user, else builds one in a temporary file.
              --list names what would be sent and marked.
  --revoke    end the computer's session on Trakt and empty its lines in .env

Needs TRAKT_CLIENT_ID in .env (docs/trakt.md). Nothing here writes to Trakt's history or ratings,
and nothing to Jellyfin.
"""

import argparse
import os
import shutil
import sys
import tempfile
import time
from pathlib import Path

from devenv import REPO, Jellyfin, read_env, set_env_value

sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))
from kodyfin import jellyfin, serverindex, trakt, traktimport, traktsync  # noqa: E402

VERSION = "dev"
PAGE = 500
GAP = 0.25  # s between two requests of the plan: it reads a lot, gently


def client(env, token=""):
    client_id = env.get("TRAKT_CLIENT_ID", "").strip()
    if not client_id:
        sys.exit("TRAKT_CLIENT_ID is empty in .env (docs/trakt.md says where to find it)")
    return trakt.Client(client_id, token, version=VERSION, timeout=20)


def save(answer):
    token = trakt.token_from(answer)
    set_env_value("TRAKT_ACCESS_TOKEN", token["access_token"])
    set_env_value("TRAKT_REFRESH_TOKEN", token["refresh_token"])
    set_env_value("TRAKT_EXPIRES_AT", str(token["expires_at"]))
    return token


def login(env):
    api = client(env)

    def show(code):
        print("On your phone or computer, go to {} and type: {}".format(
            code.verification_url.split("://", 1)[-1], code.user_code))
        print("Waiting (the code lasts {} minutes)...".format(code.expires_in // 60))

    def wait(seconds):
        time.sleep(seconds)
        return False

    try:
        answer = trakt.login(api, show, wait, lambda: False)
    except trakt.LoginError as error:
        sys.exit("Trakt login stopped: {}".format(error.reason))
    save(answer)
    api.access_token = answer["access_token"]
    name = trakt.name_of(trakt.new_account(answer, api.settings()))
    print("Connected as {}. The token is in .env.".format(name or "the account"))


def refresh(env):
    if not env.get("TRAKT_REFRESH_TOKEN"):
        sys.exit("No TRAKT_REFRESH_TOKEN in .env: log in first")
    try:
        token = save(client(env).refresh(env["TRAKT_REFRESH_TOKEN"]))
    except trakt.TraktError as error:
        sys.exit("Trakt did not renew the token: {}".format(error))
    print("Token renewed without a secret; it lasts until {}.".format(
        time.strftime("%Y-%m-%d %H:%M UTC", time.gmtime(token["expires_at"]))))


def revoke(env):
    if env.get("TRAKT_ACCESS_TOKEN"):
        try:
            client(env, env["TRAKT_ACCESS_TOKEN"]).revoke()
        except trakt.TraktError as error:
            print("Trakt: {}".format(error))
    for key in ("TRAKT_ACCESS_TOKEN", "TRAKT_REFRESH_TOKEN", "TRAKT_EXPIRES_AT"):
        set_env_value(key, "")
    print("The computer's Trakt session is over.")


def paced(call, *args):
    time.sleep(GAP)
    return call(*args)


def server_index(jf, folder):
    """A whole server index for this server and user: a copy of the desktop Kodi's when it is one,
    else one built here, in folder (about 40 requests)."""
    local = Path(os.environ.get("LOCALAPPDATA", ""))
    for package in sorted(local.glob("Packages/XBMCFoundation.Kodi_*")):
        kodi = package / "LocalCache" / "Roaming" / "Kodi" / "userdata" / "addon_data" / "plugin.video.kodyfin"
        if (kodi / serverindex.FILENAME).exists():
            shutil.copyfile(kodi / serverindex.FILENAME, os.path.join(folder, serverindex.FILENAME))
            index = serverindex.open_ready(os.path.join(folder, serverindex.FILENAME), jf)
            if index:
                print("Server index: the desktop Kodi's")
                return index
    built = os.path.join(folder, "built-" + serverindex.FILENAME)
    print("Server index: building one (a minute or two)...")
    with serverindex.ServerIndex(built) as index:
        index.sync(jf, pause=lambda: time.sleep(GAP) or False)
    return serverindex.open_ready(built, jf)


def plan(env, names):
    """The first sync's plan, read only: Trakt to Jellyfin as the service's import plans it (Trakt's
    whole history), then Jellyfin to Trakt as its catch-up does, with an empty ledger (a device that
    has sent nothing)."""
    if not env.get("TRAKT_ACCESS_TOKEN"):
        sys.exit("No TRAKT_ACCESS_TOKEN in .env: log in first (python tools/trakt_login.py)")
    api = client(env, env["TRAKT_ACCESS_TOKEN"])
    lists = (api.watched("movies"), paced(api.watched, "shows"), paced(api.watched_episodes))
    watched = traktsync.Watched.from_trakt(*lists)
    server = Jellyfin(env)
    me = server.get("/Users/Me")
    jf = jellyfin.Client(server.base, server.token, me["Id"], server.device_id or "kodyfin-dev", device="dev")
    folder = tempfile.mkdtemp(prefix="kodyfin-plan-")
    try:
        index = server_index(jf, folder)
        if not index:
            sys.exit("No server index could be read or built")
        try:
            marks, snapshot, tally = traktimport.plan(lists, None, jf, index,
                                               lambda item_id: paced(api.history, "episodes", item_id), None, paced)
        finally:
            index.close()
    finally:
        shutil.rmtree(folder, ignore_errors=True)
    print("Trakt has {} films, {} shows and {} episodes as watched".format(len(lists[0]), len(lists[1]), len(lists[2])))
    print("Trakt to Jellyfin, films: {marked} to mark ({marks} marks, every copy), {played} played already, "
          "{ambiguous} ambiguous, {absent} not on the server".format(**tally.films))
    print("Trakt to Jellyfin, episodes: {marked} to mark ({marks} marks, every copy), {played} played already, "
          "{ambiguous} skipped as ambiguous, {gone} not on the server".format(
              gone=tally.episodes["missing"] + tally.episodes["absent"], **tally.episodes))
    episode_marks = [mark for mark in marks if any(key.startswith("episode:") for key in mark.keys)]
    print("  episode marks by their own ids: {}, by season and number: {}".format(
        sum(1 for mark in episode_marks if mark.how == "ids"), sum(1 for mark in episode_marks if mark.how == "numbers")))
    waiting = snapshot["waiting"]
    print("  waiting for the server, marked once it has them: {} films, {} episodes".format(
        len(waiting["films"]), sum(len(show["episodes"]) for show in waiting["shows"].values())))

    # Jellyfin to Trakt, as the catch-up after the import would see it
    items = []
    for kind in ("Movie", "Episode"):
        start = 0
        while True:
            page = paced(jf.played, kind, start, PAGE, None, "ProviderIds")
            items += page
            if len(page) < PAGE:
                break
            start += PAGE
    series_ids = sorted({item["SeriesId"] for item in items if item.get("Type") == "Episode" and item.get("SeriesId")})
    series = {}
    for begin in range(0, len(series_ids), 100):
        for item in paced(jf.items, series_ids[begin:begin + 100], "ProviderIds", ""):
            series[item["Id"]] = item
    found, left = traktsync.plays(items, series)
    wanted = traktsync.due(found, traktsync.Ledger(), watched)
    films = [play for play in wanted if "movie" in play.ref]
    by_ids = [play for play in wanted if "episode" in play.ref and play.ref["episode"].get("ids")]
    print("Jellyfin to Trakt: {} played films and episodes, {} titles ({} left out: no ids of their own, or no "
          "date)".format(len(items), len(found), left))
    print("  Trakt already has {}; the first sync would send {} films and {} episodes ({} by their own ids), "
          "in {} requests".format(len(found) - len(wanted), len(films), len(wanted) - len(films), len(by_ids),
                                  len(traktsync.batches(wanted))))
    if names:
        print("Would be marked in Jellyfin:")
        for mark in marks:
            print("  {}  {}  {}".format(trakt.stamp(mark.when)[:10], mark.item_id, mark.keys[0] if mark.keys else ""))
        print("Would be sent to Trakt:")
        for play in wanted:
            ref = play.ref
            if "movie" in ref:
                label = "{} ({})".format(ref["movie"].get("title"), ref["movie"].get("year", "?"))
            else:
                label = "{} {}x{:02d}".format(ref["show"].get("title"), ref["episode"]["season"], ref["episode"]["number"])
            print("  {}  {}".format(trakt.stamp(play.when)[:10], label))


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--refresh", action="store_true")
    group.add_argument("--plan", action="store_true")
    group.add_argument("--revoke", action="store_true")
    parser.add_argument("--list", action="store_true", help="with --plan: name what would be sent")
    args = parser.parse_args()
    env = read_env()
    if args.refresh:
        refresh(env)
    elif args.plan:
        plan(env, args.list)
    elif args.revoke:
        revoke(env)
    else:
        login(env)


if __name__ == "__main__":
    main()
