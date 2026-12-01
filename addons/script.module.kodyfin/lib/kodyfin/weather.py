"""The weather beside the clock (spec: Weather): an icon and the temperature in the top bar, and for
the control centre the city, the sky in words, today's lowest and highest and the next hours.

Pure: no Kodi. service.kodyfin (resources/lib/weatherservice.py) asks and publishes Window(Home)'s
kodyfin.weather.* (present), every REFRESH while Kodi is in use and never on Inicio's load; Ajustes
(the plugin's settingswindow.py) turns a typed city into its place (search). Requests go through
kodyfin.transport, one at a time, imported only where one is made.

Where: the public IP's approximate city, as the network gives it (GeoJS, get.geojs.io: free, no
key, HTTPS only, no rate limit published, MaxMind's GeoLite data behind it), asked once a day at
most (with no place at all, again within the hour); only its city and coordinates are kept, the
coordinates to 0.01 degrees (about a kilometre). A city typed in Ajustes overrides it (Open-Meteo's
geocoding of GeoNames' places). Should the network never have answered, the capital of the device's
time zone (CAPITALS: the household is in Spain), else nothing.

What: Open-Meteo's forecast (api.open-meteo.com: free for non-commercial use, no key, under 10,000
calls a day; its data under CC BY 4.0, credited in Acerca de) for those coordinates: the temperature
and WMO weather code now, by the hour for two days, and each day's lowest, highest, sunrise and
sunset, in degrees Celsius, the days in Europe/Madrid and the times as Unix time. Day or night goes
by the sunrise and sunset, so a clear night shows the moon.

Privacy: GeoJS gets the request alone (the IP goes with any request), Open-Meteo the coordinates or
the typed city; the city and the coordinates never reach a log or an error message.
"""

import json
import math
import time
import urllib.parse
from collections import namedtuple

GEOJS = "https://get.geojs.io/v1/ip/geo.json"
FORECAST = "https://api.open-meteo.com/v1/forecast"
GEOCODING = "https://geocoding-api.open-meteo.com/v1/search"
AGENT = "kodyfin (Kodi)"
TIMEOUT = 10.0

# What the forecast asks for (tools/check_server.py checks each name against Open-Meteo's document)
CURRENT = ("temperature_2m", "weather_code")
HOURLY = ("temperature_2m", "weather_code")
DAILY = ("temperature_2m_min", "temperature_2m_max", "sunrise", "sunset")
TIMEZONE = "Europe/Madrid"  # the household's days: today's lowest and highest
DAYS = 2  # today and tomorrow: the next hours past midnight, and a forecast a night old
LANGUAGE = "es"  # a typed city's name as GeoNames says it in Spanish
SEARCH_COUNT = 5  # the places a typed name may be: Ajustes offers them to pick from

VERSION = 1
FILENAME = "weather.json"  # the service's profile: where it is and what it will be

REFRESH = 30 * 60  # a forecast is asked again after half an hour, while Kodi is in use
RETRY = 10 * 60  # after a request that failed, the next try waits this long
LOCATE_EVERY = 24 * 3600  # the network's place: asked once a day at most...
LOCATE_RETRY = 3600  # ...but within the hour while there is no place at all
KEEP_PLACE = 30 * 86400  # a network's place, kept this long while GeoJS fails
SHOW_FOR = 12 * 3600  # a forecast older than this is not shown: the badge goes until a new one
CURRENT_FOR = 3600  # the forecast's "now" stands for this long; then the hour's own forecast
HOURS = 6  # the next hours the control centre lists

# Window(Home)'s properties, all published at once: "" where there is no data, so nothing shows
PREFIX = "kodyfin.weather."
HOUR = PREFIX + "hour.{}."
NAMES = tuple(PREFIX + name for name in ("temp", "badge", "badge.wide", "icon", "icon.large", "condition", "min", "max", "city",
                                         "hours", "stamp")) + \
    tuple(HOUR.format(n) + part for n in range(1, HOURS + 1) for part in ("time", "icon", "temp"))

