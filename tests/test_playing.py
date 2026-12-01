from kodyfin import fit, playing

T = playing.TICKS_PER_SECOND


def la_niebla():
    """The episode of mockups 07 and 17 (invented)."""
    return {"Id": "e6", "Type": "Episode", "Name": "La niebla", "SeriesName": "Orilla Norte", "SeriesId": "s1",
            "ParentIndexNumber": 2, "IndexNumber": 6, "PremiereDate": "2025-03-14T00:00:00.0000000Z",
            "ProductionYear": 2025, "RunTimeTicks": 52 * 60 * T, "CommunityRating": 8.1,
            "Overview": "La niebla deja el pueblo incomunicado durante tres días.",
            "People": [{"Type": "Director", "Name": "Ana Rubio"}, {"Type": "Writer", "Name": "Leo Sanz"},
                       {"Type": "Actor", "Name": "Marta Solís"}, {"Type": "GuestStar", "Name": "Iker Domínguez"}]}


def test_an_episode_as_in_mockups_07_and_17(spanish):
    found = playing.describe(la_niebla(), spanish, series={"Genres": ["Drama", "Misterio"], "OfficialRating": "ES-12"})
    assert found["id"] == "e6" and found["kind"] == "episode" and found["series"] == "s1"
    assert found["title"] == "Orilla Norte"
    assert found["line"] == "T2 · E6 · La niebla"
    assert found["eyebrow"] == "ORILLA NORTE · T2 E6"
    assert found["heading"] == "La niebla"
    assert found["rating"] == "8,1"
    assert found["meta"] == "2025 · 52 min · Drama"
    assert found["age"] == "12" and found["agew"] == "48"
    assert found["facts"] == "Emitido el 14 mar 2025 · Dirección Ana Rubio"
    assert found["plot"] == "La niebla deja el pueblo incomunicado durante tres días."
    assert found["plotlines"] == "2"
    assert found["cast"] == "2"


def test_an_episode_borrows_from_its_series_and_copes_with_gaps(spanish):
    episode = {"Id": "e1", "Type": "Episode", "Name": "", "SeriesName": "Orilla Norte (2023)", "SeriesId": "s1"}
    found = playing.describe(episode, spanish, series={"CommunityRating": 7.3, "Genres": ["Drama"]})
    assert found["title"] == "Orilla Norte"  # a year in the name goes, as on the cards
    assert found["line"] == ""
    assert found["eyebrow"] == "ORILLA NORTE"
    assert found["heading"] == "Orilla Norte"
    assert found["rating"] == "7,3"
    assert found["meta"] == "Drama"
    assert found["facts"] == "" and found["plot"] == "" and found["cast"] == "" and found["age"] == ""


def test_an_episode_numbered_in_part_says_what_it_has(spanish):
    # An extra in no season (Temporada desconocida) with its number, or with neither: never 'TNone'
    no_season = dict(la_niebla(), Id="extra-10", ParentIndexNumber=None, IndexNumber=6)
    found = playing.describe(no_season, spanish)
    assert (found["line"], found["eyebrow"]) == ("E6 · La niebla", "ORILLA NORTE · E6")
    neither = dict(la_niebla(), Id="extra-11", ParentIndexNumber=None, IndexNumber=None)
    found = playing.describe(neither, spanish)
    assert (found["line"], found["eyebrow"]) == ("La niebla", "ORILLA NORTE")
    assert playing.episode_line(neither, spanish) == "La niebla"


def test_genres_in_spanish_as_on_the_hero(spanish):
    episode = la_niebla()
    del episode["CommunityRating"]  # room for the longer genre in the Info panel's row
    found = playing.describe(episode, spanish, series={"Genres": ["Sci-Fi & Fantasy", "Drama"]})
    assert found["meta"] == "2025 · 52 min · Ciencia ficción"


