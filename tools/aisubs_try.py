"""Try the AI subtitles from the computer: a real title's text track, translated by Gemini as the
service would (kodyfin.aisubs), with each request's tokens and time.

Usage:
  python tools/aisubs_try.py [--dir folder] find [--limit N]   titles that would offer it: no Spanish
                                                               subtitles, a text track in another
                                                               language (ids and counts only)
  python tools/aisubs_try.py [--dir folder] track <item_id>    fetch its source track (the server may
                                                               extract it first: minutes for a film)
  python tools/aisubs_try.py [--dir folder] translate <item_id> [--runs N] [--model M] [--dry]
                                                               translate it run by run, as playback
                                                               from the start would ask, N runs at
                                                               most (all by default); --dry prints the
                                                               first prompt's size only

Everything stays in the folder (default: kodyfin-aisubs in the system's temporary folder), never in
the repo: the cues and their translation are the title's. The server is only read, with the dev
login from .env (python tools/jellyfin_login.py); Gemini with GEMINI_API_KEY, never printed. Each
request spends the free tier's quota, shared with the user's own use of the key: keep them few.
"""

import argparse
import sys
import tempfile
import time
from pathlib import Path

from devenv import REPO, read_env

sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))
from kodyfin import ai, aisubs, jellyfin, subtitletext  # noqa: E402

DEFAULT_DIR = Path(tempfile.gettempdir()) / "kodyfin-aisubs"


def client(env):
    base, token = env.get("JELLYFIN_URL", "").rstrip("/"), env.get("JELLYFIN_TOKEN", "")
    if not base or not token:
        sys.exit("JELLYFIN_URL or JELLYFIN_TOKEN is empty in .env: run python tools/jellyfin_login.py")
    api = jellyfin.Client(base, token, "", env.get("JELLYFIN_DEVICE_ID") or "kodyfin-dev", device="kodyfin dev computer",
                          client="kodyfin-dev")
    api.user_id = api.get("/Users/Me")["Id"]
    return api


def kodi_like(source):
    """What Kodi would list of a source's subtitles when it plays it directly: its own tracks, as
    Kodi names them (language code, title)."""
    return [{"index": k, "language": stream.get("Language") or "", "name": stream.get("Title") or "",
             "isforced": bool(stream.get("IsForced"))}
            for k, stream in enumerate(s for s in source.get("MediaStreams") or [] if s.get("Type") == "Subtitle")]


def audio_language(source):
    audio = next((s for s in source.get("MediaStreams") or [] if s.get("Type") == "Audio"), None)
    return aisubs.tracks.language_of(audio) if audio else None