# The icons (board L37, drawn by tools/skin_assets.py weather): white lines that the skin tints, one
# folder per size drawn at 1080p (BAR 26 px beside the clock, HOUR 28 and LARGE 56 in the control centre)
ICONS = ("clear-day", "clear-night", "partly-cloudy-day", "partly-cloudy-night", "cloudy", "fog", "drizzle", "rain",
         "heavy-rain", "snow", "thunderstorm")
BAR, HOUR_ICONS, LARGE = "weather/bar/", "weather/hour/", "weather/large/"
ICON_SIZES = {BAR: 30, HOUR_ICONS: 28, LARGE: 56}
NIGHT_KINDS = ("clear", "partly-cloudy")  # the kinds with a moon at night

# WMO weather interpretation codes, as Open-Meteo documents them: the icon's kind (board L37: 0 clear,
# 1 and 2 partly cloudy, 3 cloudy, 45 and 48 fog, 51 to 57 drizzle, 61 to 63 and 80 to 81 rain, 65 to
# 67 and 82 heavy rain, 71 to 77 and 85 to 86 snow, 95 to 99 a storm) and the condition's key, which
# service.kodyfin says in Spanish from its strings.po (CONDITIONS here are the English sources)
CODES = {
    0: ("clear", "clear"), 1: ("partly-cloudy", "mainly_clear"), 2: ("partly-cloudy", "partly_cloudy"),
    3: ("cloudy", "overcast"), 45: ("fog", "fog"), 48: ("fog", "rime_fog"),
    51: ("drizzle", "light_drizzle"), 53: ("drizzle", "drizzle"), 55: ("drizzle", "dense_drizzle"),
    56: ("drizzle", "freezing_drizzle"), 57: ("drizzle", "freezing_drizzle"),
    61: ("rain", "light_rain"), 63: ("rain", "rain"), 65: ("heavy-rain", "heavy_rain"),
    66: ("heavy-rain", "freezing_rain"), 67: ("heavy-rain", "heavy_freezing_rain"),
    71: ("snow", "light_snow"), 73: ("snow", "snow"), 75: ("snow", "heavy_snow"), 77: ("snow", "snow_grains"),
    80: ("rain", "light_showers"), 81: ("rain", "showers"), 82: ("heavy-rain", "heavy_showers"),
    85: ("snow", "snow_showers"), 86: ("snow", "heavy_snow_showers"),
    95: ("thunderstorm", "thunderstorm"), 96: ("thunderstorm", "hail"), 99: ("thunderstorm", "heavy_hail"),
}
CONDITIONS = {
    "clear": "Clear", "mainly_clear": "Mainly clear", "partly_cloudy": "Partly cloudy", "overcast": "Overcast",
    "fog": "Fog", "rime_fog": "Freezing fog", "light_drizzle": "Light drizzle", "drizzle": "Drizzle",
    "dense_drizzle": "Heavy drizzle", "freezing_drizzle": "Freezing drizzle", "light_rain": "Light rain",
    "rain": "Rain", "heavy_rain": "Heavy rain", "freezing_rain": "Freezing rain",
    "heavy_freezing_rain": "Heavy freezing rain", "light_snow": "Light snow", "snow": "Snow",
    "heavy_snow": "Heavy snow", "snow_grains": "Snow grains", "light_showers": "Light showers",
    "showers": "Showers", "heavy_showers": "Heavy showers", "snow_showers": "Snow showers",
    "heavy_snow_showers": "Heavy snow showers", "thunderstorm": "Thunderstorm", "hail": "Thunderstorm with hail",
    "heavy_hail": "Thunderstorm with heavy hail",
}
UNKNOWN = ("cloudy", "")  # a code Open-Meteo does not document: a plain cloud, no words

