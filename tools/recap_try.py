"""Try Ponme al día and ¿Qué me he perdido? from the computer, on the real server, read only.

Usage:
  python tools/recap_try.py [--dir folder] list                          Seguir viendo's titles, where
                                                                         each was left and its subtitles
  python tools/recap_try.py [--dir folder] recap N [--dry] [--prompt]    Ponme al día for title N of the list
  python tools/recap_try.py [--dir folder] missed N MINUTE [--dry] [--prompt]
                                                                         ¿Qué me he perdido? at a minute of
                                                                         title N's last item
  python tools/recap_try.py [--dir folder] xray N MINUTE [--dry] [--prompt]
                                                                         ¿Quién es este? at a minute of
                                                                         title N's last item
  python tools/recap_try.py [--dir folder] scene N "request" [--dry] [--prompt]
                                                                         Buscar una escena in title N's
                                                                         last item (Gemini only when no
                                                                         line holds the request)
  python tools/recap_try.py invented [--only recap,missed,xray,scene] [--record] [--dry] [--prompt]
                                                                         all four on the tests' invented
                                                                         series (tests/fixtures/
                                                                         recap_invented.json), whose text
                                                                         after the point has words no
                                                                         answer may hold; --record keeps
                                                                         Google's recap and missed answers
                                                                         as the tests' fixtures

--model names another model than kodyfin.ai.DEFAULT_MODEL. --dry builds the request and prints its
size without sending it; --prompt prints what would be sent.

The spoiler check: once Gemini answers, the words of its answer that the subtitles after the point
hold and the text sent does not are listed (the track is fetched whole, as the device keeps it):
any there is something the answer could only know from later, or made up.

Everything stays in the folder (default: kodyfin-recap in the system's temporary folder), never in
the repo: the subtitles and answers are the household's titles. The server is only read, with the
dev login from .env (python tools/jellyfin_login.py): the first request for a file's embedded track
makes it extract the file's text tracks (16 s for an episode, two minutes for a film), a read as any
Jellyfin app's; keep them few. Gemini with GEMINI_API_KEY, never printed; each request without --dry
spends one of the free tier's daily quota, shared with the user's own use.
"""

import argparse
import datetime
import json
import sys
import tempfile
import time
from pathlib import Path

from devenv import REPO, read_env

sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))
from kodyfin import ai, jellyfin, recap, scenes, subtitletext, xray  # noqa: E402

DEFAULT_DIR = Path(tempfile.gettempdir()) / "kodyfin-recap"
STOP = set(("a al algo ante antes así aun aunque bien cada casa cómo como con contra cual cuando de del desde donde "
            "dos el ella ellas ellos en entre era eres es esa ese eso esta este esto está están estás fue ha han hasta "
            "hay la las le les lo los más me mi mis mucho muy nada ni no nos o otra otro para pero poco por porque "
            "que qué se sé si sí sin sobre son su sus también te tiene tienen todo todos tu tú un una uno unos y ya "
            "yo the and you that this what with have for not are your was but they he she his her them will just "
            "dejaste dejasteis justo cuando mientras luego después tras ahora momento").split())


def client(env):
    base, token = env.get("JELLYFIN_URL", "").rstrip("/"), env.get("JELLYFIN_TOKEN", "")
    if not base or not token:
        sys.exit("JELLYFIN_URL or JELLYFIN_TOKEN is empty in .env: run python tools/jellyfin_login.py")
    api = jellyfin.Client(base, token, "", env.get("JELLYFIN_DEVICE_ID") or "kodyfin-dev", device="kodyfin dev computer",
                          client="kodyfin-dev")
    api.user_id = api.get("/Users/Me")["Id"]
    return api


def titles(api):
    """Seguir viendo's titles as the service prepares them: [(title id, kind, name, item)]."""
    found, seen = [], set()
    for item in api.resume(20) + api.next_up(20):
        kind = "series" if item.get("Type") == "Episode" else "movie"
        title = item.get("SeriesId") if kind == "series" else item.get("Id")
        if not title or title in seen:
            continue
        seen.add(title)
        found.append((title, kind, item.get("SeriesName") or item.get("Name") or "", item))
    return found


