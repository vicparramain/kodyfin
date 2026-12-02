"""How long the plugin's calls take, measured on the computer, as Kodi runs them on the TV.

Usage: python tools/perf.py routes [--runs N] [--fresh] [--files] [--cold] [--services netflix,prime] [route ...]
       python tools/perf.py profile <route>     (cProfile of one call, its 30 slowest functions)
       python tools/perf.py compare <folder> [--runs N] [--cold] [--services netflix,prime] [route ...]
                                                 (an older copy of the add-ons, such as git archive's, and
                                                 this one in turns; --services: Mis servicios' switches on
                                                 for the calls, as Seguir viendo's other services need them,
                                                 whatever the desktop Kodi has)
       python tools/perf.py daily [--fresh] [--memory] [--services netflix,prime]   (the service's daily
                                                 rows: their longest stretch of CPU between two pauses, their
                                                 memory; with the user's services' titles, kodyfin.outside:
                                                 Mis servicios' as the desktop Kodi has them, or these)
       python tools/perf.py aipool [--runs N]   (Buscar's AI row: its pool built from the server
                                                 index, or read from the file daily prepares)
       python tools/perf.py search [--runs N] [--cold] [--services netflix,prime] [query ...]   (Buscar's
                                                 search: its library rows alone, as before, and with the user's
                                                 services' titles after them; --cold: where to watch them asked
                                                 of TMDb each time)

Kodi starts a new Python interpreter for every plugin call (reuselanguageinvoker is off: see
plugin.video.kodyfin's addon.xml), so each row of Inicio pays its imports again. This runs
plugin.video.kodyfin's router outside Kodi, each call in a fresh interpreter under
-X importtime, with stub Kodi modules, against a copy of the desktop Kodi's plugin profile (the
server index, the daily rows, the caches) and its login. It reads the server, never writes to it,
and prints timings and counts only: never the login, never what the server answered.

Per route, the best of the runs (ms: the code does the same each time, the machine's noise varies;
the CPU is their mean, as Windows counts it in 15.6 ms ticks): the whole call from the interpreter's start to the
listing; the CPU it took on top of a call that does nothing (action=noop: the interpreter and
the router's imports, shown first), every thread counted, as on the TV a call is bound by its CPU,
the network aside; the imports (-X importtime's own times: the router's, then those made on the way); the
requests (how many, and the time the network took, connecting included, overlapping requests
counted once); the profile files read (how many, their size, the time in json.load). --files
lists the lazy imports and the files of each route. After: what the call did once its listing was
done (Kodi shows the row meanwhile: router.AFTER_LISTING, such as the person page's where to watch),
its CPU counted with the rest. Kept: how many runs listed from what the plugin kept of the page or row
(resources/lib/fastpage.py, kodyfin.pagecache), as default.py tries first: the first run of a route
keeps it, so the others are its warm openings; --cold empties the kept listings before each run. A route is a plugin query string; by default,
Inicio's rows in the order they load, then a movie's and a series' page with their rows.

The PC is several times faster than the Streamer: compare routes with each other, and a route
before and after a change.
"""

# Only what every interpreter has loaded already: the child's own imports must not hide the
# router's (-X importtime counts a module where it is first imported)
import os
import sys
import time

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
# The add-ons measured: this checkout's, or another copy's (compare: an export of an older commit)
CODE = os.environ.get("KODYFIN_PERF_CODE") or REPO
PLUGIN = os.path.join(CODE, "addons", "plugin.video.kodyfin")
MODULE = os.path.join(CODE, "addons", "script.module.kodyfin", "lib")
LOGIN = ("server_url", "token", "user_id", "device_id")
SETTINGS_KEPT = LOGIN + ("tmdb_key", "ai_on", "hidden_libraries", "services", "rent_buy")
ENV_PREFIX = "KODYFIN_PERF_"


def profile_copy():
    import tempfile
    return os.path.join(tempfile.gettempdir(), "kodyfin-perf-profile")


def kodi_profile():
    """The desktop Kodi's plugin profile (Microsoft Store Kodi)."""
    import glob
    local = os.environ.get("LOCALAPPDATA", "")
    packages = sorted(glob.glob(os.path.join(local, "Packages", "XBMCFoundation.Kodi_*")))
    if not packages:
        sys.exit("No Kodi from the Microsoft Store found on this computer")
    return os.path.join(packages[0], "LocalCache", "Roaming", "Kodi", "userdata", "addon_data", "plugin.video.kodyfin")


def copy_profile(fresh=False):
    """A copy of the plugin's profile, so the calls may write their caches without touching Kodi's.
    Its settings.xml (the login) stays where it is: read_settings reads Kodi's own."""
    import shutil
    target = profile_copy()
    if fresh or not os.path.exists(target):
        shutil.rmtree(target, ignore_errors=True)
        shutil.copytree(kodi_profile(), target, ignore=shutil.ignore_patterns("settings.xml"))
    return target


def read_settings(profile=None):
    """The login and the few settings the calls read, from the desktop Kodi's plugin settings."""
    import xml.etree.ElementTree as ET
    root = ET.parse(os.path.join(kodi_profile(), "settings.xml")).getroot()
    values = {node.get("id"): node.text or "" for node in root.iter("setting")}
    if not all(values.get(key) for key in LOGIN[:3]):
        sys.exit("The desktop Kodi's plugin has no login: sign in there first")
    return {key: values.get(key, "") for key in SETTINGS_KEPT}


