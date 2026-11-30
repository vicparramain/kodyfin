"""The weather beside the clock (kodyfin.weather): the WMO codes' icons and words, where the place comes
from and how often it is asked, the forecast's cache and what Window(Home) shows. Fake answers only:
no test reaches GeoJS or Open-Meteo. The places are public ones, never the household's."""

import calendar
import time

import pytest

from kodyfin import weather

# Madrid in winter (UTC+1), whatever the computer's zone
DAY = calendar.timegm((2026, 11, 29, 23, 0, 0))  # 30 November 2026, 00:00 in Madrid


def madrid(stamp):
    return time.gmtime(stamp + 3600)


def at(hour, minute=0, day=0):
    return DAY + day * 86400 + hour * 3600 + minute * 60


SUNRISE, SUNSET = (8, 15), (17, 50)
# Codes by the hour: clear through the day, partly cloudy at dusk, cloudy late, drizzle and rain at
# night, clear again from 6 tomorrow
CODES = [0] * 18 + [2] * 3 + [3] * 2 + [51] + [61] * 6 + [0] * 18
SEVILLA = {"city": "Sevilla", "latitude": 37.39, "longitude": -5.99}


def answer(temperature=18.2, code=2, current_at=None, codes=CODES):
    """Open-Meteo's answer as timeformat=unixtime gives it, for two days."""
    hours = [DAY + 3600 * n for n in range(48)]
    return {
        "latitude": 40.4, "longitude": -3.7, "timezone": "Europe/Madrid", "utc_offset_seconds": 3600,
        "current": {"time": current_at if current_at is not None else at(21, 45), "interval": 900,
                    "temperature_2m": temperature, "weather_code": code},
        "hourly": {"time": hours, "temperature_2m": [10.0 + (n % 24) / 2 for n in range(48)], "weather_code": codes},
        "daily": {"time": [DAY, DAY + 86400], "temperature_2m_min": [10.6, 6.4], "temperature_2m_max": [21.4, 19.0],
                  "sunrise": [at(*SUNRISE), at(*SUNRISE, day=1)], "sunset": [at(*SUNSET), at(*SUNSET, day=1)]},
    }


class Net(object):
    """Stands in for the services: canned answers by URL (an exception is raised), each call noted."""

    def __init__(self, geojs=None, forecast=None, geocoding=None):
        self.answers = {weather.GEOJS: geojs if geojs is not None else {
            "ip": "203.0.113.7", "city": "Madrid", "region": "Madrid", "country": "Spain", "latitude": "40.4165",
            "longitude": "-3.7026", "timezone": "Europe/Madrid", "accuracy": 20, "organization_name": "Example"},
            weather.FORECAST: forecast if forecast is not None else answer(),
            weather.GEOCODING: geocoding if geocoding is not None else {"results": [
                dict(name="Sevilla", latitude=37.38863, longitude=-5.98953, admin1="Andalucía", country="España"),
                dict(name="Sevilla", latitude=4.27, longitude=-75.94, admin1="Valle del Cauca", country="Colombia")]}}
        self.calls = []

    def __call__(self, url, params=None):
        self.calls.append((url, params))
        found = self.answers[url]
        if isinstance(found, Exception):
            raise found
        return found

    def asked(self):
        return [url for url, _ in self.calls]


# ----- the codes -------------------------------------------------------------------------------

# Every WMO code Open-Meteo documents (its forecast API's weather variable documentation)
DOCUMENTED = (0, 1, 2, 3, 45, 48, 51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 71, 73, 75, 77, 80, 81, 82, 85, 86, 95, 96, 99)


def test_every_documented_code_has_an_icon_and_its_words():
    assert set(weather.CODES) == set(DOCUMENTED)
    for code in DOCUMENTED:
        kind, words = weather.kind_of(code)
        assert weather.icon_name(code, True) in weather.ICONS and weather.icon_name(code, False) in weather.ICONS
        assert words in weather.CONDITIONS