def point_of(api, title, kind, item):
    """(point, episodes) of a title."""
    if kind == "movie":
        return recap.movie_point(item), []
    episodes = api.get("/Shows/{}/Episodes".format(title), userId=api.user_id, fields="Overview", isMissing="false",
                       enableImages="false", enableUserData="true").get("Items", [])
    return recap.series_point(episodes, title), episodes


def cues_of(api, store, item_id):
    """The Subtitles of an item (fetched whole, as the device keeps it), or None without text."""
    item = api.item(item_id)
    started = time.monotonic()
    found, asked = recap.subtitles_for(api, store, item, None, recap.reading_order())
    if found is not None:
        print("  subtitles: {} in {:.1f} s ({} cues, {}, track {})".format("fetched" if asked else "kept",
                                                                          time.monotonic() - started, len(found.cues),
                                                                          found.language, found.index))
    return found


def cmd_list(api, folder, args):
    store = subtitletext.Store(str(folder / "subtitles"))
    for number, (title, kind, name, item) in enumerate(titles(api), 1):
        point, episodes = point_of(api, title, kind, item)
        source = subtitletext.media_source(api.item(point.item)) if point else None
        texts = [track.language or "?" for track in subtitletext.text_tracks(source) if not track.forced] if source else []
        where = ("{} S{}E{} {}".format(kind, point.season, point.episode, "end" if point.finished else
                                       "{:.0f} min".format(point.position / 60)) if kind == "series" else
                 "{} at {:.0f} min".format(kind, point.position / 60)) if point else "nothing seen"
        kept = "kept" if source and recap.subtitles_for(None, store, api.item(point.item), None, recap.reading_order(),
                                                        fetch=False)[0] else ""
        print("{:2}. {:32.32} {:24} last {} text {} {}".format(number, name, where,
                                                               (point.last_played if point else "")[:10], texts, kept))


def after_point(answer, sent, later):
    """Words of the answer that the text after the point holds and the text sent does not."""
    words = recap.source_words(" ".join(answer)) - recap.source_words(sent) - STOP
    later_words = recap.source_words(later)
    return sorted(word for word in words if word in later_words and len(word) >= 4)


FIXTURES = REPO / "tests" / "fixtures"


def sanitised(answer):
    """Google's answer without its request's own tokens, as check_gemini.py keeps them."""
    for candidate in answer.get("candidates") or []:
        for part in (candidate.get("content") or {}).get("parts") or []:
            part.pop("thoughtSignature", None)
    if "responseId" in answer:
        answer["responseId"] = "recorded"
    return answer