def default_routes(profile):
    """Inicio's rows in the order the skin loads them (Rows.xml: the carousel and the first five at
    once, then each as the focus comes near), then a movie's and a series' page with their rows."""
    import json
    routes = ["row=pick&w=1&list=5050&ai=1", "row=apps&v=1", "row=continue&refresh=1", "row=top10&w=1&list=5300",
              "row=chosen&w=1&list=5350&ai=1", "row=because&w=1&list=5400", "row=theme&n=1&w=1&list=5360&ai=1",
              "row=recommended&w=1&list=5500", "row=latest_movies&w=1&list=5100", "row=latest_shows&w=1&list=5200",
              "row=theme&n=2&w=1&list=5370&ai=1", "row=genres", "row=unwatched&w=1&list=5700",
              "row=theme&n=3&w=1&list=5380&ai=1", "row=saga&w=1&list=5800", "row=libraries&shown="]

    def cached(name):
        try:
            with open(os.path.join(profile, "pages", name + ".json"), encoding="utf-8") as stored:
                return json.load(stored)
        except (OSError, ValueError):
            return None
    views = cached("views") or []
    movies = next((view for view in views if view.get("CollectionType") == "movies"), None)
    if movies:
        routes.append("row=library&id={}&kind=movies&w=1&list=6000".format(movies["Id"]))
    movie = next((item for item in (cached("latest_movies") or {}).get("items") or [] if item.get("Type") == "Movie"),
                 None)
    if movie:
        routes += ["page=item&id={}&t=1".format(movie["Id"]), "row=cast&id={}".format(movie["Id"]),
                   "row=saga&id={}".format(movie["Id"]), "row=similar&id={}".format(movie["Id"])]
    series = next((item for item in (cached("latest_shows") or {}).get("items") or [] if item.get("Type") == "Series"),
                  None)
    if series:
        routes += ["page=item&id={}&kind=series&t=1".format(series["Id"]), "row=seasons&id={}".format(series["Id"])]
    if movies:
        routes.append("page=library&id={}&t=1".format(movies["Id"]))
    routes.append("page=mylist&t=1")
    return routes


# ----- one call, in its own interpreter ------------------------------------------------------

def install_stubs(profile, settings):
    """Kodi's modules, as little as the router needs, made of builtins only."""
    module_type = type(sys)

    def module(name, **attributes):
        made = module_type(name)
        made.__dict__.update(attributes)
        sys.modules[name] = made
        return made

    class Tag(object):
        def __getattr__(self, name):
            return lambda *args, **kwargs: None

    class ListItem(object):
        def __init__(self, label="", label2="", path="", offscreen=False):
            self.label, self.props, self.art = label, {}, {}

        def setArt(self, art):
            self.art.update(art)

        def setProperties(self, values):
            self.props.update(values)

        def setProperty(self, key, value):
            self.props[key] = value

        def getProperty(self, key):
            return self.props.get(key, "")

        def setLabel2(self, label):
            pass

        def getVideoInfoTag(self):
            return Tag()

        def setInfo(self, *args, **kwargs):
            pass

    class Window(object):
        def __init__(self, window_id=0):
            self.props = {}

        def setProperty(self, key, value):
            self.props[key] = value

        def getProperty(self, key):
            return self.props.get(key, "")

        def clearProperty(self, key):
            self.props.pop(key, None)

    class Addon(object):
        def __init__(self, addon_id=None):
            pass

        def getSetting(self, key):
            return settings.get(key, "")

        def setSetting(self, key, value):
            settings[key] = value

        def getSettingBool(self, key):
            return settings.get(key, "true") == "true"

        def getLocalizedString(self, string_id):
            return ""

        def getAddonInfo(self, key):
            return {"profile": profile, "version": "0.1.0", "id": "plugin.video.kodyfin", "path": PLUGIN}.get(key, "")

    class Dialog(object):
        def __getattr__(self, name):
            return lambda *args, **kwargs: None

    listed = []

    class Monitor(object):
        def waitForAbort(self, seconds=0):
            return False

    module("xbmc", LOGDEBUG=0, LOGINFO=1, LOGWARNING=2, LOGERROR=3, log=lambda message, level=1: None,
           getInfoLabel=lambda label: "", getCondVisibility=lambda condition: False,
           executebuiltin=lambda command, wait=False: BUILTINS.append(command), sleep=lambda ms: None,
           getLanguage=lambda form=0, region=False: "es", ISO_639_1=1, Monitor=Monitor)
    module("xbmcaddon", Addon=Addon)
    module("xbmcgui", ListItem=ListItem, Window=Window, Dialog=Dialog, NOTIFICATION_INFO="info",
           NOTIFICATION_WARNING="warning")
    module("xbmcplugin", SORT_METHOD_NONE=0, setContent=lambda handle, content: None,
           addSortMethod=lambda handle, method: None, setProperty=lambda handle, key, value: None,
           setPluginCategory=lambda handle, name: None, setResolvedUrl=lambda *args: None,
           addDirectoryItems=lambda handle, items, total=0: listed.extend(items),
           addDirectoryItem=lambda handle, url, item, isFolder=False, totalItems=0: listed.append(url),
           # When Kodi has the listing: what the call does after it (router.AFTER_LISTING) is not waited for
           endOfDirectory=lambda handle, succeeded=True, cacheToDisc=True, updateListing=False:
           LISTED.append(time.perf_counter()))
    module("xbmcvfs", translatePath=lambda path: profile + os.sep if path.startswith(
        "special://profile/addon_data/plugin.video.kodyfin") else path, exists=os.path.exists)
    return listed


