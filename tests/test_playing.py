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
    assert found["age"] == "12" and found["agew"] == "40"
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


def test_genres_in_spanish_as_on_the_hero(spanish):
    found = playing.describe(la_niebla(), spanish, series={"Genres": ["Sci-Fi & Fantasy", "Drama"]})
    assert found["meta"] == "2025 · 52 min · Ciencia ficción"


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
    assert rows["p2.tone"] and rows["p3"] == "" and rows["p20.photo"] == ""
    assert len(rows) == 1 + 5 * playing.CAST_ROWS
    assert playing.cast_rows({"People": []}, spanish, None)["pcount"] == ""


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
        return "{}/{}/{}?{}".format(owner, kind, tag, size["maxWidth"])
    episode = dict(la_niebla(), ParentLogoItemId="s1", ParentLogoImageTag="t1")
    assert playing.logo_url(episode, image_url) == "s1/Logo/t1?640"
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