# The capital of the device's time zone, for a device the network never placed. The household is in
# Spain: its zones by name (a TZ variable) or, as Android gives Python the zone's abbreviations only, by
# those. Public places, not the household's.
CAPITALS = {
    "Europe/Madrid": ("Madrid", 40.42, -3.7),
    "Atlantic/Canary": ("Las Palmas de Gran Canaria", 28.12, -15.44),
    "Africa/Ceuta": ("Ceuta", 35.89, -5.32),
}
ABBREVIATIONS = {("CET", "CEST"): "Europe/Madrid", ("WET", "WEST"): "Atlantic/Canary"}

MINUS, DEGREE = "−", "°"
BADGE_WIDTH = 3  # characters: the badge's box (51 px of JetBrains Mono 28) holds "21°" and "−3°"

NETWORK, MANUAL, ZONE = "network", "manual", "zone"

Summary = namedtuple("Summary", "requests source forecast failed")


class WeatherError(Exception):
    """A request failed: the service it went to and why, never the place asked about."""


# ----- requests -----------------------------------------------------------------------------

def _get(url, params=None, timeout=TIMEOUT):
    """GET url with params, its JSON answer. WeatherError names the service and the failure only."""
    from . import transport  # not http.client: the plugin's settings window asks too
    parts = urllib.parse.urlsplit(url)
    name = SERVICES.get(parts.hostname, parts.hostname)
    target = parts.path + ("?" + urllib.parse.urlencode(params) if params else "")
    connection = transport.Connection(parts.scheme, parts.hostname, parts.port, timeout=timeout)
    try:
        connection.request("GET", target, headers={"Accept": "application/json", "User-Agent": AGENT})
        response = connection.getresponse()
        status, body = response.status, response.read()
    except OSError as error:  # the transport's errors, the socket's and TLS's
        raise WeatherError("{}: {}".format(name, type(error).__name__ if not str(error) else error)) from None
    finally:
        connection.close()
    if status != 200:
        raise WeatherError("{}: HTTP {}".format(name, status))
    try:
        return json.loads(body.decode("utf-8"))
    except ValueError:
        raise WeatherError("{}: not JSON".format(name)) from None


SERVICES = {"get.geojs.io": "GeoJS", "api.open-meteo.com": "Open-Meteo",
            "geocoding-api.open-meteo.com": "Open-Meteo's geocoding"}


def _coordinate(value, limit):
    """A latitude (limit 90) or longitude (180) to 0.01 degrees, from a number or a string (GeoJS
    sends strings), or None."""
    if isinstance(value, bool):
        return None
    try:
        number = float(value)
    except (TypeError, ValueError):
        return None
    if not math.isfinite(number) or abs(number) > limit:
        return None
    return round(number, 2) + 0.0  # never -0.0


def _place(city, latitude, longitude):
    city = city.strip() if isinstance(city, str) else ""
    latitude, longitude = _coordinate(latitude, 90), _coordinate(longitude, 180)
    if not city or latitude is None or longitude is None or (latitude == 0 and longitude == 0):
        return None
    return {"city": city, "latitude": latitude, "longitude": longitude}


def place_from_geojs(data):
    """GeoJS's answer about the requester's IP: its city and coordinates, nothing else of it, or
    None when it names no city (an IP placed only by its country)."""
    if not isinstance(data, dict):
        return None
    return _place(data.get("city"), data.get("latitude"), data.get("longitude"))


def locate(get=None):
    """The network's place now (one request to GeoJS), or None. WeatherError when GeoJS fails."""
    return place_from_geojs((get or _get)(GEOJS))