LISTED = []  # when the call ended its listing (endOfDirectory)
BUILTINS = []  # what the call asked Kodi to run (fastpage's background refresh)


def one(profile, query):
    """Child: one call; its measures go to stdout as key=value lines, after the call. Markers on
    stderr split -X importtime's lines into the harness's, the router's and the route's own."""
    started = time.perf_counter()
    settings = {key[len(ENV_PREFIX):].lower(): value for key, value in os.environ.items()
                if key.startswith(ENV_PREFIX) and key != ENV_PREFIX + "CODE"}
    listed = install_stubs(profile, settings)
    sys.path[:0] = [PLUGIN, MODULE]
    network, opened, parsed = [], [], []
    watch_requests(network)
    sys.stderr.write("perf-mark router\n")
    sys.stderr.flush()
    before_import = time.perf_counter()
    argv = ["plugin://plugin.video.kodyfin/", "1", "?" + query]
    # As default.py does: a kept page or row lists from its file (fastpage), anything else goes on
    watch_files(profile, opened, parsed)
    try:
        from resources.lib import fastpage
    except ImportError:  # an older copy of the add-ons (compare's before), from before kept listings
        fastpage = None
    kept = fastpage.attempt(argv) if fastpage else False
    imported = time.perf_counter()
    if not kept:
        if query.startswith("row=apps"):
            from resources.lib import appsrow as router  # default.py's way for Inicio's apps, without the router
        else:
            from resources.lib import router
        imported = time.perf_counter()
        sys.stderr.write("perf-mark route\n")
        sys.stderr.flush()
        router.run(argv)
    done = time.perf_counter()
    sys.stderr.write("perf-mark end\n")
    sys.stderr.flush()
    listed_at = LISTED[0] if LISTED else done
    measures = {"cpu": time.process_time(), "total": listed_at - started, "after": done - listed_at,
                "setup": before_import - started,
                "router": imported - before_import,
                "route": done - imported, "requests": len(network), "network": union(network),
                "files": len(opened), "bytes": sum(size for _, size in opened), "json": sum(parsed),
                "items": len(listed), "kept": 1 if kept else 0,
                "refresh": 1 if any("action=refresh" in command for command in BUILTINS) else 0}
    for key, value in measures.items():
        print("{}={}".format(key, value))
    if os.environ.get("KODYFIN_PERF_FILES_SHOWN"):
        for path, size in opened:
            print("file={}|{}".format(os.path.relpath(path, profile), size))


def watch_requests(network):
    """Every HTTP request's span, from its sending to the end of its body: kodyfin.transport and
    http.client are wrapped as they are first imported (they load only when a request goes out)."""
    finder = next(entry for entry in sys.meta_path if getattr(entry, "__name__", "") == "PathFinder")

    def patch_transport(made):
        send, answer = made.Connection.request, made.Connection.getresponse

        def request(self, *args, **kwargs):
            self._perf_started = time.perf_counter()
            return send(self, *args, **kwargs)

        def getresponse(self, *args, **kwargs):
            try:
                return answer(self, *args, **kwargs)  # the body comes with it
            finally:
                network.append((getattr(self, "_perf_started", time.perf_counter()), time.perf_counter()))
        made.Connection.request, made.Connection.getresponse = request, getresponse

    def patch(client):
        send, answer, read = client.HTTPConnection.request, client.HTTPConnection.getresponse, \
            client.HTTPResponse.read

        def request(self, *args, **kwargs):
            self._perf_started = time.perf_counter()
            return send(self, *args, **kwargs)

        def getresponse(self, *args, **kwargs):
            response = answer(self, *args, **kwargs)
            response._perf_started = getattr(self, "_perf_started", time.perf_counter())
            return response

        def read_body(self, *args, **kwargs):
            body = read(self, *args, **kwargs)
            if not args and not kwargs and hasattr(self, "_perf_started"):
                network.append((self._perf_started, time.perf_counter()))
            return body
        client.HTTPConnection.request, client.HTTPConnection.getresponse = request, getresponse
        client.HTTPResponse.read = read_body

    class Finder(object):
        @staticmethod
        def find_spec(name, path=None, target=None):
            if name not in ("http.client", "kodyfin.transport"):
                return None
            spec = finder.find_spec(name, path)
            if spec is None:
                return None
            run = spec.loader.exec_module

            def exec_module(made):
                run(made)
                (patch if name == "http.client" else patch_transport)(made)
            spec.loader.exec_module = exec_module
            return spec
    sys.meta_path.insert(0, Finder)


def watch_files(profile, opened, parsed):
    """The profile's files the call reads (count and size) and the time json.load takes on them."""
    import builtins
    original_open = builtins.open

    def counting_open(file, mode="r", *args, **kwargs):
        if isinstance(file, (str, os.PathLike)) and str(file).startswith(profile) and "r" in mode \
                and "+" not in mode:
            try:
                opened.append((str(file), os.path.getsize(file)))
            except OSError:
                pass
        return original_open(file, mode, *args, **kwargs)

    builtins.open = counting_open

    class JsonWatch(object):
        """json.load timed once json is imported (by the router: a kept listing never imports it)."""
        @staticmethod
        def find_spec(name, path=None, target=None):
            if name != "json":
                return None
            finder = next(entry for entry in sys.meta_path if getattr(entry, "__name__", "") == "PathFinder")
            spec = finder.find_spec(name, path)
            if spec is None:
                return None
            run = spec.loader.exec_module

            def exec_module(made):
                run(made)
                timed(made)
            spec.loader.exec_module = exec_module
            return spec

    def timed(made):
        original_load = made.load

        def load(*args, **kwargs):
            begun = time.perf_counter()
            try:
                return original_load(*args, **kwargs)
            finally:
                parsed.append(time.perf_counter() - begun)
        made.load = load
    if "json" in sys.modules:
        timed(sys.modules["json"])
    else:
        sys.meta_path.insert(0, JsonWatch)