def ask(args, kind, system, prompt, schema, data, run, record=None):
    print("  sent: {:,} characters ({:,} of system), about {:,} tokens".format(len(prompt), len(system),
                                                                              (len(prompt) + len(system)) // 4))
    if args.prompt:
        print("----- system\n" + system + "\n----- prompt\n" + prompt + "\n-----")
    if args.dry:
        return None
    key = read_env().get("GEMINI_API_KEY", "").strip()
    if not key:
        sys.exit("GEMINI_API_KEY is empty in .env")
    gemini = ai.Client(key, args.model)
    if record:
        def recording(method, target, headers, body, send=gemini.transport):
            status, answer_headers, raw = send(method, target, headers, body)
            with open(record, "w", encoding="utf-8", newline="\n") as kept:
                kept.write(json.dumps(sanitised(json.loads(raw.decode("utf-8"))), ensure_ascii=False, indent=1) + "\n")
            return status, answer_headers, raw
        gemini.transport = recording
    try:
        paragraphs, dropped, answer = run(gemini, data)
    except ai.AiError as error:
        print("  FAILED: {} ({})".format(error.kind, error))
        return None
    finally:
        gemini.close()
    print("  {} with {}: {:.2f} s, {} tries; tokens in {}, out {}, thoughts {}; {} sentences dropped".format(
        kind, answer.model, answer.seconds, answer.tries, answer.usage["prompt"], answer.usage["output"],
        answer.usage["thoughts"], dropped))
    print("  raw: " + json.dumps(answer.data, ensure_ascii=False))
    for paragraph in paragraphs:
        print("\n  " + paragraph)
    print()
    return paragraphs


def cmd_recap(api, folder, args):
    store = subtitletext.Store(str(folder / "subtitles"))
    title, kind, name, item = titles(api)[int(args.n) - 1]
    point, episodes = point_of(api, title, kind, item)
    if not point:
        sys.exit("nothing seen of it")
    print("{}: {}".format(name, recap.point_key(point)))
    found = cues_of(api, store, point.item)
    data = recap.recap_input(point, episodes, found.cues if found else None)
    if not data:
        sys.exit("nothing to tell: no subtitles, and nothing seen before")
    system, prompt, schema = recap.recap_prompt(data)
    paragraphs = ask(args, "recap", system, prompt, schema, data, recap.recap)
    if paragraphs and found and not point.finished and data["text"]:
        later = recap.dialogue(found.cues, point.position, None)
        print("  after the point only: {}".format(after_point(paragraphs, prompt, later) or "nothing"))


def cmd_missed(api, folder, args):
    store = subtitletext.Store(str(folder / "subtitles"))
    title, kind, name, item = titles(api)[int(args.n) - 1]
    point, _ = point_of(api, title, kind, item)
    item_id = point.item if point else item["Id"]
    found = cues_of(api, store, item_id)
    if not found:
        sys.exit("no text subtitles")
    position = float(args.minute) * 60
    data = recap.missed_input(found.cues, position)
    print("{}: minute {} ({} characters of dialogue in the window)".format(name, args.minute, recap.spoken(data["text"])))
    if not data["text"]:
        print("  quiet: almost no dialogue, said without asking")
        return
    system, prompt, schema = recap.missed_prompt(data)
    paragraphs = ask(args, "missed", system, prompt, schema, data, recap.missed)
    if paragraphs:
        later = recap.dialogue(found.cues, position, None)
        print("  after the point only: {}".format(after_point(paragraphs, prompt, later) or "nothing"))


def ask_xray(args, cues, position, people, later=""):
    """¿Quién es este? at position: who is around, and what Gemini says of them (one request)."""
    found = xray.around(cues, position, people)
    print("  around minute {}: {}".format(int(position // 60), [(entry.character, entry.said, entry.score)
                                                                for entry in found] or "nobody named"))
    if not found:
        return
    data = xray.xray_input(cues, position, found, people)
    system, prompt, schema = xray.prompt(data)

    def run(gemini, data):
        texts, dropped, answer = xray.ask(gemini, data)
        told = ["{}: {}".format(data["characters"][number - 1]["name"], text) for number, text in sorted(texts.items())]
        return told, dropped, answer
    told = ask(args, "xray", system, prompt, schema, data, run)
    if told and later:
        print("  after the point only: {}".format(after_point(told, prompt, later) or "nothing"))


def ask_scene(args, cues, request, position):
    """Buscar una escena: the dialogue first; Gemini only when no line holds the request (one request)."""
    hits = scenes.local(cues, request)
    print("  {!r} read as {}; in the dialogue: {}".format(request, scenes.wanted(request), hits or "nothing"))
    if not hits:
        data = scenes.described(cues, request)
        system, prompt, schema = scenes.prompt(data)

        def run(gemini, data):
            found, answer = scenes.ask(gemini, data)
            return [str(index) for index in found], 0, answer
        found = ask(args, "scene", system, prompt, schema, data, run)
        hits = [int(index) for index in found or ()]
    for moment in scenes.moments(cues, hits, position):
        print("  {} {} {}".format(scenes.clock(moment.start + scenes.LEAD), "(ahead)" if moment.ahead else "",
                                  moment.line))


def cmd_xray(api, folder, args):
    store = subtitletext.Store(str(folder / "subtitles"))
    title, kind, name, item = titles(api)[int(args.n) - 1]
    point, _ = point_of(api, title, kind, item)
    item_id = point.item if point else item["Id"]
    found = cues_of(api, store, item_id)
    if not found:
        sys.exit("no text subtitles")
    position = float(args.minute) * 60
    print("{}: minute {}".format(name, args.minute))
    ask_xray(args, found.cues, position, api.item(item_id).get("People") or [],
             recap.dialogue(found.cues, position, None))


def cmd_scene(api, folder, args):
    store = subtitletext.Store(str(folder / "subtitles"))
    title, kind, name, item = titles(api)[int(args.n) - 1]
    point, _ = point_of(api, title, kind, item)
    item_id = point.item if point else item["Id"]
    found = cues_of(api, store, item_id)
    if not found:
        sys.exit("no text subtitles")
    print(name)
    ask_scene(args, found.cues, args.minute or "", point.position if point else 0.0)


INVENTED_PEOPLE = [  # the tests' invented cast (tests/test_xray.py's PEOPLE)
    {"Id": "xr-person-1", "Name": "Daniel Grau", "Role": "Tomás Arrieta", "Type": "Actor"},
    {"Id": "xr-person-2", "Name": "Lucía Ferrer", "Role": "Inés Salgado", "Type": "Actor"},
    {"Id": "xr-person-3", "Name": "Carmen Vidal", "Role": "Rosa (voice)", "Type": "GuestStar"},
    {"Id": "xr-person-4", "Name": "Iván Soler", "Role": "Marcos Elorza", "Type": "Actor"}]


def cmd_invented(args):
    """The four features on the invented series, live: the answers must not hold what comes after the point."""
    sample = json.loads((FIXTURES / "recap_invented.json").read_text(encoding="utf-8"))
    cues = [subtitletext.Cue(start, end, text) for start, end, text in sample["cues"]]
    only = set((args.only or "recap,missed,xray,scene").split(","))
    if "xray" in only:
        print("¿Quién es este? at 1830 s")
        ask_xray(args, cues, 1830.0, INVENTED_PEOPLE, recap.dialogue(cues, 1830.0, None))
    if "scene" in only:
        print("Buscar una escena")
        ask_scene(args, cues, "cuando encuentran algo escrito por su padre", sample["point"])
    if "recap" in only:
        point = recap.series_point(sample["episodes"], sample["series"]["Id"])
        data = recap.recap_input(point, sample["episodes"], cues)
        print("Ponme al día: {}".format(recap.point_key(point)))
        system, prompt, schema = recap.recap_prompt(data)
        leaked = [word for word in sample["after"] if word.lower() in prompt.lower()]
        print("  in the prompt from after the point: {}".format(leaked or "nothing"))
        paragraphs = ask(args, "recap", system, prompt, schema, data, recap.recap,
                         FIXTURES / "gemini_recap.json" if args.record else None)
        if paragraphs:
            said = [word for word in sample["after"] if word.lower() in " ".join(paragraphs).lower()]
            print("  in the answer from after the point: {}".format(said or "nothing"))
    if "missed" not in only:
        return
    found = recap.missed_input(cues, sample["point"])
    print("¿Qué me he perdido? at {} s".format(sample["point"]))
    system, prompt, schema = recap.missed_prompt(found)
    paragraphs = ask(args, "missed", system, prompt, schema, found, recap.missed,
                     FIXTURES / "gemini_missed.json" if args.record else None)
    if paragraphs:
        said = [word for word in sample["after"] if word.lower() in " ".join(paragraphs).lower()]
        print("  in the answer from after the point: {}".format(said or "nothing"))


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--dir", default=str(DEFAULT_DIR))
    parser.add_argument("--model", default=None)
    parser.add_argument("--dry", action="store_true")
    parser.add_argument("--prompt", action="store_true")
    parser.add_argument("--record", action="store_true")
    parser.add_argument("--only", default=None)
    parser.add_argument("command", choices=["list", "recap", "missed", "xray", "scene", "invented"])
    parser.add_argument("n", nargs="?")
    parser.add_argument("minute", nargs="?")
    args = parser.parse_args()
    if args.command == "invented":
        cmd_invented(args)
        return
    folder = Path(args.dir)
    folder.mkdir(parents=True, exist_ok=True)
    api = client(read_env())
    {"list": cmd_list, "recap": cmd_recap, "missed": cmd_missed, "xray": cmd_xray,
     "scene": cmd_scene}[args.command](api, folder, args)


if __name__ == "__main__":
    main()
