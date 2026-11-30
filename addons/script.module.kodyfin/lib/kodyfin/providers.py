"""Where to watch a title in Spain: TMDb's watch providers, as plain data for Mi lista and the person page.

TMDb's providers come from JustWatch, and TMDb's terms ask that JustWatch be credited as their source
wherever they show (Acerca de, Mi lista's hero, the person page and the dialog of a title not here).

A title's offers are what one country offers of it, by kind: a subscription (flatrate), free, free with
ads, to rent or to buy. TMDb answers every country at once (/movie/{id}/watch/providers: up to 100 KB for
a popular film), so only Spain's are kept, in a cache in the plugin's profile (FILENAME): a person page's
titles for a week, Mi lista's own refreshed by the service once a day while Kodi is idle (with the
details its hero shows, about), never as a page loads.

Kodyfin opens a title in its app (Netflix, Prime Video, Disney+) through Kodi's StartAndroidActivity.
TMDb gives no app's own id for a title, so each app gets its search for the title's name, as each app's
manifest accepts it (checked on the apps' TV builds, November 2026):
  - Netflix (com.netflix.ninja 11.0.1): its MainActivity takes nflx://www.netflix.com with any path,
    but https://www.netflix.com only for /title, /watch, /browse, /home and /deeplink: a VIEW of
    https://www.netflix.com/search?q= finds no activity and opens nothing, nflx://…/search?q= does.
    Netflix's own web pages send its Android app to nflx://www.netflix.com and the page's own path
    (their al:android:url: /title/<id>, and /search?q= through its sign-in).
  - Prime Video (com.amazon.amazonvideo.livingroom 6.24.13): IgnitionActivity takes any path of
    https://app.primevideo.com (and of watch.amazon.*).
  - Disney+ (com.disney.disneyplus 26.21.0): MainActivity takes any path of https://www.disneyplus.com
    and disneyplus://; Disney's own app links list a search route.
As each filter takes any path, the worst an app can do with a search it does not route is open at its
home: falling back to just opening it needs nothing more. Any other provider's app opens at its home,
found among the TV's apps by its name (installed: {package: label}, Kodi's androidapp:// listing, which
the service notes daily).

Pure: no Kodi.
"""

import json
import os
import re
import time
import unicodedata
import urllib.parse
from collections import namedtuple

REGION = "ES"
FILENAME = "watch.json"
WEEK = 7 * 86400  # how long a person page's titles keep what TMDb said
DAY = 86400  # Mi lista's own titles: the service asks again after a day
KEEP = 600  # titles the cache keeps, the newest: Mi lista and a person page read it whole (60 KB or so)

# The kinds of offer, in the order a title's are taken: a subscription first, then free, free with ads,
# to rent and to buy
KINDS = ("flatrate", "free", "ads", "rent", "buy")

Offer = namedtuple("Offer", "kind provider name")
# An app Kodyfin opens titles in: key, its name, the mark its cards carry (Mi lista), its Android package
# and what opens a title's search in it ({query}: the title, quoted)
App = namedtuple("App", "key name mark package link")
APPS = (
    App("netflix", "Netflix", "N", "com.netflix.ninja", "nflx://www.netflix.com/search?q={query}"),
    App("prime", "Prime Video", "PV", "com.amazon.amazonvideo.livingroom",
        "https://app.primevideo.com/search?phrase={query}"),
    App("disney", "Disney+", "D+", "com.disney.disneyplus", "https://www.disneyplus.com/search?q={query}"),
)
_APPS = {app.key: app for app in APPS}
# TMDb's providers (ids for Spain) that are one of APPS: Netflix and its plan with ads; Prime Video, its plan
# with ads and Amazon's store (rentals and purchases play in Prime Video); Disney+
PROVIDER_APPS = {8: "netflix", 1796: "netflix", 119: "prime", 2100: "prime", 9: "prime", 10: "prime", 337: "disney"}
# The names TMDb gives that read better otherwise
NAMES = {8: "Netflix", 1796: "Netflix", 119: "Prime Video", 2100: "Prime Video", 9: "Prime Video",
         10: "Prime Video", 337: "Disney+", 1899: "HBO Max", 2241: "Movistar Plus+", 149: "Movistar Plus+",
         350: "Apple TV", 2: "Apple TV", 64: "Filmin", 62: "Atresplayer", 541: "RTVE Play", 188: "YouTube"}