def union(spans):
    """Seconds covered by any of the spans."""
    covered, end = 0.0, None
    for start, stop in sorted(spans):
        if end is None or start > end:
            covered += stop - start
            end = stop
        elif stop > end:
            covered += stop - end
            end = stop
    return covered


# ----- the parent ------------------------------------------------------------------------------

def import_times(stderr):
    """(router's imports, the route's own imports) in seconds, from -X importtime's self times,
    and the route's own imported modules."""
    part, totals, names = None, {"router": 0, "route": 0}, []
    for line in stderr.splitlines():
        if line.startswith("perf-mark "):
            part = line.split()[1]
            continue
        if part in totals and line.startswith("import time:"):
            fields = line[len("import time:"):].split("|")
            try:
                totals[part] += max(int(fields[0]), 0)  # threads importing at once can make it negative
            except ValueError:  # the header line
                continue
            if part == "route":
                names.append(fields[2].strip())
    return totals["router"] / 1e6, totals["route"] / 1e6, names


def run_route(profile, settings, query, show_files=False, code=None, cold=False):
    import subprocess
    if cold:  # every kept listing gone: the call makes its page from the server (kodyfin.pagecache)
        import shutil
        shutil.rmtree(os.path.join(profile, "pages", "fast"), ignore_errors=True)
        try:  # and a grid's titles worked out by the last call, which another opening serves again (grid_again)
            os.remove(os.path.join(profile, "pages", "grid.json"))
        except OSError:
            pass
    env = dict(os.environ)
    if code:
        env["KODYFIN_PERF_CODE"] = code
    env.update({ENV_PREFIX + key.upper(): value for key, value in settings.items()})
    if show_files:
        env["KODYFIN_PERF_FILES_SHOWN"] = "1"
    started = time.perf_counter()
    done = subprocess.run([sys.executable, "-X", "importtime", os.path.abspath(__file__), "one", profile, query],
                          capture_output=True, text=True, env=env, cwd=REPO, encoding="utf-8", errors="replace")
    wall = time.perf_counter() - started
    if done.returncode != 0:
        tail = [line for line in done.stderr.splitlines() if not line.startswith(("import time:", "perf-mark"))]
        raise RuntimeError("\n".join(tail[-8:]))
    measures, files = {}, []
    for line in done.stdout.splitlines():
        key, _, value = line.partition("=")
        if key == "file":
            files.append(value)
        elif key:
            measures[key] = float(value)
    measures["router_imports"], measures["route_imports"], measures["lazy"] = import_times(done.stderr)
    measures["wall"] = wall
    measures["file_list"] = files
    return measures


def services_on(settings, keys):
    """Mis servicios' switches of these services on for the calls (--services), the desktop Kodi's
    own settings left as they are."""
    if keys:
        settings["services"] = ",".join("{}:1".format(key) for key in keys.split(",") if key)
    return settings


def routes(argv):
    runs, fresh, chosen, show, cold, services = 5, False, [], False, False, ""
    args = iter(argv)
    for arg in args:
        if arg == "--runs":
            runs = int(next(args))
        elif arg == "--services":
            services = next(args)
        elif arg == "--fresh":
            fresh = True
        elif arg == "--files":
            show = True
        elif arg == "--cold":
            cold = True
        else:
            chosen.append(arg)
    profile = copy_profile(fresh)
    settings = services_on(read_settings(profile), services)
    chosen = chosen or default_routes(profile)
    print("{:<40} {:>6} {:>5} {:>6} {:>5} {:>10} {:>11} {:>6} {:>5} {:>6} {:>5}".format(
        "route (best of {}, ms{})".format(runs, ", cold" if cold else ""), "call", "cpu", "import", "lazy",
        "requests", "files", "json", "items", "after", "kept"))
    # What every call pays before its route: the interpreter, the stubs and the router's imports
    baseline = sum(run_route(profile, settings, "action=noop")["cpu"] for _ in range(runs)) / runs
    print("{:<40} {:>6} {:5.0f}  (subtracted from cpu below)".format("action=noop: start and router imports", "",
                                                                     baseline * 1000))
    totals, cpus = [], []
    for query in chosen:
        try:
            run_route(profile, settings, query)  # a first run warms the server's and the disk's caches
            measured = [run_route(profile, settings, query, show, cold=cold) for _ in range(runs)]
        except RuntimeError as error:
            print("{:<40} failed: {}".format(short(query), error))
            continue

        def median(key):  # the best run: the code is the same each time, the machine's noise is not
            return min(m[key] for m in measured)
        cpu = sum(m["cpu"] for m in measured) / len(measured)  # a mean: Windows counts CPU in 15.6 ms ticks
        totals.append(median("total"))
        cpus.append(cpu - baseline)
        print("{:<40} {:6.0f} {:5.0f} {:6.0f} {:5.0f} {:>3} {:6.0f} {:>3} {:6.0f}K {:6.1f} {:5.0f} {:6.0f} {:>5}".format(
            short(query), median("total") * 1000, (cpu - baseline) * 1000, median("router_imports") * 1000,
            median("route_imports") * 1000, int(median("requests")), median("network") * 1000, int(median("files")),
            median("bytes") / 1024, median("json") * 1000, median("items"), median("after") * 1000,
            "{}/{}".format(sum(int(m.get("kept", 0)) for m in measured), len(measured))))
        if show:
            print("    lazy imports: " + ", ".join(name for name in measured[-1]["lazy"] if "." not in name or
                                                   name.startswith("kodyfin."))[:400])
            print("    files: " + ", ".join(measured[-1]["file_list"])[:400])
    print("{} calls, {:.0f} ms in all; their own CPU {:.0f} ms, plus {:.0f} ms each to start (as in Kodi, each call"
          " in its own interpreter)".format(len(totals), sum(totals) * 1000, sum(cpus) * 1000, baseline * 1000))


