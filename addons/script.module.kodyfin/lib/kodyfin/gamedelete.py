"""Deleting a game from Juegos (docs/retro.md, Deleting a game): every file of it and nothing else.

A game is its index entry (kodyfin.games' make_index): its file and its other versions (another region,
a revision), each of which may be more than one file:
- a cue sheet (.cue, .gdi, .ccd) with the tracks it names beside it, and a .bin, .img or .iso of its name;
- an .m3u with the discs it lists, each with its own tracks;
- a game whose main file names its folder (ScummVM's .scummvm, Quake's pak0.pak): that folder, whole,
  when no other game lives in it;
- any other file alone (a ROM, a zip, an engine's .wad).
A version's folder left empty goes too; a system's folder never does.

Only what lies inside Juegos' own systems' folders is ever deleted (real paths, links followed: a sheet
naming ../../somewhere is ignored), never Juegos' own data (.kodyfin) nor another game's file. Copies of a
deleted file waiting where the intake looks (Juegos' top level, Download: the same name and size) go too,
or the intake would bring the game back. Kodi's saves (special://profile/games/<file name>_<CRC>) are
kept unless asked, so a game added again goes on where it was left.

No Kodi imports: the plugin deletes, the tests check it on fake folders."""

import json
import os
import shutil
from collections import namedtuple

from kodyfin import games

Plan = namedtuple("Plan", "files folders leftovers size")


def _real(path):
    return os.path.normcase(os.path.realpath(path))


def inside(folder, path):
    """Whether path lies inside folder (links followed), not folder itself."""
    folder, path = _real(folder), _real(path)
    try:
        return path != folder and os.path.commonpath([folder, path]) == folder
    except ValueError:  # another drive
        return False


def system_folder(root, path):
    """The system folder of Juegos a path lies in (its first folder under the root, a system's), or None:
    never the root itself, Juegos' own data (.kodyfin) nor a folder that is no system's."""
    if not inside(root, path):
        return None
    relative = os.path.relpath(_real(path), _real(root))
    first = relative.split(os.sep)[0]
    if first.startswith(".") or not games.folder_system(first):
        return None
    base = os.path.join(root, first)
    return base if inside(base, path) else None


def _game_folder(path, base):
    """The folder a game's generic main file stands for (ScummVM/<game>/x.scummvm, Quake/<game>/id1/pak0.pak),
    strictly inside its system's folder, or None."""
    folder = os.path.dirname(path)
    while os.path.basename(folder).lower() in games.GENERIC_FOLDERS and inside(base, os.path.dirname(folder)):
        folder = os.path.dirname(folder)
    return folder if inside(base, folder) else None


def _sheet_members(path, base, seen):
    """The files a sheet names (and, for an .m3u, its discs' own), existing, inside base."""
    found = []
    folder = os.path.dirname(path)
    for name in games.sheet_files(path):
        member = os.path.normpath(os.path.join(folder, name))
        key = _real(member)
        if key in seen or not os.path.isfile(member) or not inside(base, member):
            continue
        seen.add(key)
        found.append(member)
        if games.extension(member) in games.SHEETS:
            found.extend(_sheet_members(member, base, seen))
    return found


def version_files(root, path, others=()):
    """(files, folders) of one version of a game; ([], []) for a path outside Juegos' systems' folders.
    others: the real paths of every other game's files, which are never part of this one."""
    base = system_folder(root, path)
    if not base or not os.path.exists(path):
        return [], []
    name = os.path.basename(path)
    if games.extension(name) == ".scummvm" or games.stem_of(name).lower() in games.GENERIC:
        folder = _game_folder(path, base)
        if folder and not any(inside(folder, other) for other in others):
            return [], [folder]
    files = [path]
    seen = {_real(path)}
    if games.extension(name) in games.SHEETS:
        files += _sheet_members(path, base, seen)
        # A sheet stands for an image of its own name beside it, named or not (kodyfin.games.hidden_by_sheets)
        stem = games.stem_of(name).lower()
        folder = os.path.dirname(path)
        try:
            beside = os.listdir(folder)
        except OSError:
            beside = []
        for other in beside:
            candidate = os.path.join(folder, other)
            if games.extension(other) in (".bin", ".img", ".iso", ".sub") and games.stem_of(other).lower() == stem \
                    and _real(candidate) not in seen and os.path.isfile(candidate):
                seen.add(_real(candidate))
                files.append(candidate)
    return [file for file in files if _real(file) not in others or _real(file) == _real(path)], []


def _size(path):
    if os.path.isdir(path) and not os.path.islink(path):
        total = 0
        for folder, _, names in os.walk(path):
            for name in names:
                try:
                    total += os.path.getsize(os.path.join(folder, name))
                except OSError:
                    continue
        return total
    try:
        return os.path.getsize(path)
    except OSError:
        return 0


def _paths_of(game):
    paths = [game.get("path") or ""] + [variant[0] for variant in game.get("variants") or [] if variant]
    found = []
    for path in paths:
        if path and path not in found:
            found.append(path)
    return found