def row_width(found):
    """How wide the Info panel's row of rating, meta line and age badge is drawn (PlayerIncludes.xml)."""
    width = fit.width(found["meta"], *playing.META)
    if found["rating"]:
        width += (playing.STAR_ROOM + fit.width(found["rating"], *playing.RATING)
                  + fit.width("TMDb", *playing.SOURCE) + playing.RULE_ROOM)
    if found["age"]:
        width += playing.AGE_GAP + int(found["agew"])
    return width


def apparition():
    """A film with the numbers of the user's photo of the Info panel (29 November 2026), where the
    age badge was cut (the names invented)."""
    return {"Id": "m1", "Type": "Movie", "Name": "La aparición", "ProductionYear": 2012,
            "RunTimeTicks": 82 * 60 * T, "CommunityRating": 4.4, "Genres": ["Thriller", "Horror"],
            "OfficialRating": "ES-16", "Overview": "Una pareja joven.",
            "People": [{"Type": "Director", "Name": "Tomás Lino"}, {"Type": "Writer", "Name": "Tomás Lino"}]}


def test_the_info_panels_row_drops_the_genre_before_the_badge_is_cut(spanish):
    found = playing.describe(apparition(), spanish)
    assert found["meta"] == "2012 · 1 h 22 min"  # "· Suspense" no longer pushes the badge out
    assert found["age"] == "16" and found["agew"] == "48"
    assert row_width(found) <= playing.PANEL
    # The line under the OSD's title still says what the item page says
    assert found["line"] == "2012 · 1 h 22 min"
    assert found["facts"] == "Dirección Tomás Lino · Guion Tomás Lino"
    # Without the badge the genre fits
    film = apparition()
    del film["OfficialRating"]
    assert playing.describe(film, spanish)["meta"] == "2012 · 1 h 22 min · Suspense"


def test_long_values_fit_every_line_of_the_info_panel(spanish):
    film = apparition()
    film.update(Name="Harry Potter y la piedra filosofal", CommunityRating=10,
                RunTimeTicks=(2 * 60 + 39) * 60 * T, Genres=["Science Fiction", "Animation", "Documentary"],
                OfficialRating="TV-MA", Width=3840, Height=2160,
                People=[{"Type": "Director", "Name": "Joel Coen"}, {"Type": "Director", "Name": "Ethan Coen"},
                        {"Type": "Writer", "Name": "Joel Coen"}, {"Type": "Writer", "Name": "Ethan Coen"}])
    found = playing.describe(film, spanish)
    assert found["age"] == "TV-MA" and found["agew"] == "88"
    assert found["meta"] == "2012 · 2 h 39 min"  # the genre went, the badge stayed whole
    assert row_width(found) <= playing.PANEL
    # The second writer goes first
    assert found["facts"] == "Dirección Joel Coen, Ethan Coen · Guion Joel Coen"
    assert fit.width(found["facts"], *playing.FACTS) <= playing.PANEL
    # A heading too long for a line takes two, and the plot one line less
    assert found["heading"] and found["heading2"]
    assert " ".join([found["heading"], found["heading2"]]) == film["Name"]
    assert all(fit.width(line, *playing.HEADING) <= playing.PANEL for line in (found["heading"], found["heading2"]))
    film["Overview"] = "Una frase que se repite sin parar. " * 60
    found = playing.describe(film, spanish)
    assert found["plotlines"] == str(fit.INFO[3] - 1)
    # Longer than two lines: the second ends in whole words and an ellipsis
    film["Name"] = "Una película con un título larguísimo que no cabe ni en dos líneas del panel de información"
    found = playing.describe(film, spanish)
    assert found["heading2"].endswith(fit.ELLIPSIS)
    assert fit.width(found["heading2"], *playing.HEADING) <= playing.PANEL
    words = film["Name"].split()
    shown = (found["heading"] + " " + found["heading2"][:-1]).split()
    assert shown == words[:len(shown)]  # whole words only