def compare(argv):
    """The same routes with an older copy of the add-ons (before: a folder holding its addons/, such
    as git archive's) and this checkout's, run in turns so the machine's load weighs on both alike:
    the mean CPU and the best call of each."""
    before, rest = argv[0], argv[1:]
    runs, chosen, cold, services = 8, [], False, ""
    args = iter(rest)
    for arg in args:
        if arg == "--runs":
            runs = int(next(args))
        elif arg == "--services":
            services = next(args)
        elif arg == "--cold":
            cold = True
        else:
            chosen.append(arg)
    profile = copy_profile()
    settings = services_on(read_settings(profile), services)
    chosen = ["action=noop"] + (chosen or default_routes(profile))
    print("{:<40} {:>13} {:>13} {:>13}".format("route (CPU: mean of {}; call: best)".format(runs), "cpu before/now",
                                               "call before/now", "imports b/now"))
    sums = {"before": 0.0, "now": 0.0}
    for query in chosen:
        measured = {"before": [], "now": []}
        try:
            for name, code in (("before", before), ("now", None)):  # warm both: .pyc files, the server
                run_route(profile, settings, query, code=code)
            for _ in range(runs):
                for name, code in (("before", before), ("now", None)):
                    measured[name].append(run_route(profile, settings, query, code=code, cold=cold))
        except RuntimeError as error:
            print("{:<40} failed: {}".format(short(query), error))
            continue

        def mean(name, key):
            return sum(m[key] for m in measured[name]) / len(measured[name]) * 1000

        def best(name, key):
            return min(m[key] for m in measured[name]) * 1000

        def imports(name):
            return mean(name, "router_imports") + mean(name, "route_imports")
        if query != "action=noop":
            sums["before"] += mean("before", "cpu")
            sums["now"] += mean("now", "cpu")
        print("{:<40} {:6.0f} {:6.0f} {:6.0f} {:6.0f} {:6.0f} {:6.0f}".format(
            short(query), mean("before", "cpu"), mean("now", "cpu"), best("before", "total"), best("now", "total"),
            imports("before"), imports("now")))
    print("CPU of the {} routes in all: {:.0f} ms before, {:.0f} ms now (each call's start included)".format(
        len(chosen) - 1, sums["before"], sums["now"]))


def short(query):
    """The query without its ids, which say nothing in a table."""
    parts = []
    for part in query.split("&"):
        key, _, value = part.partition("=")
        if key in ("w", "ai", "t", "refresh", "list"):
            continue
        parts.append(key + "=…" if key in ("id", "series", "season") else part)
    return "&".join(parts)[:40]


def profile_route(query):
    """cProfile of one call in this interpreter: where its time goes."""
    import cProfile
    import pstats
    profile = copy_profile()
    install_stubs(profile, read_settings(profile))
    sys.path[:0] = [PLUGIN, MODULE]
    profiler = cProfile.Profile()
    profiler.enable()
    from resources.lib import router
    router.run(["plugin://plugin.video.kodyfin/", "1", "?" + query])
    profiler.disable()
    pstats.Stats(profiler).sort_stats(os.environ.get("KODYFIN_PERF_SORT", "cumulative")).print_stats(30)


# ----- the service's daily work ----------------------------------------------------------------

class Stretches(object):
    """A pause() for the service's background work that notes the CPU this thread spent between two
    of its calls (time.thread_time: a request's wait does not count) and where each stretch ended:
    the longest stretch is how long a user coming back waits before the work gives way."""

    def __init__(self):
        self.last_cpu, self.last_wall, self.stretches, self.calls = None, None, [], 0

    def __call__(self):
        import traceback
        cpu, wall = time.thread_time(), time.perf_counter()
        if self.last_cpu is not None:
            here = [frame for frame in traceback.extract_stack()[:-1] if "kodyfin" in frame.filename]
            where = " < ".join("{}:{}".format(os.path.basename(frame.filename), frame.lineno)
                               for frame in reversed(here[-3:]))
            self.stretches.append((cpu - self.last_cpu, wall - self.last_wall, where))
        self.calls += 1
        self.last_cpu, self.last_wall = time.thread_time(), time.perf_counter()
        return False

    def report(self, label):
        self.stretches.sort(reverse=True)
        cpu = sum(stretch[0] for stretch in self.stretches)
        print("{}: {} pauses, {:.0f} ms of CPU in all".format(label, self.calls, cpu * 1000))
        for spent, wall, where in self.stretches[:6]:
            print("  {:7.0f} ms CPU ({:7.0f} ms wall) before {}".format(spent * 1000, wall * 1000, where))


