"""The rating (No me gusta, Me gusta, Me encanta): what it reads, what it sends, its record, and
where the skin draws it."""

import re
import xml.etree.ElementTree as ET
from pathlib import Path

import pytest

from kodyfin import fit, jellyfin, mylist, ratings

SKIN = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv"


class FakeServer(object):
    """Keeps each item's user data as Jellyfin would: a like is a Rating of 10, a dislike 1."""

    def __init__(self, users=None, refuse=()):
        self.users = {item_id: dict(user) for item_id, user in (users or {}).items()}
        self.calls = []
        self.refuse = set(refuse)

    def items(self, ids, fields=None, image_types=None):
        return [{"Id": item_id, "Type": "Movie", "Name": "Matrix", "ProductionYear": 1999,
                 "ProviderIds": {"Tmdb": str(603 + len(item_id))},
                 "UserData": dict(self.users[item_id])} for item_id in ids if item_id in self.users]

    def set_rating(self, item_id, likes):
        if ("likes", item_id) in self.refuse:
            raise jellyfin.JellyfinError("POST /UserItems/{}/Rating: HTTP 500".format(item_id), 500)
        self.calls.append(("likes", item_id, likes))
        user = self.users.setdefault(item_id, {})
        user["Rating"] = None if likes is None else 10.0 if likes else 1.0
        user["Likes"] = likes

    def set_favourite(self, item_id, favourite=True):
        if ("favourite", item_id) in self.refuse:
            raise jellyfin.JellyfinError("POST /UserFavoriteItems/{}: HTTP 500".format(item_id), 500)
        self.calls.append(("favourite", item_id, favourite))
        self.users.setdefault(item_id, {})["IsFavorite"] = favourite


@pytest.fixture
def paths(tmp_path):
    return str(tmp_path / ratings.FILENAME), str(tmp_path / mylist.FILENAME)


def test_the_state_jellyfin_keeps():
    assert ratings.state({}) == ratings.NONE
    assert ratings.state({"Likes": True}) == ratings.UP
    assert ratings.state({"Likes": True, "IsFavorite": True}) == ratings.LOVE
    assert ratings.state({"Likes": False, "IsFavorite": True}) == ratings.DOWN
    # A favourite alone is no rating: the heart of Mi lista
    assert ratings.state({"IsFavorite": True}) == ratings.NONE
    # Another app's numeric rating: Jellyfin's like starts at 6.5
    assert ratings.state({"Rating": 7.0}) == ratings.UP
    assert ratings.state({"Rating": 3.0}) == ratings.DOWN


def test_a_title_in_several_copies_rates_as_one():
    copies = [{"Id": "hd", "UserData": {}}, {"Id": "4k", "UserData": {"Likes": True}},
              {"Id": "old", "UserData": {"IsFavorite": True}}]
    assert ratings.state_of(copies) == ratings.LOVE  # a like on one copy, a favourite on another
    copies[1]["UserData"] = {"Likes": False}
    assert ratings.state_of(copies) == ratings.DOWN
    # The copy rated speaks first
    copies[0]["UserData"] = {"Likes": True}
    assert ratings.state_of(copies, first="4k") == ratings.DOWN
    assert ratings.state_of(copies, first="hd") == ratings.LOVE


def test_pressing_the_rating_shown_takes_it_back():
    assert ratings.target(ratings.UP, ratings.UP) == ratings.NONE
    assert ratings.target(ratings.UP, ratings.LOVE) == ratings.LOVE
    assert ratings.target(ratings.NONE, ratings.DOWN) == ratings.DOWN


def test_me_gusta_and_no_me_gusta_set_the_likes(paths):
    path, mylist_path = paths
    server = FakeServer({"film": {}})
    change = ratings.rate(server, "film", ratings.UP, path, mylist_path, now=100)
    assert server.calls == [("likes", "film", True)]
    assert (change.before, change.after, change.favourite, change.kind) == (ratings.NONE, ratings.UP, None, "Movie")
    assert change.ids == {"Tmdb": "607"} and change.item["Name"] == "Matrix"
    assert ratings.load(path) == {"film": {"r": "up", "t": 100, "f": 0}}
    server.calls = []
    change = ratings.rate(server, "film", ratings.DOWN, path, mylist_path, now=200)
    assert server.calls == [("likes", "film", False)]
    assert change.before == ratings.UP
    # Taken back: the rating goes, on the server and in the record
    server.calls = []
    ratings.rate(server, "film", ratings.NONE, path, mylist_path, now=300)
    assert server.calls == [("likes", "film", None)]
    assert ratings.load(path) == {}