def cmd_find(folder, env, args):
    api = client(env)
    found = 0
    for view in api.views():
        kind = {"movies": "Movie", "tvshows": "Episode"}.get(view.get("CollectionType"))
        if not kind:
            continue
        items = api.get("/Items", userId=api.user_id, parentId=view["Id"], recursive="true", includeItemTypes=kind,
                        sortBy="Random", limit=args.limit, fields="MediaSources", enableImages="false",
                        enableUserData="false").get("Items", [])
        offered = []
        for item in items:
            source = subtitletext.media_source(item)
            track = aisubs.source_track(kodi_like(source), subtitletext.tracks(source), audio_language(source))
            if track:
                offered.append((item["Id"], source.get("Id"), track.index, track.language, track.codec,
                                (item.get("RunTimeTicks") or 0) // 600000000))
        found += len(offered)
        print("{} of {} {}s sampled would offer it".format(len(offered), len(items), kind.lower()))
        for entry in offered[:3]:
            print("   {} source {} track {} ({}, {}), {} min".format(*entry))
    print("{} in all".format(found))


def source_of(api, folder, item_id):
    """The full track the service would translate (kodyfin.subtitletext.first_full in source_order)."""
    item = api.item(item_id)
    source = subtitletext.media_source(item)
    server = subtitletext.tracks(source)
    if not aisubs.source_track(kodi_like(source), server, audio_language(source),
                               fullness={track.index: False for track in aisubs.to_check(server)}):
        sys.exit("this title has Spanish subtitles, or no text track to translate")
    started = time.monotonic()
    store = subtitletext.Store(str(folder / "subtitles"))
    try:
        found = subtitletext.first_full(api, store, item, source["Id"], aisubs.source_order(server, audio_language(source)))
    except subtitletext.SubtitleError as error:
        sys.exit("no source track ({}): {}".format(error.kind, error))
    track = next(track for track in server if track.index == found.index)
    print("source track {} ({}, {}): {} cues, {} characters, {:.1f} s".format(
        track.index, found.language, track.codec, len(found.cues), sum(len(cue.text) for cue in found.cues),
        time.monotonic() - started))
    return item, source, track, found


def cmd_track(folder, env, args):
    source_of(client(env), folder, args.item)


def cmd_translate(folder, env, args):
    api = client(env)
    item, source, track, found = source_of(api, folder, args.item)
    length = (item.get("RunTimeTicks") or 0) / 1e7
    store = aisubs.Store(str(folder / "aisubs"))
    key = store.key(item["Id"], source["Id"], track.index)
    translation = store.load(key, found.cues, length, found.language)
    title = aisubs.title_of(item)
    if args.dry:
        run = translation.run(0.0)
        system, prompt, _ = translation.prompt(run, title)
        print("first run: cues {} to {}; system {} characters, prompt {} characters".format(
            run.first + 1, run.first + run.count, len(system), len(prompt)))
        return
    key_value = env.get("GEMINI_API_KEY", "").strip()
    if not key_value:
        sys.exit("GEMINI_API_KEY is empty in .env")
    gemini = ai.Client(key_value, args.model, timeout=aisubs.TIMEOUT)
    totals = {"requests": 0, "prompt": 0, "output": 0, "seconds": 0.0, "missing": 0}
    position = 0.0
    try:
        while totals["requests"] < args.runs:
            run = translation.run(position, lead=float("inf"))
            if run is None:
                break
            system, prompt, schema = translation.prompt(run, title)
            try:
                answer = gemini.generate(system, prompt, schema, max_output=translation.max_output(run),
                                         budget=aisubs.BUDGET)
            except ai.AiError as error:
                print("cues {} to {}: no answer ({}): {}".format(run.first + 1, run.first + run.count, error.kind, error))
                if error.kind in (ai.ANSWER, ai.BLOCKED):
                    translation.broke(run)
                    continue
                break
            missing = translation.take(answer.data, run)
            totals["requests"] += 1
            totals["prompt"] += answer.usage["prompt"]
            totals["output"] += answer.usage["output"]
            totals["seconds"] += answer.seconds
            totals["missing"] += len(missing)
            print("cues {:>4} to {:>4} ({:>3}): {:5.1f} s, {:>6} tokens in, {:>6} out, {} left out, {} tries ({})".format(
                run.first + 1, run.first + run.count, run.count, answer.seconds, answer.usage["prompt"],
                answer.usage["output"], len(missing), answer.tries, answer.model))
            store.save(key, translation, answer.model)
            # Playback from the start: the next run is asked as soon as the pacing allows
            position = translation.cues[run.first].start
            time.sleep(aisubs.GAP)
    finally:
        gemini.close()
    path = store.write_srt(key, translation.srt())
    lines = sum(1 for index in translation.done if translation.done[index].count("\n") ==
                translation.cues[index].text.count("\n"))
    print("{} requests: {} tokens in, {} out, {:.1f} s of answers; {} of {} cues ({} kept their line count), "
          "{} left out once".format(totals["requests"], totals["prompt"], totals["output"], totals["seconds"],
                                    len(translation.done), len(translation.cues), lines, totals["missing"]))
    print("SRT: {}".format(path))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--dir", type=Path, default=DEFAULT_DIR)
    commands = parser.add_subparsers(dest="command", required=True)
    find = commands.add_parser("find")
    find.add_argument("--limit", type=int, default=60)
    track = commands.add_parser("track")
    track.add_argument("item")
    translate = commands.add_parser("translate")
    translate.add_argument("item")
    translate.add_argument("--runs", type=int, default=1000)
    translate.add_argument("--model", default=None)
    translate.add_argument("--dry", action="store_true")
    args = parser.parse_args()
    args.dir.mkdir(parents=True, exist_ok=True)
    {"find": cmd_find, "track": cmd_track, "translate": cmd_translate}[args.command](args.dir, read_env(), args)


if __name__ == "__main__":
    main()