def places_from_search(data):
    """Open-Meteo's geocoding answer: the places, each with its region and country for telling
    namesakes apart (only the city and coordinates are kept once one is picked)."""
    results = data.get("results") if isinstance(data, dict) else None
    places = []
    for entry in results if isinstance(results, list) else []:
        if not isinstance(entry, dict):
            continue
        place = _place(entry.get("name"), entry.get("latitude"), entry.get("longitude"))
        if place:
            place.update(region=entry.get("admin1") if isinstance(entry.get("admin1"), str) else "",
                         country=entry.get("country") if isinstance(entry.get("country"), str) else "")
            places.append(place)
    return places


def search(name, get=None):
    """The places a typed city may be (one request to Open-Meteo's geocoding), the likeliest first.
    Empty for a name too short to look up."""
    name = (name or "").strip()
    if len(name) < 2:
        return []
    return places_from_search((get or _get)(GEOCODING, {"name": name, "count": SEARCH_COUNT,
                                                        "language": LANGUAGE, "format": "json"}))


def place_label(place):
    """"Sevilla, Andalucía, España": a place as Ajustes offers it among its namesakes."""
    parts = []
    for part in (place.get("city"), place.get("region"), place.get("country")):
        if part and part not in parts:
            parts.append(part)
    return ", ".join(parts)


def capital_of(zone=None, abbreviations=None):
    """The capital of the device's time zone, by its name or its abbreviations (CAPITALS), or None."""
    name = zone if zone in CAPITALS else ABBREVIATIONS.get(tuple(abbreviations or ()))
    if not name:
        return None
    return _place(*CAPITALS[name])


def forecast_params(place):
    return {"latitude": "{:.2f}".format(place["latitude"]), "longitude": "{:.2f}".format(place["longitude"]),
            "current": ",".join(CURRENT), "hourly": ",".join(HOURLY), "daily": ",".join(DAILY),
            "timezone": TIMEZONE, "forecast_days": DAYS, "timeformat": "unixtime"}


def _number(value):
    if isinstance(value, bool) or not isinstance(value, (int, float)) or not math.isfinite(value):
        return None
    return value


def _rows(block, keys):
    """Open-Meteo's arrays side by side, as rows of numbers; a row with a value missing is left out."""
    if not isinstance(block, dict) or not all(isinstance(block.get(key), list) for key in keys):
        return []
    rows = []
    for values in zip(*(block[key] for key in keys)):
        numbers = [_number(value) for value in values]
        if None not in numbers:
            rows.append([int(numbers[0])] + numbers[1:])
    return rows


def read_forecast(data, place, now):
    """Open-Meteo's answer as the service keeps it: when it came (at), the coordinates it is for, now
    [time, temperature, code] or None, hourly [[time, temperature, code]] and daily [[day's start,
    lowest, highest, sunrise, sunset]]. ValueError when it has no hours or no days."""
    if not isinstance(data, dict):
        raise ValueError("not a forecast")
    hourly = [[stamp, temperature, int(code)] for stamp, temperature, code in _rows(data.get("hourly"),
                                                                                  ("time",) + HOURLY)]
    daily = [[day, low, high, int(sunrise), int(sunset)]
             for day, low, high, sunrise, sunset in _rows(data.get("daily"), ("time",) + DAILY)]
    if not hourly or not daily:
        raise ValueError("no hours or no days")
    now_block = data.get("current") if isinstance(data.get("current"), dict) else {}
    current = _rows({key: [value] for key, value in now_block.items()}, ("time",) + CURRENT)
    return {"at": int(now), "for": [place["latitude"], place["longitude"]],
            "current": [current[0][0], current[0][1], int(current[0][2])] if current else None,
            "hourly": hourly, "daily": daily}


def forecast(place, now, get=None):
    """The forecast for a place (one request to Open-Meteo), as read_forecast keeps it."""
    try:
        return read_forecast((get or _get)(FORECAST, forecast_params(place)), place, now)
    except ValueError as error:
        raise WeatherError("Open-Meteo: {}".format(error)) from None


# ----- the place in use -----------------------------------------------------------------------