def test_me_encanta_is_a_like_and_a_favourite(paths):
    path, mylist_path = paths
    server = FakeServer({"film": {}})
    change = ratings.rate(server, "film", ratings.LOVE, path, mylist_path, now=100)
    assert server.calls == [("likes", "film", True), ("favourite", "film", True)]
    assert change.favourite is True
    assert ratings.load(path)["film"] == {"r": "love", "t": 100, "f": 1}
    assert mylist.load(mylist_path) == {"film": 100.0}  # Mi lista's record: the last added first
    # Me gusta instead: the favourite Me encanta added goes again
    server.calls = []
    change = ratings.rate(server, "film", ratings.UP, path, mylist_path, now=200)
    assert server.calls == [("favourite", "film", False)]
    assert change.favourite is False
    assert mylist.load(mylist_path) == {}
    assert ratings.load(path)["film"] == {"r": "up", "t": 200, "f": 0}


def test_a_title_saved_before_stays_in_mi_lista(paths):
    path, mylist_path = paths
    server = FakeServer({"film": {"IsFavorite": True}})
    ratings.rate(server, "film", ratings.LOVE, path, mylist_path, now=100)
    assert server.calls == [("likes", "film", True)]  # a favourite already
    assert ratings.load(path)["film"]["f"] == 0
    server.calls = []
    ratings.rate(server, "film", ratings.NONE, path, mylist_path, now=200)
    assert server.calls == [("likes", "film", None)]  # the user's own favourite stays
    # Me gusta on a favourite: the server reads Me encanta, the record keeps Me gusta
    ratings.rate(server, "film", ratings.UP, path, mylist_path, now=300)
    assert ratings.state(server.users["film"]) == ratings.LOVE
    assert ratings.reconcile(ratings.state(server.users["film"]), ratings.recorded(ratings.load(path), "film")) == \
        ratings.UP
    change = ratings.rate(server, "film", ratings.UP, path, mylist_path, now=400)
    assert change.before == ratings.UP


def test_one_copy_speaks_for_the_title(paths):
    path, mylist_path = paths
    server = FakeServer({"hd": {}, "4k": {"Likes": False}})
    ratings.rate(server, "hd", ratings.UP, path, mylist_path, copies=["hd", "4k"], now=100)
    assert server.calls == [("likes", "hd", True), ("likes", "4k", None)]
    server.calls = []
    ratings.rate(server, "4k", ratings.NONE, path, mylist_path, copies=["hd", "4k"], now=200)
    assert server.calls == [("likes", "hd", None)]  # 4k has none: taken back everywhere


def test_a_refusal_leaves_the_record_true(paths):
    path, mylist_path = paths
    server = FakeServer({"film": {}}, refuse=[("likes", "film")])
    with pytest.raises(jellyfin.JellyfinError):
        ratings.rate(server, "film", ratings.UP, path, mylist_path, now=100)
    assert ratings.load(path) == {}
    # The like went, the favourite did not: Me encanta stands as a like, without a favourite to take back
    server = FakeServer({"film": {}}, refuse=[("favourite", "film")])
    with pytest.raises(jellyfin.JellyfinError):
        ratings.rate(server, "film", ratings.LOVE, path, mylist_path, now=100)
    assert ratings.load(path)["film"] == {"r": "love", "t": 100, "f": 0}


def test_a_dry_run_sends_nothing(paths):
    path, mylist_path = paths
    server = FakeServer({"film": {}})
    lines, heard = [], []
    change = ratings.rate(server, "film", ratings.LOVE, path, mylist_path, dry_run=True, log=lines.append,
                          listeners=[heard.append])
    assert server.calls == []
    assert ratings.load(path) == {} and mylist.load(mylist_path) == {}
    assert change.dry_run and not heard
    assert any("dry run" in line and "favourite" in line for line in lines)


def test_listeners_hear_of_each_rating_and_cannot_undo_it(paths):
    path, mylist_path = paths
    server = FakeServer({"film": {}})
    heard, lines = [], []

    def failing(change):
        raise RuntimeError("Trakt is down")
    change = ratings.rate(server, "film", ratings.UP, path, mylist_path, log=lines.append,
                          listeners=[heard.append, failing])
    assert heard == [change]
    assert any("Trakt is down" in line for line in lines)
    assert ratings.others() == []  # no Trakt folder: nobody else hears


def test_the_record_and_what_the_daily_rows_read(paths):
    path, _ = paths
    assert ratings.load(path) == {}
    ratings.save(path, {"a": {"r": "down", "t": 1, "f": 0}, "b": {"r": "nonsense"}, "c": "x"})
    records = ratings.load(path)
    assert records == {"a": {"r": "down", "t": 1, "f": 0}}
    items = [{"Id": "a", "UserData": {"Likes": False}}, {"Id": "fav", "UserData": {"IsFavorite": True}},
             {"Id": "love", "UserData": {"Likes": True, "IsFavorite": True}},
             {"Id": "kept-up", "UserData": {"Likes": True, "IsFavorite": True}}]
    found = ratings.states_of(items, {"kept-up": {"r": "up", "t": 1, "f": 0}})
    assert found == {"a": "down", "love": "love", "kept-up": "up"}