AIPOOL_QUERIES = ("terror japonés", "algo para ver esta noche", "una comedia romántica de los noventa")


def aipool_one(profile, mode):
    """Child: Buscar's AI row's pool in a fresh interpreter, built from the server index as Buscar did
    before (mode "built": its views from the profile's copy, where Buscar asked the server) or read from
    the file the service prepares ("prepared"); then each query's local work (the candidates and their
    entries), and for the first one the cards a built pool asks the server for. key=value lines."""
    started = time.perf_counter()
    sys.path[:0] = [MODULE]
    import json
    from kodyfin import ai, aisearch, discovery, jellyfin, rows, searchpool, serverindex
    imported = time.perf_counter()
    settings = {key[len(ENV_PREFIX):].lower(): value for key, value in os.environ.items()
                if key.startswith(ENV_PREFIX) and key != ENV_PREFIX + "CODE"}
    api = jellyfin.Client(settings["server_url"], settings["token"], settings["user_id"],
                          settings["device_id"] or "kodyfin", device="Kodi")
    with open(os.path.join(profile, "pages", "views.json"), encoding="utf-8") as stored:
        hidden = set(rows.hidden_ids(json.load(stored)))
    if mode == "prepared":
        pool, why = searchpool.load(os.path.join(profile, searchpool.FILENAME), serverindex.fingerprint(api), hidden)
        if pool is None:
            sys.exit("no prepared pool ({}): run python tools/perf.py daily first".format(why))
        names, imdb_keys = pool.lookup(), pool.imdb_keys()
    else:
        given = (ai.read(os.path.join(profile, ai.FILENAME)) or {}).get("input") or {}
        index = serverindex.open_ready(os.path.join(profile, serverindex.FILENAME))
        with open(os.path.join(profile, "pages", "views.json"), encoding="utf-8") as stored:
            skipped = rows.discovery_skip_ids(json.load(stored))
        catalog = discovery.Catalog(index.catalog(), hidden, skipped)
        imdb_keys = index.imdb_keys()
        index.close()
        pool = ai.Pool(catalog, given.get("started") or (), given.get("disliked") or (), given.get("profile") or {},
                       hidden, skipped)
        names = aisearch.title_names(title.name for title in catalog.titles.values() if title.visible)
    built = time.perf_counter()
    local, network = 0.0, 0.0
    for number, query in enumerate(AIPOOL_QUERIES):
        moment = time.perf_counter()
        wish = aisearch.wish(pool, query)
        keys = pool.candidates(wish, ai.ASK_CANDIDATES)
        if number == 0:  # the cards: read from the file, or asked of the server (two requests of 100)
            asking = time.perf_counter()
            entries = aisearch.cards(pool, keys, wish, api)
            network += time.perf_counter() - asking
        else:
            entries = pool.entries(keys, wish)
        local += time.perf_counter() - moment
    print("imports={}\npool={}\nrequests={}\ncards={}\ntitles={}\ncarded={}\nnames={}\nimdb={}".format(
        imported - started, built - imported, local, network, len(pool.keys),
        sum(1 for entry in entries if entry.get("premise")), len(names), int(bool(imdb_keys))))


def aipool(argv):
    """Buscar's AI row's pool before and now, each mode in a fresh interpreter, in turns: built from the
    server index in Buscar, or read from the file the service's daily pass prepares (python tools/perf.py
    daily makes it in the profile's copy). The best of the runs."""
    import subprocess
    runs = int(argv[argv.index("--runs") + 1]) if "--runs" in argv else 5
    profile = copy_profile()
    settings = read_settings(profile)
    env = dict(os.environ)
    env.update({ENV_PREFIX + key.upper(): value for key, value in settings.items()})
    measured = {"built": [], "prepared": []}
    for _ in range(runs + 1):  # the first run of each warms the disk's cache and the .pyc files
        for mode in measured:
            done = subprocess.run([sys.executable, os.path.abspath(__file__), "aipool-one", profile, mode],
                                  capture_output=True, text=True, env=env, cwd=REPO, encoding="utf-8",
                                  errors="replace")
            if done.returncode != 0:
                sys.exit(done.stderr.strip().splitlines()[-1] if done.stderr.strip() else "aipool-one failed")
            measured[mode].append({key: float(value) for key, _, value in
                                   (line.partition("=") for line in done.stdout.splitlines()) if key})
    print("{:<10} {:>8} {:>8} {:>10} {:>12} {:>7} {:>7}  (best of {}, ms)".format(
        "pool", "imports", "pool", "requests", "of which", "titles", "carded", runs))
    for mode, values in measured.items():
        values = values[1:]

        def best(key):
            return min(value[key] for value in values) * 1000
        print("{:<10} {:8.0f} {:8.1f} {:10.1f} {:9.0f} net {:7.0f} {:7.0f}".format(
            mode, best("imports"), best("pool"), best("requests"), best("cards"), values[0]["titles"],
            values[0]["carded"]))
    print("requests: the local work of {} queries (the candidates and what is sent of them); for the first, the "
          "cards (net: the server's part)".format(len(AIPOOL_QUERIES)))


SEARCH_QUERIES = ("verano", "la casa", "noche")