def test_two_directors_who_do_not_fit_leave_the_writers_out_first(spanish):
    film = apparition()
    film["People"] = [{"Type": "Director", "Name": "Guillermo del Toro"}, {"Type": "Director", "Name": "Mark Gustafson"},
                      {"Type": "Writer", "Name": "Lía Ferrer"}]
    facts = playing.describe(film, spanish)["facts"]
    assert facts == "Dirección Guillermo del Toro · Guion Lía Ferrer"
    film["People"][2]["Name"] = "Christopher Nolan"
    assert playing.describe(film, spanish)["facts"] == "Dirección Guillermo del Toro, Mark Gustafson"


def test_an_episodes_lines_fit_too(spanish):
    episode = la_niebla()
    episode.update(SeriesName="Bajo presión: La selección femenina de EE. UU. y el Mundial de fútbol",
                   Name="De cómo el doctor Sancristóbal llegó a San Martín del Sella el día de la patrona",
                   ParentIndexNumber=12, IndexNumber=148)
    episode["People"][:1] = [{"Type": "Director", "Name": "Ana Rubio"}, {"Type": "Director", "Name": "Leo Sanz"}]
    found = playing.describe(episode, spanish, series={"OfficialRating": "ES-16", "Genres": ["Documentary"]})
    # The eyebrow keeps the episode's reference whole
    assert found["eyebrow"].endswith(" · T12 E148") and fit.ELLIPSIS in found["eyebrow"]
    assert fit.width(found["eyebrow"], *playing.EYEBROW) <= playing.PANEL
    assert found["facts"] == "Emitido el 14 mar 2025 · Dirección Ana Rubio"  # the second director went
    assert row_width(found) <= playing.PANEL
    # The line under the OSD's title fits the pause screen's 900 px
    assert found["line"].startswith("T12 · E148 · De cómo") and found["line"].endswith(fit.ELLIPSIS)
    assert fit.width(found["line"], *playing.LINE[:2]) <= playing.LINE[2]


def test_an_age_no_badge_holds_goes(spanish):
    film = apparition()
    film["OfficialRating"] = "Från 15 år"
    found = playing.describe(film, spanish)
    assert found["age"] == "" and found["agew"] == ""
    assert found["meta"] == "2012 · 1 h 22 min · Suspense"


def test_a_film(spanish, fixture):
    film = fixture("movie")
    found = playing.describe(film, spanish)
    assert found["kind"] == "movie" and found["series"] == ""
    assert found["title"] == film["Name"]
    assert found["eyebrow"] == "PELÍCULA"
    assert found["heading"] == found["title"]
    assert found["line"] == "2026 · 1 h 47 min"
    assert found["meta"] == "2026 · 1 h 47 min · Drama"
    assert found["rating"] == "7,6"
    assert found["age"] == "12"
    assert found["cast"] == str(len([p for p in film["People"] if p["Type"] in ("Actor", "GuestStar")]))


def test_a_year_in_the_name_goes(spanish):
    found = playing.describe({"Id": "m", "Type": "Movie", "Name": "Vicentina pide disculpas (2026)",
                              "ProductionYear": 2026}, spanish)
    assert found["title"] == "Vicentina pide disculpas"


def test_a_long_plot_is_cut_to_the_info_panel(spanish):
    episode = la_niebla()
    episode["Overview"] = "Una frase que se repite sin parar. " * 60
    plot = playing.describe(episode, spanish)["plot"]
    assert plot.endswith(fit.ELLIPSIS)
    assert len(fit.wrap(plot, *fit.INFO[:3])) == fit.INFO[3]


def test_the_next_episode_crosses_seasons_and_resumes():
    following = [{"Id": "s1e10"}, {"Id": "s2e1", "UserData": {"PlaybackPositionTicks": 600 * T}}]
    assert playing.next_episode(following, "s1e10") == ("s2e1", 600 * T)
    finished = [{"Id": "a"}, {"Id": "b", "UserData": {"PlaybackPositionTicks": 600 * T, "Played": True}}]
    assert playing.next_episode(finished, "a") == ("b", 0)
    assert playing.next_episode([{"Id": "last"}], "last") == (None, 0)
    assert playing.next_episode([], "x") == (None, 0)
    assert playing.next_episode([{"Id": "y"}, {"Id": "z"}], "x") == (None, 0)


