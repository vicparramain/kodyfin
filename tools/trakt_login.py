"""Trakt from the dev computer: its device login, and a dry run of the history catch-up.

Usage: python tools/trakt_login.py [--refresh | --plan [--list] | --revoke]

  (nothing)   Trakt's device login, as Ajustes runs it on Kodi: it prints Trakt's address and a
              code; approve it there with the account kodyfin uses. The token goes to .env
              (TRAKT_ACCESS_TOKEN, TRAKT_REFRESH_TOKEN, TRAKT_EXPIRES_AT) and is never printed.
  --refresh   renew the token once, with the Client ID alone, as the service does every few days
  --plan      read only: what the first catch-up would send, from Jellyfin's played films and
              episodes (JELLYFIN_TOKEN) against Trakt's own watched lists. --list names them too.
  --revoke    end the computer's session on Trakt and empty its lines in .env

Needs TRAKT_CLIENT_ID in .env (docs/trakt.md). Nothing here writes to Trakt's history or ratings,
and nothing to Jellyfin.
"""

import argparse
import sys
import time

from devenv import REPO, Jellyfin, read_env, set_env_value

sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))
from kodyfin import jellyfin, trakt, traktsync  # noqa: E402

VERSION = "dev"
PAGE = 500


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


def plan(env, names):
    """The catch-up's plan, read only: Jellyfin's plays as the service gathers them, against
    Trakt's lists, with an empty ledger (a device that has sent nothing)."""
    if not env.get("TRAKT_ACCESS_TOKEN"):
        sys.exit("No TRAKT_ACCESS_TOKEN in .env: log in first (python tools/trakt_login.py)")
    api = client(env, env["TRAKT_ACCESS_TOKEN"])
    watched = traktsync.Watched.from_trakt(api.watched("movies"), api.watched("shows"))
    server = Jellyfin(env)
    me = server.get("/Users/Me")
    jf = jellyfin.Client(server.base, server.token, me["Id"], server.device_id or "kodyfin-dev", device="dev")
    items = []
    for kind in ("Movie", "Episode"):
        start = 0
        while True:
            page = jf.played(kind, start, PAGE, None, "ProviderIds")
            items += page
            if len(page) < PAGE:
                break
            start += PAGE
    series_ids = sorted({item["SeriesId"] for item in items if item.get("Type") == "Episode" and item.get("SeriesId")})
    series = {}
    for begin in range(0, len(series_ids), 100):
        for item in jf.items(series_ids[begin:begin + 100], "ProviderIds", ""):
            series[item["Id"]] = item
    found, left = traktsync.plays(items, series)
    wanted = traktsync.due(found, traktsync.Ledger(), watched)
    films = [play for play in wanted if "movie" in play.ref]
    print("Jellyfin: {} played films and episodes, {} titles ({} without ids or a date)".format(
        len(items), len(found), left))
    print("Trakt already has {}; the first catch-up would send {} films and {} episodes, in {} requests".format(
        len(found) - len(wanted), len(films), len(wanted) - len(films), len(traktsync.batches(wanted))))
    if names:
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