def test_trakt_hears_of_each_rating(paths, tmp_path):
    """The hook: each rating, or its removal, queued for the service while an account is connected
    (kodyfin.trakt), with the item as the server gave it; nothing queued without an account."""
    from kodyfin import trakt
    path, mylist_path = paths
    folder = str(tmp_path / "trakt")
    server = FakeServer({"film": {}})
    listeners = ratings.others(folder)
    ratings.rate(server, "film", ratings.LOVE, path, mylist_path, listeners=listeners, now=100)
    assert trakt.pending_ratings(folder) == []  # no account connected: nothing queued
    trakt.write_account(folder, {"access_token": "t", "refresh_token": "r", "expires_at": 9999999999})
    ratings.rate(server, "film", ratings.DOWN, path, mylist_path, listeners=listeners, now=200)
    ratings.rate(server, "film", ratings.NONE, path, mylist_path, listeners=listeners, now=300)
    jobs = [job for _, job in trakt.pending_ratings(folder)]
    assert [(job["kind"], job["title"]["ids"], job["rating"]) for job in jobs] == [
        ("movies", {"tmdb": 607}, 3), ("movies", {"tmdb": 607}, None)]
    assert ratings.TRAKT_CHOICES == {"down": "dislike", "up": "like", "love": "love"}


def skin_strings(language):
    po = (SKIN / "language" / ("resource.language." + language) / "strings.po").read_text(encoding="utf-8")
    return {int(number): msgstr or msgid for number, msgid, msgstr in
            re.findall(r'msgctxt "#(\d+)"\nmsgid "(.*)"\nmsgstr "(.*)"', po.replace("\r\n", "\n"))}


def kodi_wrap(text, font, size, width):
    """Kodi's word wrap (CGUITextLayout::WrapText): only at plain spaces, so a no-break space holds
    two words on one line."""
    lines = []
    for word in text.split(" "):
        if lines and fit.kodi_width(lines[-1] + " " + word, font, size) <= width:
            lines[-1] += " " + word
        else:
            lines.append(word)
    return lines


def test_valorars_three_open_where_the_pages_buttons_start():
    """Open, Valorar's three and their line stand in for the page's row of buttons at its left edge,
    168 beside the rail, never left of it (at 96 they crowded the rail: the user's photo of IT, 2
    December 2026)."""
    tray = next(include for include in ET.parse(SKIN / "1080i" / "EndIncludes.xml").getroot()
                if include.get("name") == "RateTray")
    lefts = [control.findtext("left") for control in tray.find("definition")]
    page = ET.parse(SKIN / "1080i" / "MyVideoNav.xml").getroot()
    rows = {control.get("id"): control.findtext("left") for control in page.iter("control")
            if control.get("id") in ("8000", "8100")}
    assert lefts == ["168", "168"] and rows == {"8000": "168", "8100": "168"}


def test_the_end_panels_note_keeps_to_its_column_beside_the_cards():
    """Beside a film's cards the note wraps in its column (JetBrains Mono 21) and ends well before the
    first card: on one line it ran up to it (the user's photo, 2 December 2026). The Spanish breaks
    before "en Mi lista", the English keeps one line."""
    window = ET.parse(SKIN / "1080i" / "Custom_1183_End.xml").getroot()
    note = next(control for control in window.iter("control")
                if control.findtext("label") == "$VAR[EndNote]" and control.findtext("wrapmultiline") == "true")
    column = next(group for group in window.iter("control") if note in list(group))
    cards = next(control for control in window.iter("control") if control.get("id") == "40")
    width = int(note.findtext("width"))
    first_card = int(cards.findtext("left")) + 4  # the card sits 4 px into its layout (EndCardLayouts)
    assert int(column.findtext("left")) + width <= first_card - 96
    wrapped = {language: [kodi_wrap(skin_strings(language)[number], "jetbrainsmono-medium", 21, width)
                          for number in (31505, 31506)] for language in ("en_gb", "es_es")}
    assert wrapped == {"en_gb": [["Love it also saves it in My list"], ["Saved in My list"]],
                       "es_es": [["Me encanta también la guarda", "en\u00a0Mi lista"], ["Guardada en Mi lista"]]}
    assert all(fit.kodi_width(line, "jetbrainsmono-medium", 21) <= width
               for notes in wrapped.values() for lines in notes for line in lines)