# Not an app of the TV: Amazon's and Apple's channels (a subscription inside another app) and JustWatch's own
LEFT_OUT = re.compile(r"amazon channel|apple tv channel|justwatch", re.IGNORECASE)
# The mark of an offer of another app: an arrow out (Mi lista's cards; the hero names the app)
OTHER = "other"


class Texts(object):
    """The lines about where to watch. English here; the plugin fills them from strings.po."""
    flatrate = "On {name}"
    free = "Free on {name}"
    ads = "Free with ads on {name}"
    rent = "To rent on {name}"
    buy = "To buy on {name}"
    also = "also {offer}"  # the next offer after the first: "también en alquiler en Prime Video"
    chip = "On {name}"  # a poster's chip, in capitals: EN NETFLIX
    nowhere = "Not available"
    nowhere_hint = "No app has it in Spain for now"
    opens = "OK opens it in {name}"
    source = "Source: JustWatch"  # TMDb's terms: JustWatch credited wherever its data shows
    separator = " · "


# ----- what TMDb answers -------------------------------------------------------------------

def display_name(provider, name):
    """How a provider is named: NAMES' word for it, else TMDb's, without its plan ("with Ads")."""
    if provider in NAMES:
        return NAMES[provider]
    return re.sub(r"\s+(standard\s+)?with\s+ads$", "", (name or "").strip(), flags=re.IGNORECASE)


def offers(answer, region=REGION):
    """A title's offers in region, from TMDb's watch providers (the answer of
    /movie/{id}/watch/providers, or the "watch/providers" block appended to a title's details): [Offer],
    the kinds in KINDS' order; within a kind Kodyfin's apps (APPS: the household's) first, then TMDb's
    order for the region (display_priority), so a film to rent on Apple TV and on Prime Video is said,
    marked and opened in Prime Video. One per name and kind (Netflix and its plan with ads are one),
    channels and JustWatch's own left out."""
    found = ((answer or {}).get("results") or {}).get(region) or {}
    out, seen = [], set()

    def rank(entry):
        priority = entry.get("display_priority")
        return (int(entry["provider_id"]) not in PROVIDER_APPS, priority if isinstance(priority, int) else 999)
    for kind in KINDS:
        entries = [entry for entry in found.get(kind) or () if isinstance(entry, dict) and entry.get("provider_id")]
        entries.sort(key=rank)
        for entry in entries:
            raw = entry.get("provider_name") or ""
            if LEFT_OUT.search(raw):
                continue
            provider = int(entry["provider_id"])
            name = display_name(provider, raw)
            if name and (kind, name) not in seen:
                seen.add((kind, name))
                out.append(Offer(kind, provider, name))
    return out


def packed(found):
    """Offers as the cache keeps them: [[kind, provider, name]]."""
    return [[offer.kind, offer.provider, offer.name] for offer in found]


def unpacked(rows):
    """The cache's offers as [Offer]; anything malformed left out."""
    out = []
    for row in rows or ():
        if isinstance(row, (list, tuple)) and len(row) == 3 and row[0] in KINDS:
            try:
                out.append(Offer(row[0], int(row[1]), str(row[2])))
            except (TypeError, ValueError):
                continue
    return out


def about(details, kind):
    """What Mi lista's hero shows of a title from elsewhere, from TMDb's details of a film (kind "Movie")
    or series in Spanish: its title, original title, year (a series' first and, once ended, last),
    length in minutes (a film's), genres, rating with its votes, overview, poster and backdrop."""
    details = details or {}
    movie = kind == "Movie"
    first = (details.get("release_date") if movie else details.get("first_air_date")) or ""
    last = "" if movie else details.get("last_air_date") or ""
    out = {
        "title": (details.get("title") if movie else details.get("name")) or "",
        "original": (details.get("original_title") if movie else details.get("original_name")) or "",
        "year": int(first[:4]) if first[:4].isdigit() else None,
        "end": int(last[:4]) if not movie and details.get("status") == "Ended" and last[:4].isdigit() else None,
        "runtime": int(details.get("runtime") or 0) if movie else 0,
        "genres": [genre.get("name") for genre in details.get("genres") or () if isinstance(genre, dict)
                   and genre.get("name")],
        "rating": float(details.get("vote_average") or 0),
        "votes": int(details.get("vote_count") or 0),
        "overview": (details.get("overview") or "").strip(),
        "poster": details.get("poster_path") or "",
        "backdrop": details.get("backdrop_path") or "",
    }
    return {name: value for name, value in out.items() if value not in (None, "", [], 0, 0.0)}