@pytest.mark.parametrize("codes, icon", [
    ((0,), "clear"), ((1, 2), "partly-cloudy"), ((3,), "cloudy"), ((45, 48), "fog"), ((51, 53, 55, 56, 57), "drizzle"),
    ((61, 63, 80, 81), "rain"), ((65, 66, 67, 82), "heavy-rain"), ((71, 73, 75, 77, 85, 86), "snow"),
    ((95, 96, 99), "thunderstorm")])
def test_the_icons_follow_the_boards_ranges(codes, icon):
    """Board L37: 0 clear, 1-2 partly cloudy, 3 cloudy, 45-48 fog, 51-57 drizzle, 61-63 and 80-81 rain,
    65-67 and 82 heavy rain, 71-77 and 85-86 snow, 95-99 a storm."""
    for code in codes:
        assert weather.kind_of(code)[0] == icon


def test_only_a_clear_or_partly_cloudy_sky_has_a_moon():
    assert weather.icon_name(0, day=False) == "clear-night" and weather.icon_name(0) == "clear-day"
    assert weather.icon_name(2, day=False) == "partly-cloudy-night"
    assert weather.icon_name(61, day=False) == weather.icon_name(61) == "rain"


def test_an_unknown_code_is_a_plain_cloud_without_words():
    assert weather.icon_name(42) == "cloudy"
    assert weather.kind_of(42)[1] == ""


def test_the_textures_are_named_as_the_icons():
    assert sorted(weather.ICON_SIZES) == sorted((weather.BAR, weather.HOUR_ICONS, weather.LARGE))
    assert weather.ICON_SIZES[weather.BAR] == 30  # board L35's 26 px, grown with the top bar


# ----- temperatures -------------------------------------------------------------------------------

@pytest.mark.parametrize("value, shown, short", [
    (18.4, "18°", "18°"), (18.5, "19°", "19°"), (9, "9°", "9°"), (-0.4, "0°", "0°"), (-0.5, "0°", "0°"),
    (-2.5, "−2°", "−2°"), (-2.6, "−3°", "−3°"), (-12.3, "−12°", "−12"), (21.0, "21°", "21°")])
def test_temperatures_round_half_up_with_a_true_minus(value, shown, short):
    """The badge's box (51 px of JetBrains Mono 28) holds three characters: "−12" drops its degree."""
    assert weather.degrees(value) == shown
    assert weather.badge(value) == short
    assert len(weather.badge(value)) <= weather.BADGE_WIDTH


# ----- places -------------------------------------------------------------------------------------

def test_from_geojs_only_the_city_and_its_coordinates_are_kept():
    place = weather.place_from_geojs(Net().answers[weather.GEOJS])
    assert place == {"city": "Madrid", "latitude": 40.42, "longitude": -3.7}


@pytest.mark.parametrize("data", [
    {"country": "Spain", "latitude": "40.0", "longitude": "-4.0"},  # placed by its country only
    {"city": "", "latitude": "40.0", "longitude": "-4.0"},
    {"city": "Madrid", "latitude": "nan", "longitude": "-3.7"},
    {"city": "Madrid", "latitude": "140", "longitude": "-3.7"},
    {"city": "Madrid", "latitude": "0", "longitude": "0"},
    {"city": "Madrid", "latitude": True, "longitude": "-3.7"},
    [], None, "Madrid"])
def test_geojs_without_a_city_or_with_odd_coordinates_places_nothing(data):
    assert weather.place_from_geojs(data) is None


def test_a_typed_city_offers_its_namesakes_with_their_region():
    places = weather.places_from_search(Net().answers[weather.GEOCODING])
    assert [weather.place_label(place) for place in places] == ["Sevilla, Andalucía, España",
                                                                 "Sevilla, Valle del Cauca, Colombia"]
    assert places[0]["latitude"] == 37.39 and places[0]["longitude"] == -5.99
    assert weather.places_from_search({"generationtime_ms": 0.4}) == []
    assert weather.places_from_search({"results": {"name": "x"}}) == []


