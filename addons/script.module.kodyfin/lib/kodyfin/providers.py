"""Where to watch a title in Spain, on the user's own services: TMDb's watch providers, as plain data for
Mi lista, the person page and Ajustes' Mis servicios.

The user's rules (30 November 2026): Jellyfin first, always; a title from elsewhere shows only when one of
the user's services has it (Mis servicios), and never one nobody can watch. So every offer goes through
mine(): the services the user has (Mis servicios: each switch, else on when its app is on the TV) and,
when Mostrar alquiler y compra is on, their rentals and purchases too.

TMDb's providers come from JustWatch, and TMDb's terms ask that JustWatch be credited as their source
wherever they show (Acerca de, Mi lista's hero, the person page and the dialog of a title from elsewhere).
Their logos are TMDb's (each provider's logo_path, served by its image CDN): they are given for this,
showing where a title is.

A title's offers are what one country offers of it, by kind: a subscription (flatrate), free, free with
ads, to rent or to buy. TMDb answers every country at once (/movie/{id}/watch/providers: up to 100 KB for
a popular film), so only Spain's are kept, in a cache in the plugin's profile (FILENAME): a person page's
titles for a week, Mi lista's own refreshed by the service once a day while Kodi is idle (with the
details its hero shows, about), never as a page loads; with the TV's apps and TMDb's logos of each
provider (catalog).

Kodyfin opens a title in its service's app through Kodi's StartAndroidActivity. TMDb gives no app's own id
for a title, so the apps with a search get it for the title's name, as each app's manifest accepts it
(checked on the apps' TV builds, November 2026):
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
home: falling back to just opening it needs nothing more. The other services' apps open at their home,
by their package, or found among the TV's apps by their name (installed: {package: label}, Kodi's
androidapp:// listing, which the service notes daily).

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
MONTH = 30 * 86400  # TMDb's list of providers, for their logos
KEEP = 600  # titles the cache keeps, the newest: Mi lista and a person page read it whole (60 KB or so)

# The kinds of offer, in the order a title's are taken: a subscription first, then free, free with ads,
# to rent and to buy (these two only with Mostrar alquiler y compra)
KINDS = ("flatrate", "free", "ads", "rent", "buy")
STORE = ("rent", "buy")
IMAGES = "https://image.tmdb.org/t/p/"
# The services' logos (TMDb's): a mark (30 to 34 px at 1080p, 1.06 with the focus's zoom) from TMDb's w92,
# which Kodi resizes once to MARK px as it caches it (kodyfin.kodiimage), twice the mark: the GUI only ever
# halves it, where w45 drawn at 32 was resampled to blur (the user on the TV, 1 December 2026); Ajustes' rows
# (44 px) take w92 as it is
LOGO_SIZE, LOGO_SIZE_LARGE, MARK = "w92", "w92", 64

# A title's offer: its kind, TMDb's provider, the service's name, TMDb's logo of the provider
Offer = namedtuple("Offer", "kind provider name logo")
# A service of Mis servicios: its key, name, TMDb's providers for Spain (its plans, and the store whose
# rentals play in its app), its Android packages (the TV's, first), what opens a title's search in it
# ({query}: the title, quoted; "" opens the app at its home), and which of its providers rent and sell.
# TMDb's discover matches a provider and a kind each on its own: Elysium, a subscription on Movistar
# Plus+ and for rent on Prime Video's store (10), came back for "Prime Video, subscription". So a store
# goes in a discover only with Mostrar alquiler y compra (discover_ids); Rakuten TV's 35 rents, sells and
# has free titles with ads, so it counts as one.
Service = namedtuple("Service", "key name providers packages link stores", defaults=((),))
SERVICES = (
    Service("netflix", "Netflix", (8, 1796, 175), ("com.netflix.ninja",), "nflx://www.netflix.com/search?q={query}"),
    Service("prime", "Prime Video", (119, 2100, 9, 10), ("com.amazon.amazonvideo.livingroom",),
            "https://app.primevideo.com/search?phrase={query}", (10,)),
    Service("disney", "Disney+", (337,), ("com.disney.disneyplus",), "https://www.disneyplus.com/search?q={query}"),
    Service("max", "HBO Max", (1899, 384), ("com.wbd.stream", "com.hbo.hbonow"), ""),
    Service("movistar", "Movistar Plus+", (2241, 149), ("es.plus.yomvi",), ""),
    Service("filmin", "Filmin", (63, 64), ("com.filmin.androidtv", "com.filmin.filmin"), ""),
    Service("skyshowtime", "SkyShowtime", (1773,), ("com.skyshowtime.skyshowtime.google",), ""),
    Service("appletv", "Apple TV", (350, 2), ("com.apple.atve.androidtv.appletv",), "", (2,)),
    Service("atresplayer", "atresplayer", (62,), ("com.a3.sgt",), ""),
    Service("rtve", "RTVE Play", (541,), ("com.rtve.rtveplay",), ""),
    Service("rakuten", "Rakuten TV", (35,), ("tv.wuaki.apptv", "tv.wuaki"), "", (35,)),
    Service("pluto", "Pluto TV", (300,), ("tv.pluto.android",), ""),
    Service("crunchyroll", "Crunchyroll", (283,), (), ""),
    Service("mubi", "MUBI", (11,), ("com.mubi",), ""),
)
_SERVICES = {service.key: service for service in SERVICES}
SERVICE_OF = {provider: service for service in SERVICES for provider in service.providers}
# Not a service: Amazon's and Apple's channels (a subscription inside another app) and JustWatch's own
LEFT_OUT = re.compile(r"amazon channel|apple tv channel|justwatch", re.IGNORECASE)


class Texts(object):
    """The lines about where to watch. English here; the plugin fills them from strings.po."""
    flatrate = "On {name}"
    free = "Free on {name}"
    ads = "Free with ads on {name}"
    rent = "To rent on {name}"
    buy = "To buy on {name}"
    also = "also {offer}"  # the next offer after the first: "también en alquiler en Prime Video"
    opens = "OK opens it in {name}"
    source = "Source: JustWatch"  # TMDb's terms: JustWatch credited wherever its data shows
    separator = " · "


# ----- what TMDb answers -------------------------------------------------------------------

def display_name(provider, name):
    """How a provider is named: its service's name, else TMDb's, without its plan ("with Ads")."""
    if provider in SERVICE_OF:
        return SERVICE_OF[provider].name
    return re.sub(r"\s+(standard\s+)?with\s+ads$", "", (name or "").strip(), flags=re.IGNORECASE)


def offers(answer, region=REGION):
    """A title's offers in region, from TMDb's watch providers (the answer of
    /movie/{id}/watch/providers, or the "watch/providers" block appended to a title's details): [Offer],
    the kinds in KINDS' order; within a kind the services of Mis servicios first, in its order, then TMDb's
    order for the region (display_priority). One per name and kind (Netflix and its plan with ads are
    one), channels and JustWatch's own left out."""
    found = ((answer or {}).get("results") or {}).get(region) or {}
    out, seen = [], set()
    order = {service.key: n for n, service in enumerate(SERVICES)}

    def rank(entry):
        service = SERVICE_OF.get(int(entry["provider_id"]))
        priority = entry.get("display_priority")
        return (order[service.key] if service else len(order), priority if isinstance(priority, int) else 999)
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
                out.append(Offer(kind, provider, name, entry.get("logo_path") or ""))
    return out


def packed(found):
    """Offers as the cache keeps them: [[kind, provider, name, logo]]."""
    return [[offer.kind, offer.provider, offer.name, offer.logo] for offer in found]


def unpacked(rows):
    """The cache's offers as [Offer] (an older entry has no logo); anything malformed left out."""
    out = []
    for row in rows or ():
        if isinstance(row, (list, tuple)) and len(row) in (3, 4) and row[0] in KINDS:
            try:
                out.append(Offer(row[0], int(row[1]), str(row[2]), str(row[3]) if len(row) == 4 else ""))
            except (TypeError, ValueError):
                continue
    return out


def catalog(*answers):
    """{provider id: logo path} of TMDb's lists of providers for a region (/watch/providers/movie and
    /tv): the logos of Mis servicios and of the services' marks."""
    logos = {}
    for answer in answers:
        for entry in (answer or {}).get("results") or ():
            if isinstance(entry, dict) and entry.get("provider_id") and entry.get("logo_path"):
                logos.setdefault(int(entry["provider_id"]), entry["logo_path"])
    return logos


def about(details, kind):
    """What Mi lista's hero shows of a title from elsewhere, from TMDb's details of a film (kind "Movie")
    or series in Spanish: its title, original title, year (a series' first and, once ended, last),
    length in minutes (a film's), genres, rating with its votes, overview, poster and backdrop."""
    details = details or {}
    movie = kind == "Movie"
    first_date = (details.get("release_date") if movie else details.get("first_air_date")) or ""
    last = "" if movie else details.get("last_air_date") or ""
    out = {
        "title": (details.get("title") if movie else details.get("name")) or "",
        "original": (details.get("original_title") if movie else details.get("original_name")) or "",
        "year": int(first_date[:4]) if first_date[:4].isdigit() else None,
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


# ----- Mis servicios -----------------------------------------------------------------------

def plain(text):
    """'Movistar Plus+' -> 'movistarplus': no case, accents, spaces or signs."""
    decomposed = unicodedata.normalize("NFKD", text or "")
    return re.sub(r"[\W_]+", "", "".join(ch for ch in decomposed if not unicodedata.combining(ch)).casefold())


def service(key):
    return _SERVICES.get(key)


def discover_ids(entry, rent_buy=False):
    """The providers of a service (Service) to ask TMDb's discover about: its plans, and its stores only with
    Mostrar alquiler y compra, as discover would otherwise take a film for rent there and on another
    service's plan for one on this service's plan."""
    return tuple(provider for provider in entry.providers if rent_buy or provider not in entry.stores)


def package_on_tv(entry, installed):
    """The package of a service's app on the TV (installed: {package: label}): one of its own, else an app
    named as the service (a label of its name, or with a short tail: "HBO Max TV"); None without one."""
    if not installed:
        return None
    for package in entry.packages:
        if package in installed:
            return package
    wanted = plain(entry.name)
    for package, label in sorted(installed.items()):
        name = plain(label)
        if len(wanted) >= 3 and (name == wanted or (name.startswith(wanted) and len(name) - len(wanted) <= 4)):
            return package
    return None


def parse_choices(text):
    """Mis servicios' switches as the plugin keeps them ("netflix:1,max:0"): {key: on}. A service without
    one follows its app (chosen)."""
    out = {}
    for part in (text or "").split(","):
        name, _, value = part.strip().partition(":")
        if name in _SERVICES and value in ("0", "1"):
            out[name] = value == "1"
    return out


def format_choices(choices):
    return ",".join("{}:{}".format(name, 1 if on else 0) for name, on in sorted(choices.items()) if name in _SERVICES)


def chosen(choices, installed):
    """The user's services: each by its switch (choices, parse_choices), else on when its app is on the TV
    (installed None: not known, the computer or before the service looked: none). A frozenset of keys."""
    return frozenset(entry.key for entry in SERVICES
                     if choices.get(entry.key, package_on_tv(entry, installed) is not None))


def mine(found, services, rent_buy=False):
    """The offers of the user's services (services: chosen's keys), their rentals and purchases only with
    Mostrar alquiler y compra (rent_buy); one per service and kind."""
    out, seen = [], set()
    for offer in found:
        entry = SERVICE_OF.get(offer.provider)
        if not entry or entry.key not in services or (offer.kind in STORE and not rent_buy):
            continue
        if (offer.kind, entry.key) not in seen:
            seen.add((offer.kind, entry.key))
            out.append(offer)
    return out


def logo_path(offer, logos=None):
    """The logo of an offer's service: its main provider's in TMDb's catalogue (logos: catalog), the same
    for each of its plans, else the one the offer came with."""
    entry = SERVICE_OF.get(offer.provider)
    if entry and logos:
        for provider in entry.providers:
            if logos.get(provider):
                return logos[provider]
    return offer.logo


def service_logo(entry, logos):
    """A service's logo path in TMDb's catalogue, or ""."""
    return next((logos[provider] for provider in entry.providers if (logos or {}).get(provider)), "")


def logo_url(path, size=None):
    """A logo by its TMDb path: a mark's (MARK px, resized once by Kodi's cache), or at one of TMDb's sizes."""
    if not path:
        return ""
    if size:
        return IMAGES + size + path
    from kodyfin import kodiimage  # only for the marks
    return kodiimage.wrap(IMAGES + LOGO_SIZE + path, MARK, MARK)


# ----- the lines ---------------------------------------------------------------------------

def first(found):
    """The offer a title is shown with: the first, or None when nothing offers it."""
    return found[0] if found else None


def second(found):
    """The next offer worth naming after the first: the first of another service."""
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
    """The hero's line: the first offer; "" when none (such a title does not show)."""
    offer = first(found)
    return line(offer, texts) if offer else ""


def also(found, texts):
    """'También en alquiler en Prime Video', or "" when only one service has it."""
    offer = second(found)
    return _upper_first(texts.also.format(offer=_lower_first(line(offer, texts)))) if offer else ""


def both(found, texts):
    """The dialog's line: 'En Netflix · en alquiler en Prime Video', or ""."""
    offer = first(found)
    if not offer:
        return ""
    after = second(found)
    return line(offer, texts) + (texts.separator + _lower_first(line(after, texts)) if after else "")


# ----- the apps ----------------------------------------------------------------------------

# The app that opens a service's titles: its package and its link to a title's search ("" for its home)
App = namedtuple("App", "key name package link")


def app_for(offer, installed=None):
    """The app that opens an offer: App, or None. Its service's app on the TV (installed: {package: label});
    with installed None (not known: the computer), its service's first package."""
    entry = SERVICE_OF.get(offer.provider)
    if not entry:
        return None
    if installed is None:
        return App(entry.key, entry.name, entry.packages[0], entry.link) if entry.packages else None
    package = package_on_tv(entry, installed)
    if not package:
        return None
    return App(entry.key, entry.name, package, entry.link if package in entry.packages else "")


def opener(found, installed=None):
    """(Offer, App) of the first offer whose app is on the TV, or (None, None)."""
    for offer in found:
        app = app_for(offer, installed)
        if app:
            return offer, app
    return None, None


def opens_line(found, installed, texts):
    """'OK la abre en Netflix', or "" when no app of the TV has it."""
    _, app = opener(found, installed)
    return texts.opens.format(name=app.name) if app else ""


def hint(found, installed, texts):
    """The hero's line under the plot: the next offer, what OK does, and the source TMDb's terms ask
    for: 'También en alquiler en Prime Video · OK la abre en Netflix · Fuente: JustWatch'."""
    if not found:
        return ""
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
    {"at": when looked, "installed": {package: label}}, "logos": {"at": when asked, "providers":
    {provider id: logo path}}}; empty parts when there is none yet."""
    try:
        with open(path, encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        data = {}
    if not isinstance(data, dict):
        data = {}
    return {part: data.get(part) if isinstance(data.get(part), dict) else {} for part in ("titles", "apps", "logos")}


def merge(path, titles=None, apps=None, logos=None, keep=KEEP):
    """Write what was just learnt into the cache, read again right before, so what another call wrote
    meanwhile stays: titles {key: entry} replace theirs, apps the TV's apps, logos TMDb's catalogue. The
    newest keep titles stay, and so do the ones in titles. Through a temporary file: a page may read it
    meanwhile."""
    data = load(path)
    if titles:
        data["titles"].update(titles)
        if len(data["titles"]) > keep:
            newest = sorted(data["titles"].items(), key=lambda pair: pair[1].get("at", 0), reverse=True)
            data["titles"] = dict(newest[:keep])
            data["titles"].update(titles)
    if apps is not None:
        data["apps"] = apps
    if logos is not None:
        data["logos"] = {"at": int(time.time()), "providers": {str(provider): path_ for provider, path_ in
                                                               logos.items()}}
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
    found = (cache.get("apps") or {}).get("installed")
    return found if isinstance(found, dict) else None


def logos_of(cache, now=None, fresh=None):
    """TMDb's logos of the providers ({provider id: path}) as last asked, or None; with fresh, None too
    once older than that."""
    logos = cache.get("logos") or {}
    found = logos.get("providers")
    if not isinstance(found, dict) or not found:
        return None
    if fresh is not None and not 0 <= (time.time() if now is None else now) - logos.get("at", 0) < fresh:
        return None
    return {int(provider): path_ for provider, path_ in found.items() if str(provider).isdigit()}