# ----- the lines ---------------------------------------------------------------------------

def first(found):
    """The offer a title is shown with: the first, or None when nothing offers it."""
    return found[0] if found else None


def second(found):
    """The next offer worth naming after the first: the first of another app."""
    if not found:
        return None
    return next((offer for offer in found[1:] if offer.name != found[0].name), None)


def line(offer, texts):
    """'En Netflix', 'En alquiler en Prime Video'..."""
    return getattr(texts, offer.kind).format(name=offer.name)


def _lower_first(text):
    return text[:1].lower() + text[1:]


def _upper_first(text):
    return text[:1].upper() + text[1:]


def where(found, texts):
    """The hero's line: the first offer, or that it is nowhere."""
    offer = first(found)
    return line(offer, texts) if offer else texts.nowhere


def also(found, texts):
    """'También en alquiler en Prime Video', or "" when only one app offers it."""
    offer = second(found)
    return _upper_first(texts.also.format(offer=_lower_first(line(offer, texts)))) if offer else ""


def both(found, texts):
    """The dialog's line: 'En Netflix · en alquiler en Prime Video'."""
    offer = first(found)
    if not offer:
        return texts.nowhere
    after = second(found)
    return line(offer, texts) + (texts.separator + _lower_first(line(after, texts)) if after else "")


def chip(found, texts, limit=None):
    """A person page's poster chip, in capitals: EN NETFLIX, or NO DISPONIBLE. Within limit characters
    (what the chip's pill holds): the app's name alone (MOVISTAR PLUS+), else cut with an ellipsis."""
    offer = first(found)
    text = (texts.chip.format(name=offer.name) if offer else texts.nowhere).upper()
    if limit and len(text) > limit and offer:
        text = offer.name.upper()
    if limit and len(text) > limit:
        text = text[:limit - 1].rstrip() + "…"
    return text


def mark(found):
    """The mark a card of Mi lista carries: N, PV or D+ as APPS' key for the first offer's app, OTHER for
    another app's, "" when nothing offers it."""
    offer = first(found)
    if not offer:
        return ""
    return PROVIDER_APPS.get(offer.provider) or OTHER


# ----- the apps ----------------------------------------------------------------------------

def plain(text):
    """'Movistar Plus+' -> 'movistarplus': no case, accents, spaces or signs."""
    decomposed = unicodedata.normalize("NFKD", text or "")
    return re.sub(r"[\W_]+", "", "".join(ch for ch in decomposed if not unicodedata.combining(ch)).casefold())


def app_for(offer, installed=None):
    """The app that opens an offer: App, or None. One of APPS, unless installed (the TV's apps,
    {package: label}) says it is not there; another provider's, an installed app of its name (no link:
    it opens at its home). installed None: not known (the computer, or before the service looked)."""
    key = PROVIDER_APPS.get(offer.provider)
    if key:
        app = _APPS[key]
        return app if installed is None or app.package in installed else None
    wanted = plain(offer.name)
    if not installed or len(wanted) < 3:
        return None
    for package, label in sorted(installed.items()):
        name = plain(label)
        if name == wanted or (name.startswith(wanted) and len(name) - len(wanted) <= 4):
            return App(package, label, OTHER, package, "")
    return None


def opener(found, installed=None):
    """(Offer, App) of the first offer whose app is on the TV, or (None, None)."""
    for offer in found:
        app = app_for(offer, installed)
        if app:
            return offer, app
    return None, None


