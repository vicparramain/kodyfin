"""Try kodyfin's AI picks from the computer, with the real server and the real catalog.

Usage:
  python tools/ai_try.py [--dir folder] index            sync a server index into the folder
  python tools/ai_try.py [--dir folder] daily [--dry]    the daily rows and their AI input, then
                                                         the daily request (Elegidas para ti, the
                                                         picks' reasons and the themed rows)
                                                         unless --dry
  python tools/ai_try.py [--dir folder] again            the daily request again on the AI input
                                                         kept, with no new rows (--avoid "a|b":
                                                         the last days' theme names)
  python tools/ai_try.py [--dir folder] ask "text" [--dry]   Dime qué te apetece: the local
                                                         pre-filter, then the request unless --dry
  python tools/ai_try.py [--dir folder] prompt daily|"text"   print what would be sent

--model names another model than kodyfin.ai.DEFAULT_MODEL.

Everything stays in the folder (default: kodyfin-ai in the system's temporary folder), never in
the repo: the server index, the daily rows, the AI input and answers hold the household's titles.
The server is only read, with the dev login from .env (python tools/jellyfin_login.py); TMDb with
TMDB_API_KEY, Gemini with GEMINI_API_KEY, which is never printed. Each request without --dry
spends one of the free tier's daily quota, shared with the user's own use: keep them few.
"""

import argparse
import json
import sys
import tempfile
import time
from pathlib import Path

from devenv import REPO, read_env

sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))
from kodyfin import ai, dailyrows, discovery, jellyfin, rows, serverindex, themes  # noqa: E402

DEFAULT_DIR = Path(tempfile.gettempdir()) / "kodyfin-ai"


def client(env):
    base, token = env.get("JELLYFIN_URL", "").rstrip("/"), env.get("JELLYFIN_TOKEN", "")
    if not base or not token:
        sys.exit("JELLYFIN_URL or JELLYFIN_TOKEN is empty in .env: run python tools/jellyfin_login.py")
    api = jellyfin.Client(base, token, "", env.get("JELLYFIN_DEVICE_ID") or "kodyfin-dev", device="kodyfin dev computer",
                          client="kodyfin-dev")
    api.user_id = api.get("/Users/Me")["Id"]
    return api


def cmd_index(folder, env, args):
    api = client(env)
    started = time.monotonic()
    with serverindex.ServerIndex(str(folder / serverindex.FILENAME)) as index:
        summary = index.sync(api)
    print("index: {} libraries read whole, {} updated, {} items in {} requests, {:.0f} s".format(
        len(summary.built), len(summary.updated), summary.items, summary.requests, time.monotonic() - started))


def ready_index(folder, api):
    index = serverindex.open_ready(str(folder / serverindex.FILENAME), api)
    if not index:
        sys.exit("no server index in {}: run python tools/ai_try.py index first".format(folder))
    return index


def cmd_daily(folder, env, args):
    api = client(env)
    index = ready_index(folder, api)
    try:
        summary = dailyrows.make(api, index, str(folder / discovery.FILENAME), tmdb_key=env.get("TMDB_API_KEY", ""),
                                 tmdb_cache=str(folder / "tmdb.json"), log=print)
    finally:
        index.close()
    print("daily rows: {}; {} requests, {:.0f} s".format(
        ", ".join("{} {}".format(name, count) for name, count in summary.rows.items()), summary.requests,
        summary.seconds))
    data = summary.ai
    if args.avoid:  # the names of the last days' themed rows, as the service passes them on
        data["avoid"] = [name.strip() for name in args.avoid.split("|") if name.strip()]
    (folder / "ai-input.json").write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding="utf-8")
    print("AI input: {} history titles ({} rated), {} candidates ({} series), {} more for the themes ({} series), "
          "{} picks".format(len(data["history"]), sum(1 for entry in data["history"] if ai.rating_word(entry)),
                            len(data["candidates"]), sum(1 for entry in data["candidates"] if entry["kind"] == "Series"),
                            len(data.get("more") or []),
                            sum(1 for entry in data.get("more") or [] if entry["kind"] == "Series"), len(data["picks"])))
    if args.dry:
        return
    ask_daily(folder, env, args, data)


def ask_daily(folder, env, args, data):
    """The daily request on data (the AI input), printed and kept in the folder."""
    gemini = ai.Client(env.get("GEMINI_API_KEY", ""), args.model)
    try:
        result, answer = ai.daily(gemini, data)
    except ai.AiError as error:
        sys.exit("Gemini: {} ({})".format(error.kind, error))
    finally:
        gemini.close()
    print("Gemini {}: {:.2f} s, {} tries, tokens {}".format(answer.model, answer.seconds, answer.tries, answer.usage))
    titles = {entry["id"]: entry for entry in themes.offered(data) + data["picks"]}
    print("Elegidas para ti ({}):".format(len(result["chosen"])))
    for pick in result["chosen"]:
        entry = titles[pick["id"]]
        print("  {} ({}, {}) · {}".format(entry["title"], entry["year"], ai.KIND_WORDS[entry["kind"]], pick["reason"]))
    print("Carousel reasons ({} of {}):".format(len(result["reasons"]), len(data["picks"])))
    for item_id, reason in result["reasons"].items():
        print("  {} · {}".format(titles[item_id]["title"], reason))
    asked = answer.data.get("temas") or []
    print("Filas temáticas: {} kept of {} proposed ({})".format(
        len(result["themes"]), len(asked), ", ".join("{} titles".format(len(theme.get("titulos") or []))
                                                     for theme in asked if isinstance(theme, dict))))
    for theme in asked:
        if isinstance(theme, dict):
            print("  proposed: {} ({})".format(theme.get("nombre"), len(theme.get("titulos") or [])))
    for theme in result["themes"]:
        print("  {}{} · {} titles".format(theme["name"], " (short)" if theme.get("short") else "", len(theme["ids"])))
        for item_id in theme["ids"]:
            entry = titles[item_id]
            print("    {} ({}, {}) · {}".format(entry["title"], entry["year"], ai.KIND_WORDS[entry["kind"]],
                                             ", ".join(entry["genres"])))
    (folder / "ai-answer.json").write_text(json.dumps({"result": result, "answer": answer.data, "usage": answer.usage,
                                                       "seconds": answer.seconds}, ensure_ascii=False, indent=1),
                                           encoding="utf-8")