def test_a_search_asks_in_spanish_and_never_for_a_letter():
    net = Net()
    assert weather.search("  ", net) == [] and weather.search("S", net) == []
    assert not net.calls
    weather.search("Sevilla", net)
    assert net.calls == [(weather.GEOCODING, {"name": "Sevilla", "count": 5, "language": "es", "format": "json"})]


def test_the_capital_of_the_time_zone():
    assert weather.capital_of("Europe/Madrid")["city"] == "Madrid"
    assert weather.capital_of(abbreviations=("CET", "CEST"))["city"] == "Madrid"
    assert weather.capital_of(abbreviations=["WET", "WEST"])["city"] == "Las Palmas de Gran Canaria"
    assert weather.capital_of("Europe/Berlin") is None
    assert weather.capital_of(abbreviations=("GMT", "BST")) is None
    assert weather.capital_of() is None


def test_a_typed_city_and_its_stored_place():
    stored = weather.stored_place(dict(SEVILLA, region="Andalucía"))
    assert "Andalucía" not in stored
    assert weather.manual_place("Sevilla", stored) == SEVILLA
    assert weather.manual_place("Sevilla", "") == {"city": "Sevilla"}  # the service looks it up
    assert weather.manual_place("Cádiz", stored) == {"city": "Cádiz"}  # another city typed since
    assert weather.manual_place("Sevilla", "{not json") == {"city": "Sevilla"}
    assert weather.manual_place("  ", stored) is None  # the network's


# ----- the forecast -------------------------------------------------------------------------------

def test_the_forecast_asks_rounded_coordinates_in_madrid_time_as_unix_time():
    net = Net()
    weather.forecast({"city": "Madrid", "latitude": 40.42, "longitude": -3.7}, at(21, 58), net)
    url, params = net.calls[0]
    assert url == weather.FORECAST
    assert params["latitude"] == "40.42" and params["longitude"] == "-3.70"
    assert params["timezone"] == "Europe/Madrid" and params["timeformat"] == "unixtime"
    assert params["forecast_days"] == 2
    assert params["current"] == "temperature_2m,weather_code"
    assert params["daily"] == "temperature_2m_min,temperature_2m_max,sunrise,sunset"


def test_a_forecast_keeps_rows_of_numbers_and_leaves_gaps_out():
    data = answer()
    data["hourly"]["temperature_2m"][3] = None
    kept = weather.read_forecast(data, {"latitude": 40.42, "longitude": -3.7}, at(21, 58))
    assert len(kept["hourly"]) == 47 and kept["hourly"][0] == [DAY, 10.0, 0]
    assert kept["daily"][0] == [DAY, 10.6, 21.4, at(*SUNRISE), at(*SUNSET)]
    assert kept["current"] == [at(21, 45), 18.2, 2]
    assert kept["for"] == [40.42, -3.7] and kept["at"] == at(21, 58)


@pytest.mark.parametrize("data", [{}, {"hourly": {}, "daily": {}}, {"error": True, "reason": "x"}, [], None])
def test_an_answer_that_is_no_forecast_is_an_error(data):
    with pytest.raises(weather.WeatherError):
        weather.forecast({"city": "Madrid", "latitude": 40.42, "longitude": -3.7}, at(21), lambda url, p=None: data)


def test_a_failed_request_names_the_service_never_the_place(monkeypatch):
    from kodyfin import transport

    class Refused(object):
        def __init__(self, scheme, host, port=None, timeout=20):
            pass

        def request(self, method, target, body=None, headers=None):
            raise ConnectionRefusedError(111, "Connection refused")

        def close(self):
            pass

    class Failing(Refused):
        def request(self, method, target, body=None, headers=None):
            self.target = target

        def getresponse(self):
            class Response(object):
                status = 503

                def read(self):
                    return b"down for maintenance at 40.42,-3.70"
            return Response()

    place = {"city": "Madrid", "latitude": 40.42, "longitude": -3.7}
    for connection, reason in ((Refused, "Connection refused"), (Failing, "HTTP 503")):
        monkeypatch.setattr(transport, "Connection", connection)
        with pytest.raises(weather.WeatherError) as raised:
            weather.forecast(place, at(21))
        message = str(raised.value)
        assert message.startswith("Open-Meteo: ") and reason in message
        assert "40.42" not in message and "Madrid" not in message