def search_one(profile, mode, query):
    """Child: one of Buscar's searches in a fresh interpreter, as the window runs it (kodyfin.search.Run,
    looked at every 20 ms as its tick does): the library's rows (films and series, the server index merging
    copies) and, in mode "services", the user's services' titles of the term after them
    (resources/lib/onservices.py, its requests of where to watch waiting for the library's rows, as in the
    window). key=value lines: when the library's rows and the services' came, the CPU, the requests."""
    import threading
    started = time.perf_counter()
    settings = {key[len(ENV_PREFIX):].lower(): value for key, value in os.environ.items()
                if key.startswith(ENV_PREFIX) and key != ENV_PREFIX + "CODE"}
    install_stubs(profile, settings)
    # The window names its files under the profile one by one (special://profile/addon_data/...), where the
    # router joins its own to the profile's folder
    prefix = "special://profile/addon_data/plugin.video.kodyfin/"
    sys.modules["xbmcvfs"].translatePath = lambda path: (os.path.join(profile, path[len(prefix):])
                                                         if path.startswith(prefix) else path)
    sys.path[:0] = [PLUGIN, MODULE]
    network = []
    watch_requests(network)
    import json
    from kodyfin import jellyfin, rows, search, serverindex, tmdb
    api = jellyfin.Client(settings["server_url"], settings["token"], settings["user_id"],
                          settings["device_id"] or "kodyfin", device="Kodi")
    with open(os.path.join(profile, "pages", "views.json"), encoding="utf-8") as stored:
        hidden = rows.hidden_ids(json.load(stored))
    index_path = os.path.join(profile, serverindex.FILENAME)

    def titles(kind):
        index = serverindex.open_ready(index_path, api)
        try:
            return search.find_titles(api, query, kind, index, hidden)
        finally:
            if index:
                index.close()
    clients = search.Pool(lambda: tmdb.Client(settings["tmdb_key"]), keep=5) if settings.get("tmdb_key") else None
    tasks = {"movies": lambda: titles("movies"), "shows": lambda: titles("shows")}
    shown = threading.Event()
    services = None
    if mode == "services" and clients:
        from resources.lib import onservices
        services = onservices.Services(api, clients)
        if not services.load():
            sys.exit("no services: switch some on in Mis servicios, or pass --services")
        tasks["services"] = lambda: services.find(query, shown=shown)
    imported = time.perf_counter()
    run = search.Run(search.Search(1, query), tasks)
    got, library_at, services_at = {}, None, None
    while not run.done():
        time.sleep(0.02)  # the window's tick
        for name, (value, error) in run.ready().items():
            if error is not None:
                sys.exit("{}: {}".format(name, error))
            got[name] = value or []
        if library_at is None and "movies" in got and "shows" in got:
            library_at = time.perf_counter()
            shown.set()
        if services_at is None and "services" in got:
            services_at = time.perf_counter()
    if clients:
        clients.close()
    print("imports={}\nlibrary={}\nservices={}\nfilms={}\nseries={}\ntheirs={}\ncpu={}\nrequests={}".format(
        imported - started, library_at - imported, (services_at - imported) if services_at else 0,
        len(got.get("movies") or ()), len(got.get("shows") or ()), len(got.get("services") or ()),
        time.process_time(), len(network)))


def search_times(argv):
    """Buscar's search before (the library's rows alone) and now (with the user's services' titles after
    them), each search in a fresh interpreter, the two in turns so the machine's load weighs on both. The
    library's rows should come as soon as before: the services' requests of where to watch wait for them.
    The best of the runs."""
    import json
    import shutil
    import subprocess
    runs = int(argv[argv.index("--runs") + 1]) if "--runs" in argv else 5
    cold = "--cold" in argv
    skip = {"--runs", "--services"}
    queries = [word for place, word in enumerate(argv) if not word.startswith("--")
               and (place == 0 or argv[place - 1] not in skip)] or list(SEARCH_QUERIES)
    profile = copy_profile()
    settings = read_settings(profile)
    if "--services" in argv:
        settings["services"] = ",".join("{}:1".format(name) for name in argv[argv.index("--services") + 1].split(","))
    env = dict(os.environ)
    env.update({ENV_PREFIX + key.upper(): value for key, value in settings.items()})
    watch = os.path.join(profile, "watch.json")
    kept = watch + ".perf"
    if os.path.exists(watch):
        shutil.copyfile(watch, kept)

    def forget_titles():
        """--cold: the cache of where to watch without its titles (its apps and logos stay)."""
        try:
            with open(kept, encoding="utf-8") as stored:
                data = json.load(stored)
        except (OSError, ValueError):
            data = {}
        data["titles"] = {}
        with open(watch, "w", encoding="utf-8") as stored:
            json.dump(data, stored)
    print("{:<16} {:<9} {:>8} {:>9} {:>9} {:>6} {:>7} {:>7} {:>9}  (best of {}, ms{})".format(
        "query", "mode", "imports", "library", "services", "films", "series", "theirs", "requests", runs,
        "; where to watch asked each time" if cold else ""))
    try:
        for query in queries:
            measured = {"before": [], "services": []}
            for _ in range(runs + 1):  # the first run of each warms the disk's cache, the .pyc files and TMDb's
                for mode in measured:
                    if cold:
                        forget_titles()
                    done = subprocess.run([sys.executable, os.path.abspath(__file__), "search-one", profile, mode,
                                           query], capture_output=True, text=True, env=env, cwd=REPO,
                                          encoding="utf-8", errors="replace")
                    if done.returncode != 0:
                        sys.exit(done.stderr.strip().splitlines()[-1] if done.stderr.strip() else "search-one failed")
                    measured[mode].append({key: float(value) for key, _, value in
                                           (line.partition("=") for line in done.stdout.splitlines()) if key})
            for mode, values in measured.items():
                values = values[1:]

                def best(key):
                    return min(value[key] for value in values) * 1000
                print("{:<16} {:<9} {:8.0f} {:9.0f} {:>9} {:6.0f} {:7.0f} {:7.0f} {:9.0f}".format(
                    "x" * len(query), mode, best("imports"), best("library"),
                    "{:.0f}".format(best("services")) if mode == "services" else "-", values[0]["films"],
                    values[0]["series"], values[0]["theirs"], min(value["requests"] for value in values)))
    finally:
        if os.path.exists(kept):
            shutil.move(kept, watch)
    print("library: from the search going out to its rows (films and series); services: to the user's services' "
          "titles; requests: the server's and TMDb's. The queries are shown as x's: the log never names one.")