def test_cast_rows_as_in_mockup_08(spanish):
    episode = la_niebla()
    episode["People"][2].update(Id="p1", Role="Inés", PrimaryImageTag="t1")
    rows = playing.cast_rows(episode, spanish, lambda item_id, kind, tag, **size: "img://{}".format(item_id))
    assert rows["pcount"] == "2"
    assert (rows["p1"], rows["p1.role"], rows["p1.photo"], rows["p1.initials"]) == (
        "Marta Solís", "como Inés", "img://p1", "MS")
    assert (rows["p2"], rows["p2.role"], rows["p2.photo"], rows["p2.initials"]) == ("Iker Domínguez", "", "", "ID")
    assert rows["p2.tone"] and rows["p3"] == "" and rows["p20.photo"] == "" and rows["p3.path"] == ""
    assert rows["p1.name2"] == rows["p2.name2"] == ""  # each name takes one line
    assert len(rows) == 1 + 7 * playing.CAST_ROWS
    assert playing.cast_rows({"People": []}, spanish, None)["pcount"] == ""


def test_a_name_the_fonts_cannot_draw_takes_the_one_the_service_found(spanish):
    # The server names some anime voice actors in kanji, which Kodi drew as empty boxes; the service passes
    # another of their names from the person page's kept copy of TMDb's answer (invented names)
    episode = la_niebla()
    episode["People"][2].update(Id="p1", Name="森野 灯", Role="Inés")
    rows = playing.cast_rows(episode, spanish, lambda *args, **size: "", names={"p1": "Akari Morino"})
    assert (rows["p1"], rows["p1.initials"], rows["p1.role"]) == ("Akari Morino", "AM", "como Inés")
    assert rows["p2"] == "Iker Domínguez"
    assert playing.cast_rows(episode, spanish, lambda *args, **size: "")["p1"] == "森野 灯"


def test_long_names_take_two_lines_and_long_roles_end_in_whole_words(spanish):
    """The Reparto's rows in the player's type scale (the user, 1 December 2026: "el reparto se ve
    muy pequeño"): nothing is cut at the row's edge."""
    episode = la_niebla()
    episode["People"][2:] = [
        {"Type": "Actor", "Name": "María de los Ángeles Fernández de la Fuente Villaverde", "Role": "Inés"},
        {"Type": "Actor", "Name": "Lin Wu", "Role": "Mary Margaret Blanchard / Snow White / the Queen's Spy"}]
    rows = playing.cast_rows(episode, spanish, lambda *args, **size: "")
    font, size, width = playing.CAST_NAME
    assert rows["p1"] and rows["p1.name2"]
    assert all(fit.width(line, font, size) <= width for line in (rows["p1"], rows["p1.name2"]))
    assert " ".join([rows["p1"], rows["p1.name2"]]) == episode["People"][2]["Name"]
    assert rows["p2"] == "Lin Wu" and rows["p2.name2"] == ""
    role = rows["p2.role"]
    assert role.endswith(fit.ELLIPSIS) and fit.width(role, *playing.CAST_ROLE[:2]) <= playing.CAST_ROLE[2]
    assert ("como Mary Margaret Blanchard / Snow White / the Queen's Spy").startswith(role[:-1])
    # Even two lines are not enough: the second ends in whole words and an ellipsis
    lines = playing.cast_name_lines("Ana " * 40)
    assert len(lines) == 2 and lines[1].endswith(fit.ELLIPSIS)


def query(path):
    from urllib.parse import parse_qsl, urlsplit
    parts = urlsplit(path)
    assert parts.scheme == "plugin" and parts.netloc == "plugin.video.kodyfin"
    return dict(parse_qsl(parts.query))