# ----- where, and how often ---------------------------------------------------------------------

def test_the_first_look_asks_the_network_then_the_forecast():
    net = Net()
    state, summary = weather.refresh({}, at(21, 58), get=net)
    assert net.asked() == [weather.GEOJS, weather.FORECAST]
    assert summary == weather.Summary(2, weather.NETWORK, True, [])
    assert state["place"] == {"city": "Madrid", "latitude": 40.42, "longitude": -3.7, "source": "network"}
    assert state["network"]["at"] == at(21, 58)
    assert "203.0.113.7" not in str(state) and "Example" not in str(state)  # nothing but the place


def test_the_forecast_is_asked_again_after_half_an_hour_and_the_network_once_a_day():
    net = Net()
    state, _ = weather.refresh({}, at(9), get=net)
    assert not weather.due(state, at(9, 29))
    assert weather.due(state, at(9, 30))
    state, summary = weather.refresh(state, at(9, 30), get=net)
    assert net.asked()[2:] == [weather.FORECAST] and summary.requests == 1
    for minutes in range(60, 24 * 60, 30):  # all day: only the forecast
        state, _ = weather.refresh(state, at(9, minutes), get=net)
    assert weather.GEOJS not in net.asked()[1:]
    state, _ = weather.refresh(state, at(9, day=1), get=net)
    assert net.asked()[-2:] == [weather.GEOJS, weather.FORECAST]


def test_while_geojs_fails_the_place_it_gave_stays_and_it_is_asked_once_a_day():
    net = Net()
    state, _ = weather.refresh({}, at(9), get=net)
    net.answers[weather.GEOJS] = weather.WeatherError("GeoJS: HTTP 520")
    state, summary = weather.refresh(state, at(9, day=2), get=net)
    assert summary.source == weather.NETWORK and summary.failed == ["GeoJS: HTTP 520"] and summary.forecast
    assert not weather.locate_due(state, at(8, day=3))
    assert weather.locate_due(state, at(9, day=3))


def test_a_place_the_network_never_gave_falls_back_to_the_time_zones_capital():
    net = Net(geojs=weather.WeatherError("GeoJS: timed out"))
    state, summary = weather.refresh({}, at(21), abbreviations=("CET", "CEST"), get=net)
    assert summary.source == weather.ZONE and state["place"]["city"] == "Madrid"
    assert net.asked() == [weather.GEOJS, weather.FORECAST]
    # Within the hour GeoJS is asked again, not before
    assert not weather.locate_due(state, at(21, 59))
    assert weather.locate_due(state, at(22))
    net.answers[weather.GEOJS] = {"city": "Toledo", "latitude": "39.86", "longitude": "-4.02"}
    state, summary = weather.refresh(state, at(22), abbreviations=("CET", "CEST"), get=net)
    assert summary.source == weather.NETWORK and state["place"]["city"] == "Toledo"
    assert net.asked()[-2:] == [weather.GEOJS, weather.FORECAST]  # the new place's forecast at once


def test_an_answer_without_a_city_counts_as_a_failure():
    net = Net(geojs={"country": "Spain", "latitude": "40", "longitude": "-4"})
    state, summary = weather.refresh({}, at(21), zone="Atlantic/Canary", get=net)
    assert summary.failed == ["GeoJS: no city for this connection"]
    assert state["place"]["city"] == "Las Palmas de Gran Canaria"


def test_with_no_place_at_all_nothing_is_asked_and_nothing_shows():
    net = Net(geojs=weather.WeatherError("GeoJS: timed out"))
    state, summary = weather.refresh({}, at(21), get=net)
    assert net.asked() == [weather.GEOJS] and summary.source is None
    assert not weather.due(state, at(21, 30))
    assert set(weather.present(state, at(21, 30)).values()) == {""}