def daily(argv):
    """The service's daily rows (kodyfin.dailyrows) on a copy of the profile, the server and TMDb read
    only: how long it takes and its longest stretches without a pause."""
    profile = copy_profile("--fresh" in argv)
    settings = read_settings(profile)
    sys.path[:0] = [MODULE]
    from kodyfin import dailyrows, jellyfin, serverindex
    api = jellyfin.Client(settings["server_url"], settings["token"], settings["user_id"],
                          settings["device_id"] or "kodyfin", device="Kodi")
    index = serverindex.open_ready(os.path.join(profile, serverindex.FILENAME), api)
    if not index:
        sys.exit("The profile's server index is not whole for this login")
    # The user's services, as the service passes them (its outside_setup): Mis servicios' switches, else the
    # services whose app the TV had; on the computer, none unless switched, or those given
    from kodyfin import providers
    watch = os.path.join(profile, providers.FILENAME)
    services = (argv[argv.index("--services") + 1].split(",") if "--services" in argv else
                sorted(providers.chosen(providers.parse_choices(settings.get("services") or ""),
                                        providers.installed_of(providers.load(watch)))))
    outside = {"services": services, "rent_buy": settings.get("rent_buy") == "true", "watch": watch,
               "dismissed": os.path.join(profile, "dismissed.json")} if services else None
    pause = Stretches()
    if "--memory" in argv:  # tracemalloc slows Python down: the stretches then count double
        import tracemalloc
        tracemalloc.start()
    started = time.perf_counter()
    try:
        summary = dailyrows.make(api, index, os.path.join(profile, "discovery.json"), tmdb_key=settings["tmdb_key"],
                                 tmdb_cache=os.path.join(profile, "tmdb.json"), logos=os.path.join(profile, "logos.json"),
                                 following_path=os.path.join(profile, "following.json"), pause=pause,
                                 log=lambda message: print("  log: " + message[:120]),
                                 ratings_path=os.path.join(profile, "ratings.json"),
                                 search_path=os.path.join(profile, "aisearch.json"), outside=outside)
    finally:
        index.close()
    print("daily rows: {:.1f} s, {} requests ({} to TMDb), complete: {}; Buscar's pool: {}; the user's services "
          "({}): {}".format(
              time.perf_counter() - started, summary.requests, summary.tmdb_requests, summary.complete,
              "{1} titles, {0} cards".format(*summary.search) if summary.search else "not made",
              ",".join(services) or "none",
              ", ".join("{} {}".format(name, count) for name, count in summary.outside.items())
              if summary.outside else "none"))
    pause.report("daily rows")
    if "--memory" in argv:
        current, peak = tracemalloc.get_traced_memory()
        del summary
        import gc
        gc.collect()
        print("Python memory: {:.1f} MB at the peak, {:.1f} MB at the end, {:.1f} MB once collected".format(
            peak / 1e6, current / 1e6, tracemalloc.get_traced_memory()[0] / 1e6))


if __name__ == "__main__":
    if sys.argv[1:2] == ["one"]:
        one(sys.argv[2], sys.argv[3])
    elif sys.argv[1:2] == ["aipool-one"]:
        aipool_one(sys.argv[2], sys.argv[3])
    elif sys.argv[1:2] == ["search-one"]:
        search_one(sys.argv[2], sys.argv[3], sys.argv[4])
    elif sys.argv[1:2] == ["search"]:
        for _stream in (sys.stdout, sys.stderr):
            _stream.reconfigure(encoding="utf-8", errors="replace")
        search_times(sys.argv[2:])
    elif sys.argv[1:2] == ["aipool"]:
        for _stream in (sys.stdout, sys.stderr):
            _stream.reconfigure(encoding="utf-8", errors="replace")
        aipool(sys.argv[2:])
    elif sys.argv[1:2] == ["compare"] and len(sys.argv) > 2:
        for _stream in (sys.stdout, sys.stderr):
            _stream.reconfigure(encoding="utf-8", errors="replace")
        compare(sys.argv[2:])
    elif sys.argv[1:2] == ["daily"]:
        for _stream in (sys.stdout, sys.stderr):
            _stream.reconfigure(encoding="utf-8", errors="replace")
        daily(sys.argv[2:])
    elif sys.argv[1:2] == ["routes"]:
        for _stream in (sys.stdout, sys.stderr):
            _stream.reconfigure(encoding="utf-8", errors="replace")
        routes(sys.argv[2:])
    elif sys.argv[1:2] == ["profile"] and len(sys.argv) > 2:
        profile_route(sys.argv[2])
    else:
        sys.exit(__doc__)