def test_each_actor_opens_their_person_page_from_the_player(spanish):
    film = apparition()
    film["ProviderIds"] = {"Tmdb": "84185"}
    film["People"] += [{"Type": "Actor", "Name": "Marta Solís", "Id": "a1", "Role": "Kelly"},
                       {"Type": "Actor", "Name": "Iker Domínguez", "Id": "a2", "Role": "Ben"}]
    rows = playing.cast_rows(film, spanish, lambda *args, **size: "", person_tmdb={"a1": "18997", "a2": None})
    # As the item pages' Reparto opens it, marked as opened from the player, with the row's place
    assert query(rows["p1.path"]) == {"page": "person", "tmdb": "18997", "name": "Marta Solís",
                                      "from": "REPARTO · LA APARICIÓN (2012)", "person": "a1", "player": "1",
                                      "ci": "0"}
    # Without a TMDb id: their name and the film they are credited with
    assert query(rows["p2.path"]) == {"page": "person", "name": "Iker Domínguez", "match": "Movie:84185",
                                      "from": "REPARTO · LA APARICIÓN (2012)", "person": "a2", "player": "1",
                                      "ci": "1"}


def test_an_episodes_actor_is_matched_by_the_series(spanish):
    episode = la_niebla()
    episode["People"][2]["Id"] = "p1"
    rows = playing.cast_rows(episode, spanish, lambda *args, **size: "",
                             series={"Name": "Orilla Norte", "ProductionYear": 2023, "ProviderIds": {"Tmdb": "555"}})
    assert query(rows["p1.path"])["from"] == "REPARTO · ORILLA NORTE (2023)"
    assert query(rows["p1.path"])["match"] == "Series:555"
    assert "person" not in query(rows["p2.path"])  # a guest the server has no id for: by name alone


def test_the_following_episode_names_itself(spanish):
    episodes = [{"Id": "s1e10"}, {"Id": "s2e1", "ParentIndexNumber": 2, "IndexNumber": 1, "Name": "El regreso"}]
    assert playing.following(episodes, "s1e10")["Id"] == "s2e1"
    assert playing.following(episodes, "s2e1") is None
    assert playing.episode_line(playing.following(episodes, "s1e10"), spanish) == "T2 · E1 · El regreso"
    assert playing.episode_line({"Name": "Especial"}, spanish) == "Especial"
    assert playing.episode_line(None, spanish) == ""


def test_the_pause_screen_has_its_own_cut(spanish):
    episode = la_niebla()
    episode["Overview"] = "Una frase que se repite sin parar. " * 60
    found = playing.describe(episode, spanish)
    assert found["pauseplot"].endswith(fit.ELLIPSIS)
    assert len(fit.wrap(found["pauseplot"], *fit.PAUSE[:3])) == fit.PAUSE[3]
    # An episode without a plot of its own borrows its series'
    episode["Overview"] = ""
    assert playing.describe(episode, spanish, series={"Overview": "La serie."})["pauseplot"] == "La serie."


def test_the_pause_screens_logo():
    def image_url(owner, kind, tag, **size):
        return "{}/{}/{}?{}x{}".format(owner, kind, tag, size["maxWidth"], size["maxHeight"])
    episode = dict(la_niebla(), ParentLogoItemId="s1", ParentLogoImageTag="t1")
    assert playing.logo_url(episode, image_url) == "s1/Logo/t1?600x84"  # its 600x84 box
    assert playing.logo_url(episode, image_url, dark={"t1"}) == ""
    assert playing.logo_url({"Id": "m", "Type": "Movie"}, image_url) == ""


def test_how_it_plays():
    assert playing.method("DirectPlay") == playing.method("DirectStream") == "direct"
    assert playing.method("Transcode") == "convert"
    assert playing.method(None) == ""
    assert playing.quality_text("4K", "dolbyvision") == "4K HDR"
    assert playing.quality_text("1080") == "1080p"
    assert playing.quality_text("480") == "SD"
    assert playing.quality_text("") == ""
    film = {"MediaSources": [{"Id": "a"}, {"Id": "b"}]}
    assert playing.other_versions(film) == 1
    assert playing.other_versions(film, copies=2) == 3
    assert playing.other_versions({}) == 0