def test_a_typed_city_overrides_the_network_and_asks_for_its_forecast_at_once():
    net = Net()
    state, _ = weather.refresh({}, at(21), get=net)
    assert weather.due(state, at(21, 5), manual=SEVILLA)  # a fresh forecast, but for another place
    state, summary = weather.refresh(state, at(21, 5), manual=SEVILLA, get=net)
    assert net.asked()[2:] == [weather.FORECAST] and summary.source == weather.MANUAL
    assert net.calls[-1][1]["latitude"] == "37.39"
    assert weather.present(state, at(21, 6))[weather.PREFIX + "city"] == "Sevilla"
    # Back to the network's: its place is still kept, so only the forecast is asked
    state, summary = weather.refresh(state, at(21, 10), get=net)
    assert net.asked()[3:] == [weather.FORECAST] and summary.source == weather.NETWORK


def test_a_typed_city_without_coordinates_is_looked_up_once():
    net = Net()
    manual = weather.manual_place("Sevilla")
    state, summary = weather.refresh({}, at(21), manual=manual, get=net)
    assert net.asked() == [weather.GEOCODING, weather.FORECAST]
    assert state["place"] == dict(SEVILLA, source="manual") and summary.source == weather.MANUAL
    assert weather.GEOJS not in net.asked()
    state, _ = weather.refresh(state, at(21, 40), manual=manual, get=net)
    assert net.asked()[2:] == [weather.FORECAST]  # not looked up again


def test_a_typed_name_with_no_place_shows_nothing_until_another_is_typed():
    net = Net(geocoding={"results": []})
    manual = weather.manual_place("Xyzzy")
    state, summary = weather.refresh({}, at(21), manual=manual, get=net)
    assert net.asked() == [weather.GEOCODING] and summary.source is None
    assert summary.failed == ["Open-Meteo's geocoding: no place by that name"]
    assert not weather.due(state, at(23), manual=manual)
    assert weather.due(state, at(23), manual=weather.manual_place("Sevilla"))


def test_a_failed_forecast_waits_before_it_is_asked_again_unless_the_user_asked():
    net = Net(forecast=weather.WeatherError("Open-Meteo: HTTP 502"))
    state, summary = weather.refresh({}, at(21), get=net)
    assert summary.failed == ["Open-Meteo: HTTP 502"] and not summary.forecast
    assert not weather.due(state, at(21, 9))
    assert weather.due(state, at(21, 9), asked=True)
    assert weather.due(state, at(21, 10))


def test_pause_stops_before_a_request():
    net = Net()
    state, summary = weather.refresh({}, at(21), get=net, pause=lambda: True)
    assert not net.calls and summary.requests == 0
    asked = []

    def once():
        asked.append(1)
        return len(asked) > 1  # the user came back after the first request
    state, summary = weather.refresh({}, at(21), get=net, pause=once)
    assert net.asked() == [weather.GEOJS] and summary.requests == 1 and not summary.forecast
    assert state["place"]["source"] == weather.NETWORK  # what it found is kept


# ----- what shows ---------------------------------------------------------------------------------

SPANISH = {"clear": "Despejado", "partly_cloudy": "Intervalos nubosos", "overcast": "Nublado", "rain": "Lluvia"}


def shown(now, state=None, **kwargs):
    if state is None:
        state, _ = weather.refresh({}, at(21, 58), get=Net())
    values = weather.present(state, now, conditions=SPANISH, localtime=madrid, **kwargs)
    return {name[len(weather.PREFIX):]: value for name, value in values.items()}


def test_with_nothing_kept_every_property_is_empty():
    values = weather.present({}, at(21))
    assert set(values) == set(weather.NAMES) and set(values.values()) == {""}


