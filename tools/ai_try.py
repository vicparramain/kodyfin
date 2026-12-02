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
  python tools/ai_try.py [--dir folder] ask "text" [--dry]   Buscar's AI row: the checks that keep a
                                                         title local, the pre-filter, then the request
                                                         unless --dry, and the title recognised looked
                                                         up on TMDb and in the index
  python tools/ai_try.py [--dir folder] heuristic file   which queries of a file (one a line: "ask" or
                                                         "local", a space, the query; "#" for a note)
                                                         would go to Gemini: by their words, the
                                                         index's titles and TMDb's; no Gemini request
  python tools/ai_try.py [--dir folder] prompt daily|"text"   print what would be sent
  python tools/ai_try.py [--dir folder] couple "text" [--pool aisearch.json] [--dry]   ¿Qué vemos?: the request
                                                         on the prepared pool (--pool: a Kodi profile's,
                                                         read only; else Buscar's pool from the folder),
                                                         then the request unless --dry, its picks in threes

--model names another model than kodyfin.ai.DEFAULT_MODEL. --facts prints, under each reason, the card
it rests on and what the model wrote when the checks (kodyfin.reasons) changed it, and why.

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
from kodyfin import (ai, aisearch, dailyrows, discovery, jellyfin, quevemos, reasons, rows, searchpool,  # noqa: E402
                     serverindex, themes, tmdb)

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


def card(entry):
    """A title's card as one line, for --facts: what its reason may rest on."""
    shown = {name: entry[name] for name in ("minutes", "seasons", "episodes", "score", "best", "anime", "mini",
                                            "directors", "creators", "cast", "countries", "links") if entry.get(name)}
    text = json.dumps(shown, ensure_ascii=False)
    return text + (" · " + entry["premise"] if entry.get("premise") else "")


def explain(args, entry, written, shown, history, request=None):
    """Under a reason, with --facts: its card, and the model's own words when the checks changed them."""
    if not args.facts:
        return
    print("      card: " + card(entry))
    if written is not None and written != shown:
        check = reasons.Check(written, entry, history, request)
        print("      written: {!r} -> {}".format(written, check.ok() or "dropped ({})".format(check.why)))


def written_by(answer, name, first, entries):
    """{entry id: the reason as the model wrote it} of one of the answer's lists."""
    return {entry["id"]: reason for entry, reason in ai.numbered(answer.get(name), first, entries)}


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
    history = data.get("history") or []
    written = written_by(answer.data, "elegidas", 1, data["candidates"])
    print("Elegidas para ti ({}):".format(len(result["chosen"])))
    for pick in result["chosen"]:
        entry = titles[pick["id"]]
        print("  {} ({}, {}) · {}".format(entry["title"], entry["year"], ai.KIND_WORDS[entry["kind"]], pick["reason"]))
        explain(args, entry, written.get(pick["id"]), pick["reason"], history)
    if args.facts:
        chosen = {pick["id"] for pick in result["chosen"]}
        for item_id, reason in written.items():
            if item_id not in chosen:
                check = reasons.Check(reason, titles[item_id], history)
                print("  left out: {} · {!r} ({})".format(titles[item_id]["title"], reason, check.why or "a repeat"))
    written = written_by(answer.data, "motivos", len(themes.offered(data)) + 1, data["picks"])
    print("Carousel reasons ({} of {}):".format(len(result["reasons"]), len(data["picks"])))
    for item_id, reason in result["reasons"].items():
        print("  {} · {}".format(titles[item_id]["title"], reason))
        explain(args, titles[item_id], written.get(item_id), reason, history)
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
    """The Pool Buscar would build: the index's catalog, less what the daily input says was begun; with
    the index's titles by name and by IMDb id, as askai.Asker keeps them."""
    data = json.loads((folder / "ai-input.json").read_text(encoding="utf-8"))
    index = ready_index(folder, api)
    started = time.monotonic()
    try:
        views = api.views()
        hidden, skipped = rows.hidden_ids(views), rows.discovery_skip_ids(views)
        catalog = discovery.Catalog(index.catalog(), hidden, skipped)
        imdb_keys = index.imdb_keys()
    finally:
        index.close()
    built = time.monotonic()
    pool = ai.Pool(catalog, data["started"], data["disliked"], data["profile"], hidden, skipped)
    pool.title_names = aisearch.title_names(title.name for title in catalog.titles.values() if title.visible)
    pool.imdb_keys, pool.hidden, pool.skipped = imdb_keys, hidden, skipped
    print("pool: {} titles of {} ({:.2f} s for the catalog, {:.2f} s for the pool)".format(
        len(pool.keys), len(catalog.titles), built - started, time.monotonic() - built))
    return data, pool


def stays_local(text, pool, key):
    """Why a query stays away from Gemini ("words", "index" or "TMDb"; "" when it goes), and the
    seconds TMDb took."""
    if not aisearch.wants_ai(text):
        return "words", 0.0
    if aisearch.known_title(text, pool.title_names):
        return "index", 0.0
    if not key:
        return "", 0.0
    client = tmdb.Client(key, timeout=4)
    started = time.monotonic()
    try:
        return ("TMDb" if aisearch.famous_title(client.search_multi(text), text) else ""), time.monotonic() - started
    finally:
        client.close()


def cmd_heuristic(folder, env, args):
    api = client(env)
    _, pool = pool_for(folder, api)
    key = env.get("TMDB_API_KEY", "")
    print("| Query | Should | Its words | Index | TMDb | Asks Gemini |")
    print("|---|---|---|---|---|---|")
    wrong = 0
    for line in Path(args.text).read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        expected, _, text = line.partition(" ")
        why, _ = stays_local(text, pool, key)
        goes = not why
        wrong += goes != (expected == "ask")
        found = aisearch.cues(text)
        words = "no cue" if why == "words" else "opener" if found.opener else \
            "{} strong, {} relation".format(found.strong, found.relation)
        print("| {} | {} | {} | {} | {} | {}{} |".format(
            text, "ask" if expected == "ask" else "local", words, "a title" if why == "index" else "",
            "a title" if why == "TMDb" else "", "yes" if goes else "no",
            "" if goes == (expected == "ask") else " (unexpected)"))
    print("unexpected: {}".format(wrong))


def cmd_ask(folder, env, args):
    api = client(env)
    data, pool = pool_for(folder, api)
    started = time.monotonic()
    key = env.get("TMDB_API_KEY", "")
    why, checked = stays_local(args.text, pool, key)
    if why:
        print("stays local ({}), {:.2f} s".format(why, checked))
        return
    wish = aisearch.wish(pool, args.text)
    keys = pool.candidates(wish, ai.SHORT_POOL if wish.short else ai.ASK_CANDIDATES)
    if wish.short:  # as Buscar does: the runtimes of the likeliest, from the server, stay here
        asked, before = time.monotonic(), len(keys)
        keys = pool.short(keys, api)
        print("short: {} of {} kept, runtimes in {:.2f} s".format(len(keys), before, time.monotonic() - asked))
    carded = time.monotonic()
    candidates = aisearch.cards(pool, keys, wish, api)  # as Buscar does: each with its card from the server
    print("cards: {} of {} in {:.2f} s".format(sum(1 for entry in candidates if entry.get("premise") or entry.get("minutes")),
                                               len(candidates), time.monotonic() - carded))
    print("checks and pre-filter {:.2f} s (TMDb {:.2f} s); wish: kinds {}, genres {}, like {}, years {}, short {}; "
          "{} candidates".format(time.monotonic() - started, checked, wish.kinds, wish.genres,
                                 pool.catalog.titles[wish.like].name if wish.like else None, wish.years, wish.short,
                                 len(candidates)))
    if args.dry:
        for entry in candidates[:15]:
            print("  " + ai.line(entry))
        return
    gemini = ai.Client(env.get("GEMINI_API_KEY", ""), args.model, timeout=ai.ASK_TIMEOUT)
    try:
        reply = ai.ask(gemini, args.text, data["history"], candidates, wish=wish)
    except ai.AiError as error:
        sys.exit("Gemini: {} ({})".format(error.kind, error))
    finally:
        gemini.close()
    answer = reply.answer
    print("Gemini {}: {:.2f} s, {} tries, tokens {}".format(answer.model, answer.seconds, answer.tries, answer.usage))
    print("  pide {}, seguro {}, busca {}".format(answer.data.get("pide"), answer.data.get("seguro"),
                                                 json.dumps(answer.data.get("busca"), ensure_ascii=False)))
    print("  motivos as written: {}".format(" | ".join(str(pick.get("motivo")) for pick in answer.data.get("titulos") or [])))
    looked = time.monotonic()
    matches = aisearch.resolve(reply.guesses, pool.catalog, pool.imdb_keys,
                               (lambda: tmdb.Client(key, timeout=4)) if key else None) if reply.guesses else []
    result = aisearch.outcome(matches, reply.sure)
    print("{} in {:.2f} s".format(result.kind, time.monotonic() - looked))
    for match in matches:
        print("  {} ({}) · {}".format(match.name, match.year, "available as " + pool.catalog.titles[match.key].name
                                      if match.key else "not available"))
    texts = aisearch.Texts()
    for name, value in (("for_request", "Para «{request}»"), ("found", "Es esta: {title}"),
                        ("alike", "Parecidas a «{title}»"), ("which", "¿Es alguna de estas?"), ("which_one", "¿Es esta?")):
        setattr(texts, name, value)
    heads = aisearch.headlines(result, args.text, texts)
    print("top: {} | row: {}".format(heads.top, heads.row))
    written = written_by(answer.data, "titulos", 1, candidates)
    for pick in reply.picks:
        entry = pick["entry"]
        print("  {} ({}, {}) · {}".format(entry["title"], entry["year"], ai.KIND_WORDS[entry["kind"]], pick["reason"]))
        explain(args, entry, written.get(entry["id"]), pick["reason"], data["history"], args.text)
    print("total {:.2f} s from the request, the posters' request not counted".format(time.monotonic() - started))


def cmd_couple(folder, env, args):
    """¿Qué vemos? (kodyfin.ai.couple) as the plugin's window asks it, the server's titles alone: the request read
    locally, a length kept by the server's runtimes, the candidates' cards, then Gemini unless --dry."""
    api = client(env)
    if args.pool:
        stored = searchpool.read(str(args.pool))
        if not stored:
            sys.exit("no prepared pool in " + str(args.pool))
        pool = searchpool.SearchPool(*stored)
        history = pool.history
        print("pool: {} titles, prepared {}".format(len(pool.pooled), stored[0].get("day")))
    else:
        data, pool = pool_for(folder, api)
        history = data["history"]
    started = time.monotonic()
    wish = aisearch.wish(pool, args.text)
    limited = wish.short or wish.minutes
    keys = pool.candidates(wish, ai.SHORT_POOL if limited else ai.ASK_CANDIDATES)
    if limited:
        before = len(keys)
        keys = pool.short(keys, api, wish.minutes, wish.short)
        print("length: {} of {} kept".format(len(keys), before))
    candidates = aisearch.cards(pool, keys[:ai.ASK_CANDIDATES], wish, api)
    print("wish: kinds {}, genres {}, years {}, short {}, minutes {}; {} candidates in {:.2f} s".format(
        wish.kinds, wish.genres, wish.years, wish.short, wish.minutes, len(candidates), time.monotonic() - started))
    if args.dry:
        for entry in candidates[:15]:
            print("  " + ai.line(entry))
        return
    gemini = ai.Client(env.get("GEMINI_API_KEY", ""), args.model, timeout=ai.ASK_TIMEOUT)
    try:
        picks, answer = ai.couple(gemini, args.text, history, candidates, wish=wish)
    except ai.AiError as error:
        sys.exit("Gemini: {} ({})".format(error.kind, error))
    finally:
        gemini.close()
    print("Gemini {}: {:.2f} s, {} tries, tokens {}".format(answer.model, answer.seconds, answer.tries, answer.usage))
    written = written_by(answer.data, "titulos", 1, candidates)
    by_id = {pick["id"]: pick for pick in picks}
    for number, three in enumerate(quevemos.sets([pick["id"] for pick in picks]), 1):
        print("three {}:".format(number))
        for pick_id in three:
            entry, reason = by_id[pick_id]["entry"], by_id[pick_id]["reason"]
            print("  {} ({}, {}, {} min) · {}".format(entry["title"], entry["year"], ai.KIND_WORDS[entry["kind"]],
                                                     entry.get("minutes"), reason))
            explain(args, entry, written.get(entry["id"]), reason, history, args.text)


def cmd_prompt(folder, env, args):
    data = json.loads((folder / "ai-input.json").read_text(encoding="utf-8"))
    if args.text == "daily":
        system, prompt, schema = ai.daily_prompt(data)
    else:
        api = client(env)
        _, pool = pool_for(folder, api)
        wish = aisearch.wish(pool, args.text)
        keys = pool.candidates(wish, ai.SHORT_POOL if wish.short else ai.ASK_CANDIDATES)
        if wish.short:
            keys = pool.short(keys, api)
        system, prompt, schema = ai.ask_prompt(args.text, data["history"], aisearch.cards(pool, keys, wish, api),
                                               wish)
    print(system, "\n\n", prompt, "\n\n", json.dumps(schema, ensure_ascii=False), sep="")


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--dir", type=Path, default=DEFAULT_DIR)
    parser.add_argument("--model", default=None)
    parser.add_argument("--dry", action="store_true")
    parser.add_argument("--facts", action="store_true", help="each reason's card, and what the model wrote")
    parser.add_argument("--avoid", default="", help="names of the last days' themed rows, joined by |")
    parser.add_argument("--pool", type=Path, default=None, help="couple: a prepared aisearch.json, read only")
    parser.add_argument("command", choices=("index", "daily", "again", "ask", "heuristic", "prompt", "couple"))
    parser.add_argument("text", nargs="?", default="")
    args = parser.parse_args()
    args.dir.mkdir(parents=True, exist_ok=True)
    if REPO in args.dir.resolve().parents or args.dir.resolve() == REPO:
        sys.exit("keep the folder out of the repo: it holds the household's titles")
    env = read_env()
    {"index": cmd_index, "daily": cmd_daily, "again": cmd_again, "ask": cmd_ask, "heuristic": cmd_heuristic,
     "prompt": cmd_prompt, "couple": cmd_couple}[args.command](args.dir, env, args)


if __name__ == "__main__":
    main()