def manual_place(city, stored=""):
    """The city typed in Ajustes (the plugin's weather_city) with the place it picked (weather_place,
    stored_place's JSON): its city and coordinates, {"city": name} alone when it has none (the
    service looks the name up), or None for the network's."""
    city = (city or "").strip()
    if not city:
        return None
    try:
        place = json.loads(stored) if stored else None
    except ValueError:
        place = None
    if isinstance(place, dict) and place.get("city") == city:
        found = _place(place.get("city"), place.get("latitude"), place.get("longitude"))
        if found:
            return found
    return {"city": city}


def stored_place(place):
    """The JSON the plugin's weather_place keeps for a picked place: city and coordinates only."""
    return json.dumps({"city": place["city"], "latitude": place["latitude"], "longitude": place["longitude"]},
                      ensure_ascii=False)


def _usable(place):
    return isinstance(place, dict) and _place(place.get("city"), place.get("latitude"), place.get("longitude"))


def _network(state, now):
    """The network's place kept (KEEP_PLACE at most), or None."""
    network = (state or {}).get("network")
    if _usable(network) and 0 <= now - network.get("at", 0) < KEEP_PLACE:
        return network
    return None


def _tried(state, name, now, wait):
    """Whether the request name was tried less than wait seconds ago."""
    last = ((state or {}).get("tried") or {}).get(name)
    return isinstance(last, (int, float)) and 0 <= now - last < wait


def locate_due(state, now):
    """GeoJS may be asked: the network's place is a day old or missing, and GeoJS was not asked in
    the last day (in the last hour while there is no network's place at all)."""
    network = (state or {}).get("network")
    if _usable(network) and 0 <= now - network.get("at", 0) < LOCATE_EVERY:
        return False
    return not _tried(state, "locate", now, LOCATE_EVERY if _network(state, now) else LOCATE_RETRY)


def search_due(state, now, manual):
    """A typed city with no coordinates of its own that the service has not looked up yet (RETRY
    after a request that failed; a name with no place stays so until another is typed)."""
    if not manual or _usable(manual):
        return False
    return ((state or {}).get("found") or {}).get("query") != manual["city"] and not _tried(state, "search", now,
                                                                                              RETRY)


def place_in_use(state, now, manual=None, zone=None, abbreviations=None):
    """The place the forecast is for, with its source: a typed city (with the coordinates it was
    picked with, or that the service found for its name), else the network's (KEEP_PLACE at most),
    else the time zone's capital, else None."""
    if manual:
        found = manual if _usable(manual) else ((state or {}).get("found") or {})
        if not _usable(found) or (not _usable(manual) and found.get("query") != manual["city"]):
            return None
        return dict(_place(found["city"], found["latitude"], found["longitude"]), source=MANUAL)
    network = _network(state, now)
    if network:
        return dict(_place(network["city"], network["latitude"], network["longitude"]), source=NETWORK)
    capital = capital_of(zone, abbreviations)
    return dict(capital, source=ZONE) if capital else None


def forecast_due(state, now, place, asked=False):
    """The place has no forecast, one for other coordinates, or one REFRESH old; after a failed
    request, RETRY later (at once when the user asked)."""
    if not place:
        return False
    if not asked and _tried(state, "forecast", now, RETRY):
        return False
    kept = (state or {}).get("forecast")
    if not isinstance(kept, dict) or kept.get("for") != [place["latitude"], place["longitude"]]:
        return True
    return not 0 <= now - kept.get("at", 0) < REFRESH


def due(state, now, manual=None, zone=None, abbreviations=None, asked=False):
    """Whether refresh would ask anything now, or change the place in use."""
    if search_due(state, now, manual) or (not manual and locate_due(state, now)):
        return True
    place = place_in_use(state, now, manual, zone, abbreviations)
    return place != (state or {}).get("place") or forecast_due(state, now, place, asked)


class _Stopped(Exception):
    """pause() said stop."""


_FAILED = object()