# ----- Buscar subtítulos ---------------------------------------------------------------------

def test_what_kodis_subtitle_search_is_told():
    film = {"Type": "Movie", "Name": "Ámbar", "OriginalTitle": "Amber", "ProductionYear": 2023,
            "ProviderIds": {"Imdb": "tt1234567", "Tmdb": "98765"}}
    told = playing.search_ids(film)
    assert told["original"] == "Amber" and told["year"] == 2023 and told["title"] == "Ámbar"
    assert told["ids"] == {"imdb": "tt1234567", "tmdb": "98765"}
    assert told["show"] == "" and told["season"] is None
    episode = {"Type": "Episode", "Name": "La niebla", "SeriesName": "Orilla Norte", "ParentIndexNumber": 2,
               "IndexNumber": 6, "ProviderIds": {"Imdb": "tt7654321", "Tmdb": "62420"}, "ProductionYear": 2025}
    series = {"Name": "Orilla Norte", "ProviderIds": {"Imdb": "tt1111111", "Tvdb": "424242", "Tmdb": "5555"},
              "ProductionYear": 2024}
    told = playing.search_ids(episode, series)
    # OpenSubtitles' add-on finds an episode by its own ids (imdbepisode, tmdbepisode); the series'
    # go under the plain names, and the year is the series'
    assert told["ids"] == {"imdb": "tt1111111", "tmdb": "5555", "tvdb": "424242",
                           "imdbepisode": "tt7654321", "tmdbepisode": "62420"}
    assert (told["original"], told["year"], told["show"], told["season"], told["episode"]) == (
        "", 2024, "Orilla Norte", 2, 6)
    assert playing.search_ids({"Type": "Movie"})["ids"] == {}


def season_items(count=8, played=5, started=None, playing=6):
    """Orilla Norte's second season as /Shows/{id}/Episodes gives it (invented)."""
    items = []
    for number in range(1, count + 1):
        user = {"Played": number <= played}
        if number == started:
            user.update(PlaybackPositionTicks=19 * 60 * T, PlayedPercentage=38.0)
        items.append({"Id": "s2e{}".format(number), "Type": "Episode", "IndexNumber": number, "ParentIndexNumber": 2,
                      "Name": "Episodio {}".format(number), "RunTimeTicks": 50 * 60 * T, "UserData": user,
                      "ImageTags": {"Primary": "t{}".format(number)}, "SeasonId": "s2"})
    return items


def test_the_episodios_panel_as_in_mockup_125(spanish):
    image = lambda item_id, kind, tag, **size: "img://" + item_id  # noqa: E731
    rows = playing.episode_rows(season_items(started=7), spanish, image, "s2e6")
    assert rows["ecount"] == "8" and rows["eat"] == "5"  # it opens on the one playing
    assert rows["e1"] == "E1 · Episodio 1" and rows["e1.seen"] == "true" and rows["e1.meta"] == "50 min"
    assert rows["e6.meta"] == "Viendo ahora" and rows["e6.playing"] == "true" and rows["e6.ticks"] == "0"
    # Begun: its bar, what is left, and OK resumes it there
    assert rows["e7.percent"] == "38" and rows["e7.meta"] == "50 min · quedan 31 min"
    assert rows["e7.ticks"] == str(19 * 60 * T) and rows["e7.playing"] == ""
    assert rows["e8.thumb"] == "img://s2e8" and rows["e8.id"] == "s2e8" and rows["e9"] == ""
    assert len(rows) == 2 + 10 * playing.EPISODE_ROWS