def cmd_again(folder, env, args):
    """The daily request again on the AI input kept in the folder, with no new rows."""
    data = json.loads((folder / "ai-input.json").read_text(encoding="utf-8"))
    if args.avoid:
        data["avoid"] = [name.strip() for name in args.avoid.split("|") if name.strip()]
    ask_daily(folder, env, args, data)


def pool_for(folder, api):
    """The Pool Buscar would build: the index's catalog, less what the daily input says was begun."""
    data = json.loads((folder / "ai-input.json").read_text(encoding="utf-8"))
    index = ready_index(folder, api)
    started = time.monotonic()
    try:
        views = api.views()
        hidden, skipped = rows.hidden_ids(views), rows.discovery_skip_ids(views)
        catalog = discovery.Catalog(index.catalog(), hidden, skipped)
    finally:
        index.close()
    built = time.monotonic()
    pool = ai.Pool(catalog, data["started"], data["disliked"], data["profile"], hidden, skipped)
    print("pool: {} titles of {} ({:.2f} s for the catalog, {:.2f} s for the pool)".format(
        len(pool.keys), len(catalog.titles), built - started, time.monotonic() - built))
    return data, pool


def cmd_ask(folder, env, args):
    api = client(env)
    data, pool = pool_for(folder, api)
    started = time.monotonic()
    wish = pool.wish(args.text)
    keys = pool.candidates(wish, ai.SHORT_POOL if wish.short else ai.ASK_CANDIDATES)
    if wish.short:  # as Buscar does: the runtimes of the likeliest, from the server, stay here
        asked, before = time.monotonic(), len(keys)
        keys = pool.short(keys, api)
        print("short: {} of {} kept, runtimes in {:.2f} s".format(len(keys), before, time.monotonic() - asked))
    candidates = pool.entries(keys, wish)
    print("wish: kinds {}, genres {}, like {}, years {}, short {}; {} candidates in {:.3f} s".format(
        wish.kinds, wish.genres, pool.catalog.titles[wish.like].name if wish.like else None, wish.years, wish.short,
        len(candidates), time.monotonic() - started))
    if args.dry:
        for entry in candidates[:15]:
            print("  " + ai.line(entry))
        return
    gemini = ai.Client(env.get("GEMINI_API_KEY", ""), args.model, timeout=ai.ASK_TIMEOUT)
    try:
        found, answer = ai.ask(gemini, args.text, data["history"], candidates)
    except ai.AiError as error:
        sys.exit("Gemini: {} ({})".format(error.kind, error))
    finally:
        gemini.close()
    print("Gemini {}: {:.2f} s, {} tries, tokens {}".format(answer.model, answer.seconds, answer.tries, answer.usage))
    for pick in found:
        entry = pick["entry"]
        print("  {} ({}, {}) · {}".format(entry["title"], entry["year"], ai.KIND_WORDS[entry["kind"]], pick["reason"]))


def cmd_prompt(folder, env, args):
    data = json.loads((folder / "ai-input.json").read_text(encoding="utf-8"))
    if args.text == "daily":
        system, prompt, schema = ai.daily_prompt(data)
    else:
        api = client(env)
        _, pool = pool_for(folder, api)
        wish = pool.wish(args.text)
        system, prompt, schema = ai.ask_prompt(args.text, data["history"], pool.entries(pool.candidates(wish), wish))
    print(system, "\n\n", prompt, "\n\n", json.dumps(schema, ensure_ascii=False), sep="")


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--dir", type=Path, default=DEFAULT_DIR)
    parser.add_argument("--model", default=None)
    parser.add_argument("--dry", action="store_true")
    parser.add_argument("--avoid", default="", help="names of the last days' themed rows, joined by |")
    parser.add_argument("command", choices=("index", "daily", "again", "ask", "prompt"))
    parser.add_argument("text", nargs="?", default="")
    args = parser.parse_args()
    args.dir.mkdir(parents=True, exist_ok=True)
    if REPO in args.dir.resolve().parents or args.dir.resolve() == REPO:
        sys.exit("keep the folder out of the repo: it holds the household's titles")
    env = read_env()
    {"index": cmd_index, "daily": cmd_daily, "again": cmd_again, "ask": cmd_ask,
     "prompt": cmd_prompt}[args.command](args.dir, env, args)


if __name__ == "__main__":
    main()