def refresh(state, now, manual=None, zone=None, abbreviations=None, get=None, pause=None, asked=False):
    """What is due, one request at a time, pause() before each (True stops: Kodi closes, or its user
    came back): the place in use (place_in_use; a typed city looked up when it has no coordinates,
    the network's from GeoJS once a day at most), then its forecast. Returns (state, Summary): how
    many requests, where the place came from (network, manual, zone or None), whether the forecast
    is new, what failed (the services' names and reasons only)."""
    state = dict(state or {}, version=VERSION)
    tried = dict(state.get("tried") or {})
    state["tried"] = tried
    requests, failed, new = 0, [], False
    get = get or _get

    def ask(name, call):
        nonlocal requests
        if pause and pause():
            raise _Stopped()
        requests += 1
        tried[name] = int(now)
        try:
            return call()
        except WeatherError as error:
            failed.append(str(error))
            return _FAILED

    try:
        if search_due(state, now, manual):
            places = ask("search", lambda: search(manual["city"], get))
            if places is not _FAILED:
                state["found"] = dict(places[0] if places else {}, query=manual["city"])
                state["found"].pop("region", None)
                state["found"].pop("country", None)
                if not places:
                    failed.append("Open-Meteo's geocoding: no place by that name")
        elif not manual and locate_due(state, now):
            found = ask("locate", lambda: locate(get))
            if found is _FAILED:
                pass
            elif found:
                state["network"] = dict(found, at=int(now))
            else:
                failed.append("GeoJS: no city for this connection")
        state["place"] = place_in_use(state, now, manual, zone, abbreviations)
        if forecast_due(state, now, state["place"], asked):
            made = ask("forecast", lambda: forecast(state["place"], now, get))
            if made is not _FAILED:
                state["forecast"], new = made, True
                tried.pop("forecast")  # what is tried is a failure's moment: RETRY after it
    except _Stopped:
        state["place"] = place_in_use(state, now, manual, zone, abbreviations)
    place = state.get("place")
    return state, Summary(requests, place.get("source") if place else None, new, failed)


# ----- what shows -----------------------------------------------------------------------------

def degrees(value):
    """18.4 as "18°", -2.6 as "−3°" (the minus sign), -0.4 as "0°": rounded half up."""
    number = int(math.floor(value + 0.5))
    return (MINUS if number < 0 else "") + str(abs(number)) + DEGREE


def badge(value):
    """The temperature as the top bar's box holds it, three characters at most: "−12" goes without
    its degree sign."""
    text = degrees(value)
    return text if len(text) <= BADGE_WIDTH else text[:-1]


def kind_of(code):
    """The icon's kind and the condition's key of a WMO code."""
    return CODES.get(code, UNKNOWN)


def icon_name(code, day=True):
    kind = kind_of(code)[0]
    return kind + ("-day" if day else "-night") if kind in NIGHT_KINDS else kind


def _date(stamp, localtime):
    return tuple(localtime(stamp)[:3])


def _day(days, stamp, localtime):
    """The daily row of the local day of stamp, or None."""
    wanted = _date(stamp, localtime)
    for day in days:
        if _date(day[0] + 43200, localtime) == wanted:  # its noon: the date whatever the zone's offset
            return day
    return None


def is_day(days, stamp, localtime=time.localtime):
    """Between the sunrise and the sunset of stamp's day; past the days kept, by the nearest one's."""
    day = _day(days, stamp, localtime)
    if day:
        return day[3] <= stamp < day[4]
    nearest = min(days, key=lambda row: abs(row[0] - stamp))
    into = (stamp - nearest[0]) % 86400
    return nearest[3] - nearest[0] <= into < nearest[4] - nearest[0]