def leftovers(root, files, boxes=None):
    """Copies of deleted files waiting where the intake looks (kodyfin.games.inboxes: Juegos' top level and
    its folders that are no system's, and Download): the same name and the same size."""
    wanted = {}
    for file in files:
        try:
            wanted.setdefault(os.path.basename(file).lower(), set()).add(os.path.getsize(file))
        except OSError:
            continue
    if not wanted:
        return []
    found = []
    deleted = {_real(file) for file in files}
    for folder, depth, _ in (boxes if boxes is not None else games.inboxes(root)):
        if not os.path.isdir(folder):
            continue
        top = _real(folder) == _real(root)
        for current, names in games._candidates(root, folder, depth, top):
            for name in names:
                sizes = wanted.get(name.lower())
                path = os.path.join(current, name)
                if not sizes or _real(path) in deleted:
                    continue
                try:
                    if os.path.getsize(path) in sizes:
                        found.append(path)
                except OSError:
                    continue
    return found


def plan(root, game, index_games=(), boxes=None):
    """What deleting a game takes: Plan(files, folders, leftovers, size in bytes). index_games: every game
    of the index, so that no other game's file or folder is ever in it."""
    mine = set(_paths_of(game))
    others = set()
    for other in index_games:
        if other.get("key") == game.get("key"):
            continue
        for path in _paths_of(other):
            if path not in mine:
                others.add(_real(path))
    files, folders = [], []
    for path in _paths_of(game):
        version, whole = version_files(root, path, others)
        for file in version:
            if file not in files:
                files.append(file)
        for folder in whole:
            if folder not in folders:
                folders.append(folder)
    copies = leftovers(root, files, boxes)
    size = sum(_size(path) for path in files + folders)
    return Plan(files, folders, copies, size)


def apply(root, plan, remove=os.remove, rmtree=shutil.rmtree):
    """Delete what a plan holds; then the folders a version leaves empty, up to its system's folder (never
    that one). Returns (freed bytes, [paths that could not be deleted])."""
    freed, failed = 0, []
    parents = set()
    for path in plan.files + plan.leftovers:
        if path in plan.leftovers and not os.path.isfile(path):
            continue
        if path not in plan.leftovers and not system_folder(root, path):
            failed.append(path)
            continue
        size = _size(path)
        try:
            remove(path)
            if path not in plan.leftovers:
                freed += size
                parents.add(os.path.dirname(path))
        except OSError:
            failed.append(path)
    for folder in plan.folders:
        base = system_folder(root, folder)
        if not base or not inside(base, folder):
            failed.append(folder)
            continue
        size = _size(folder)
        try:
            rmtree(folder)
            freed += size
            parents.add(os.path.dirname(folder))
        except OSError:
            failed.append(folder)
    for folder in sorted(parents, key=len, reverse=True):
        base = system_folder(root, folder)
        while base and inside(base, folder):
            try:
                os.rmdir(folder)  # only when empty
            except OSError:
                break
            folder = os.path.dirname(folder)
    return freed, failed


# ----- Kodi's saves of a game ---------------------------------------------------------------------------

def save_folders(saves_root, kodi_paths):
    """Kodi's save folders of a game (special://profile/games/<file name>_<CRC of the path's last three
    parts>, kodyfin.games.newest_save): both its name and its CRC must match."""
    found = []
    try:
        names = os.listdir(saves_root)
    except OSError:
        return found
    for kodi_path in kodi_paths:
        from urllib.parse import unquote
        file_name = os.path.basename(unquote(kodi_path.replace("\\", "/").rstrip("/")))
        wanted = "{}_{:08x}".format(file_name, games.kodi_crc(games.save_key(kodi_path))).lower()
        for name in names:
            path = os.path.join(saves_root, name)
            if name.lower() == wanted and os.path.isdir(path) and path not in found:
                found.append(path)
    return found


# ----- the index and Juegos' rows ------------------------------------------------------------------------

def forget(index_path, key):
    """The service's index (games.json) without the game: True when it was there."""
    try:
        with open(index_path, encoding="utf-8") as handle:
            index = json.load(handle)
    except (OSError, ValueError):
        return False
    listed = index.get("games") or []
    kept = [game for game in listed if game.get("key") != key]
    if len(kept) == len(listed):
        return False
    index["games"] = kept
    with open(index_path + ".tmp", "w", encoding="utf-8") as handle:
        json.dump(index, handle, ensure_ascii=False)
    os.replace(index_path + ".tmp", index_path)
    return True


def size_text(total, mark=","):
    """A size as the household reads it: 0,3 MB, 12 MB, 1,2 GB."""
    megabytes = total / 1000.0 ** 2
    if megabytes >= 1000:
        return "{:.1f} GB".format(megabytes / 1000.0).replace(".", mark)
    if megabytes >= 10:
        return "{} MB".format(int(round(megabytes)))
    return "{:.1f} MB".format(max(megabytes, 0.1 if total else 0)).replace(".", mark)