def test_at_night_the_badge_shows_the_moon_and_the_temperature_now():
    values = shown(at(21, 58))
    assert values["temp"] == "18°" and values["badge"] == "18°"
    assert values["icon"] == "weather/bar/partly-cloudy-night.png"
    assert values["icon.large"] == "weather/large/partly-cloudy-night.png"
    assert values["condition"] == "Intervalos nubosos"
    assert values["min"] == "11°" and values["max"] == "21°" and values["city"] == "Madrid"
    assert values["stamp"] == str(at(21, 58))


def test_the_next_six_hours_start_after_the_hour_now_rounds_to():
    values = shown(at(21, 58))
    assert values["hours"] == "6"
    assert [values["hour.{}.time".format(n)] for n in range(1, 7)] == ["23:00", "00:00", "01:00", "02:00", "03:00",
                                                                      "04:00"]
    assert values["hour.1.icon"] == "weather/hour/drizzle.png"  # 23:00, code 51
    assert values["hour.2.icon"] == "weather/hour/rain.png"
    assert values["hour.1.temp"] == "22°"  # 10 + 23 / 2 = 21.5, rounded half up
    early, _ = weather.refresh({}, at(21), get=Net())
    assert shown(at(21, 10), early)["hour.1.time"] == "22:00"


def test_by_day_the_sun_and_by_its_sunrise_and_sunset():
    state, _ = weather.refresh({}, at(8), get=Net(forecast=answer(code=0, current_at=at(8))))
    assert shown(at(8, 10), state)["icon"] == "weather/bar/clear-night.png"  # before 08:15
    assert shown(at(8, 20), state)["icon"] == "weather/bar/clear-day.png"
    state, _ = weather.refresh({}, at(3), get=Net(forecast=answer(code=0, current_at=at(3))))
    hours = shown(at(3, 0), state)
    # 04:00 to 09:00: night until the sunrise at 08:15, so 08:00 has the moon and 09:00 the sun
    assert [hours["hour.{}.icon".format(n)] for n in range(1, 7)] == \
        ["weather/hour/clear-night.png"] * 5 + ["weather/hour/clear-day.png"]


def test_an_hour_after_its_now_the_forecast_shows_the_hours_own():
    state, _ = weather.refresh({}, at(21, 58), get=Net())
    values = shown(at(22, 50), state)
    assert values["temp"] == "21°"  # the 22:00 hour's 21.0, not the 18.2 measured at 21:45
    assert values["icon"] == "weather/bar/cloudy.png"  # 22:00's code 3
    assert values["condition"] == "Nublado"


def test_a_forecast_twelve_hours_old_or_for_another_place_shows_nothing():
    state, _ = weather.refresh({}, at(9), get=Net())
    assert shown(at(20, 59), state)["temp"]
    assert set(shown(at(21), state).values()) == {""}
    moved = dict(state, place=dict(SEVILLA, source="manual"))
    assert set(shown(at(9, 5), moved).values()) == {""}


def test_hours_past_the_forecasts_end_are_left_out():
    state, _ = weather.refresh({}, at(9, day=1), get=Net())  # the answer only reaches tomorrow 23:00
    values = shown(at(19, 40, day=1), state)
    assert values["hours"] == "3" and values["hour.1.time"] == "21:00" and values["hour.3.time"] == "23:00"
    assert values["hour.4.time"] == values["hour.4.icon"] == values["hour.4.temp"] == ""


def test_a_twelve_hour_clock_says_its_hours_so():
    values = shown(at(21, 58), clock24=False, meridiem=("a. m.", "p. m."))
    assert values["hour.1.time"] == "11 p. m." and values["hour.2.time"] == "12 a. m."


def test_the_kept_state_survives_a_restart(tmp_path):
    state, _ = weather.refresh({}, at(21, 58), get=Net())
    path = str(tmp_path / "service" / weather.FILENAME)
    weather.save(path, state)
    assert weather.load(path) == state
    assert weather.present(weather.load(path), at(22)) == weather.present(state, at(22))
    weather.save(path, dict(state, version=0))
    assert weather.load(path) == {}
    assert weather.load(str(tmp_path / "none.json")) == {}