def showable(state, now):
    """The forecast to show, or None: one for the place in use, at most SHOW_FOR old, that still has
    the hour now is in."""
    place, kept = (state or {}).get("place"), (state or {}).get("forecast")
    if not _usable(place) or not isinstance(kept, dict):
        return None
    if kept.get("for") != [place["latitude"], place["longitude"]] or not 0 <= now - kept.get("at", -1) < SHOW_FOR:
        return None
    if not any(row[0] <= now < row[0] + 3600 for row in kept.get("hourly") or []):
        return None
    return kept


def hour_label(stamp, localtime, clock24=True, meridiem=("AM", "PM")):
    """An hour as the control centre lists it: "23:00", or "11 PM" on a 12-hour clock."""
    moment = localtime(stamp)
    if clock24:
        return "{:02d}:{:02d}".format(moment.tm_hour, moment.tm_min)
    return "{} {}".format(moment.tm_hour % 12 or 12, meridiem[moment.tm_hour >= 12])


def present(state, now, conditions=None, clock24=True, meridiem=("AM", "PM"), localtime=time.localtime):
    """Window(Home)'s kodyfin.weather.* for the state at now, every name in NAMES: "" where there is
    no forecast to show (showable), so the badge simply does not show. temp and badge are now's (the
    forecast's own now for CURRENT_FOR, then the hour's); the hours start after the hour now rounds
    to (at 21:58 the first is 23:00), HOURS of them or what the forecast has left."""
    values = dict.fromkeys(NAMES, "")
    kept = showable(state, now)
    if not kept:
        return values
    words = dict(CONDITIONS, **(conditions or {}))
    hourly, days = kept["hourly"], kept["daily"]
    slot = next(index for index, row in enumerate(hourly) if row[0] <= now < row[0] + 3600)
    current = kept.get("current")
    if current and 0 <= now - current[0] < CURRENT_FOR:
        temperature, code = current[1], current[2]
    else:
        temperature, code = hourly[slot][1], hourly[slot][2]
    day = is_day(days, now, localtime)
    values[PREFIX + "temp"] = degrees(temperature)
    values[PREFIX + "badge"] = badge(temperature)
    # Three characters ("18°", "−3°", "−12") or two ("9°"): the skin puts the icon 6 px before them
    values[PREFIX + "badge.wide"] = "true" if len(values[PREFIX + "badge"]) >= BADGE_WIDTH else ""
    values[PREFIX + "icon"] = BAR + icon_name(code, day) + ".png"
    values[PREFIX + "icon.large"] = LARGE + icon_name(code, day) + ".png"
    values[PREFIX + "condition"] = words.get(kind_of(code)[1], "")
    today = _day(days, now, localtime)
    if today:
        values[PREFIX + "min"], values[PREFIX + "max"] = degrees(today[1]), degrees(today[2])
    values[PREFIX + "city"] = state["place"]["city"]
    values[PREFIX + "stamp"] = str(kept["at"])
    start = slot + (2 if now - hourly[slot][0] >= 1800 else 1)
    hours = hourly[start:start + HOURS]
    values[PREFIX + "hours"] = str(len(hours))
    for number, (stamp, temperature, code) in enumerate(hours, 1):
        values[HOUR.format(number) + "time"] = hour_label(stamp, localtime, clock24, meridiem)
        values[HOUR.format(number) + "icon"] = HOUR_ICONS + icon_name(code, is_day(days, stamp, localtime)) + ".png"
        values[HOUR.format(number) + "temp"] = degrees(temperature)
    return values


# ----- the service's file -------------------------------------------------------------------------

def load(path):
    """What the service keeps (refresh's state), {} when there is none or it is of another version."""
    try:
        with open(path, encoding="utf-8") as stored:
            state = json.load(stored)
    except (OSError, ValueError):
        return {}
    return state if isinstance(state, dict) and state.get("version") == VERSION else {}


def save(path, state):
    import os
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    with open(path + ".tmp", "w", encoding="utf-8") as stored:
        json.dump(state, stored, ensure_ascii=False, separators=(",", ":"))
    os.replace(path + ".tmp", path)