def test_filler_and_recaps_in_the_episodios_panel(spanish):
    """Mockup 123: RELLENO and RESUMEN on the rows MyAnimeList flags (kodyfin.filler's marks)."""
    from kodyfin import filler
    words = filler.Texts()
    words.filler, words.recap = "RELLENO", "RESUMEN"
    marks = {"s2e7": "filler", "s2e8": "recap", "elsewhere": "filler"}
    rows = playing.episode_rows(season_items(), spanish, lambda *args, **size: "", "s2e6", marks, words)
    assert (rows["e7.tag"], rows["e7.tagw"]) == ("RELLENO", "80")
    assert (rows["e8.tag"], rows["e8.tagw"]) == ("RESUMEN", "80")
    assert rows["e6.tag"] == rows["e6.tagw"] == "" and rows["e9.tag"] == ""
    # Without marks or their texts, nothing
    assert playing.episode_rows(season_items(), spanish, lambda *args, **size: "", "s2e6", marks)["e7.tag"] == ""


def test_a_finished_episode_starts_over_and_long_titles_fit(spanish):
    items = season_items(played=8)
    items[2]["UserData"].update(PlaybackPositionTicks=10 * 60 * T, PlayedPercentage=20.0)  # watched again
    items[3]["Name"] = "De cómo el doctor Sancristóbal llegó a San Martín del Sella el día de la patrona"
    rows = playing.episode_rows(items, spanish, lambda *args, **size: "", "elsewhere")
    assert rows["e3.ticks"] == "0" and rows["e3.percent"] == "20"  # the bar, but OK starts it over
    assert rows["eat"] == ""  # this season does not hold the one playing
    assert rows["e4"].endswith(fit.ELLIPSIS)
    assert fit.width(rows["e4"], *playing.EPISODE_TITLE[:2]) <= playing.EPISODE_TITLE[2]


def test_a_season_longer_than_the_panel_shows_the_one_playing(spanish):
    items = season_items(count=150, played=0)
    rows = playing.episode_rows(items, spanish, lambda *args, **size: "", "s2e120")
    assert rows["ecount"] == str(playing.EPISODE_ROWS)
    assert rows["e{}.id".format(int(rows["eat"]) + 1)] == "s2e120"
    rows = playing.episode_rows(items, spanish, lambda *args, **size: "", "s2e149")
    assert rows["e60.id"] == "s2e150" and rows["e{}.id".format(int(rows["eat"]) + 1)] == "s2e149"


def test_the_season_row(spanish):
    from kodyfin import pages
    seasons = pages.season_list([{"Id": "s0", "IndexNumber": 0, "ChildCount": 2},
                                 {"Id": "s1", "IndexNumber": 1, "ChildCount": 8},
                                 {"Id": "s2", "IndexNumber": 2, "ChildCount": 1}], spanish)
    assert playing.season_row(seasons, 0, spanish) == {"season": "Temporada 1", "seasonsub": "8 episodios",
                                                        "sprev": "", "snext": "true"}
    assert playing.season_row(seasons, 1, spanish)["seasonsub"] == "1 episodio"
    assert playing.season_row(seasons, 2, spanish)["season"] == "Especiales"  # the specials last
    assert playing.season_row(seasons, 2, spanish)["snext"] == ""
    assert playing.season_row([], 0, spanish)["season"] == ""


def test_the_players_own_line_writes_only_the_numbers_kodi_has():
    # An episode Kodyfin does not describe (PlayerSubtitle): each number with its letter only when Kodi
    # has it, as an extra in no season said 'T · E · ...'
    import xml.etree.ElementTree as ET
    from pathlib import Path
    skin = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv" / "1080i" / "PlayerIncludes.xml"
    variable = next(v for v in ET.parse(skin).getroot().iter("variable") if v.get("name") == "PlayerSubtitle")
    episode = "!String.IsEmpty(VideoPlayer.TVShowTitle)"
    shown = [v.text for v in variable.findall("value") if v.get("condition") == episode]
    assert shown == ["$INFO[VideoPlayer.Season,$LOCALIZE[31020], · ]$INFO[VideoPlayer.Episode,$LOCALIZE[31021], · ]"
                     "$INFO[VideoPlayer.Title]"]