def opens_line(found, installed, texts):
    """'OK la abre en Netflix', or "" when no app of the TV offers it."""
    _, app = opener(found, installed)
    return texts.opens.format(name=app.name) if app else ""


def hint(found, installed, texts):
    """The hero's line under the plot: the next offer, what OK does, and the source TMDb's terms ask
    for: 'También en alquiler en Prime Video · OK la abre en Netflix · Fuente: JustWatch'; for a title
    nothing offers, that no app has it."""
    if not found:
        return texts.separator.join((texts.nowhere_hint, texts.source))
    return texts.separator.join(part for part in (also(found, texts), opens_line(found, installed, texts),
                                                  texts.source) if part)


def launch(app, title):
    """Kodi's builtin that opens title in app: its search for the title where the app has one, else the
    app at its home. The title is quoted whole, so no comma or bracket reaches Kodi's parser."""
    if app.link:
        address = app.link.format(query=urllib.parse.quote(title or "", safe=""))
        return "StartAndroidActivity({},android.intent.action.VIEW,,{})".format(app.package, address)
    return "StartAndroidActivity({})".format(app.package)


def installed_apps(files):
    """{package: label} of Kodi's androidapp://sources/apps/ listing (Files.GetDirectory's files)."""
    out = {}
    for entry in files or ():
        path = (entry or {}).get("file") or ""
        package = path.rstrip("/").rsplit("/", 1)[-1]
        if path.startswith("androidapp://") and package:
            out[package] = (entry.get("label") or package).strip()
    return out


# ----- the cache ---------------------------------------------------------------------------

def key(kind, tmdb_id):
    """'Movie:550': a film or series by its type and TMDb id."""
    return "{}:{}".format(kind, tmdb_id)


def load(path):
    """The cache: {"titles": {key: {"at": when asked, "offers": [...], "about": {...}}}, "apps":
    {"at": when looked, "installed": {package: label}}}; empty parts when there is none yet."""
    try:
        with open(path, encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        data = {}
    if not isinstance(data, dict):
        data = {}
    titles = data.get("titles") if isinstance(data.get("titles"), dict) else {}
    apps = data.get("apps") if isinstance(data.get("apps"), dict) else {}
    return {"titles": titles, "apps": apps}


def merge(path, titles=None, apps=None, keep=KEEP):
    """Write what was just learnt into the cache, read again right before, so what another call wrote
    meanwhile stays: titles {key: entry} replace theirs, apps the TV's apps. The newest keep titles stay,
    and so do the ones in titles. Through a temporary file: a page may read it meanwhile."""
    data = load(path)
    if titles:
        data["titles"].update(titles)
        if len(data["titles"]) > keep:
            newest = sorted(data["titles"].items(), key=lambda pair: pair[1].get("at", 0), reverse=True)
            data["titles"] = dict(newest[:keep])
            data["titles"].update(titles)
    if apps is not None:
        data["apps"] = apps
    folder = os.path.dirname(path)
    if folder:
        os.makedirs(folder, exist_ok=True)
    temporary = "{}.{}.tmp".format(path, os.getpid())
    with open(temporary, "w", encoding="utf-8") as stored:
        json.dump(data, stored, ensure_ascii=False, separators=(",", ":"))
    os.replace(temporary, path)
    return data


def entry(offers_found, details=None, now=None):
    """A title's entry in the cache: when asked, its offers, and the details Mi lista's hero shows."""
    out = {"at": int(time.time() if now is None else now), "offers": packed(offers_found)}
    if details:
        out["about"] = details
    return out


def known(cache, title_key, now=None, fresh=WEEK):
    """A title's offers ([Offer]) when the cache has them fresh enough, else None."""
    found = (cache.get("titles") or {}).get(title_key)
    if not isinstance(found, dict):
        return None
    now = time.time() if now is None else now
    if not 0 <= now - found.get("at", 0) < fresh:
        return None
    return unpacked(found.get("offers"))


def installed_of(cache):
    """The TV's apps as the service last noted them ({package: label}), or None when it never could."""
    apps = cache.get("apps") or {}
    found = apps.get("installed")
    return found if isinstance(found, dict) else None
