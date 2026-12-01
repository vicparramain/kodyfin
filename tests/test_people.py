"""People: what someone is known for, and the person page's data, from made-up TMDb answers."""

from kodyfin import people


class Spanish(people.Texts):
    actress, actor, performer = "Actriz", "Actor", "Intérprete"
    director_female, director_male, directing = "Directora", "Director", "Dirección"
    writing, production, sound = "Guion", "Producción", "Sonido"
    as_role = "como {role}"
    voiced, narrator, various = "{role} (voz)", "Narración", "Varios personajes"


TODAY = "2026-11-29"


def film(tmdb_id, title, date, popularity, **fields):
    credit = {"id": tmdb_id, "title": title, "original_title": title, "release_date": date,
              "poster_path": "/p{}.jpg".format(tmdb_id), "popularity": popularity, "genre_ids": [18], "adult": False}
    credit.update(fields)
    return credit


def show(tmdb_id, name, date, popularity, **fields):
    credit = {"id": tmdb_id, "name": name, "original_name": name, "first_air_date": date,
              "poster_path": "/s{}.jpg".format(tmdb_id), "popularity": popularity, "genre_ids": [18],
              "episode_count": 8, "adult": False}
    credit.update(fields)
    return credit


def marta(**fields):
    """A made-up actress who also directs, in TMDb's shape (person with appended parts)."""
    data = {
        "id": 11, "name": "Marta Solís", "biography": "", "birthday": "1984-03-12",
        "place_of_birth": "Sevilla, Andalucía, España", "known_for_department": "Acting", "gender": 1,
        "profile_path": "/marta.jpg", "popularity": 12.5, "also_known_as": ["M. Solís"],
        "movie_credits": {
            "cast": [
                film(1, "Ámbar", "2023-05-01", 40.0, character="Lucía", credit_id="a", order=0),
                film(2, "Hielo fino", "2024-01-10", 55.0, character="Irene"),
                film(3, "Palomas", "2019-09-20", 8.0, character="Herself (archive footage)"),
                film(4, "Cal viva", "2027-02-01", 90.0, character="Ana"),  # not out yet
                film(5, "Sin fecha", "", 70.0, character="Ana"),  # no date
                film(6, "Rosa", "2012-04-04", 3.0, character="Rosa", adult=True),
                film(7, "Lince", "2015-06-06", 20.0, character=""),
            ],
            "crew": [
                film(1, "Ámbar", "2023-05-01", 40.0, department="Directing", job="Director"),
                film(1, "Ámbar", "2023-05-01", 40.0, department="Writing", job="Screenplay"),
                film(8, "Distancia", "2021-02-02", 15.0, department="Directing", job="Director"),
                film(9, "Cometa", "2020-02-02", 30.0, department="Crew", job="Thanks"),
            ],
        },
        "tv_credits": {
            "cast": [
                show(21, "Orilla norte", "2021-10-01", 33.0, character="Lucía Varela"),
                show(22, "Buenas noches", "2018-01-01", 60.0, character="Guest", genre_ids=[10767]),
                show(23, "Telediario", "2010-01-01", 50.0, character="Presenter", genre_ids=[10763]),
                show(24, "La isla", "2016-01-01", 45.0, character="Concursante", genre_ids=[10764, 18]),
                show(25, "Documentos", "2020-05-05", 12.0, character="Self - Host", genre_ids=[99]),
                show(26, "Doce lunas", "2022-03-03", 33.0, character="Elena"),
            ],
            "crew": [
                show(27, "Raíces", "2017-01-01", 5.0, department="Production", job="Executive Producer"),
                show(22, "Buenas noches", "2018-01-01", 60.0, department="Writing", job="Writer",
                     genre_ids=[10767]),
            ],
        },
        "translations": {"translations": [
            {"iso_639_1": "fr", "iso_3166_1": "FR", "name": "Français", "data": {"biography": "Actrice."}},
            {"iso_639_1": "en", "iso_3166_1": "GB", "name": "English", "data": {"biography": "British bio."}},
            {"iso_639_1": "en", "iso_3166_1": "US", "name": "English", "data": {"biography": "American bio."}},
            {"iso_639_1": "es", "iso_3166_1": "MX", "name": "Español", "data": {"biography": ""}},
        ]},
    }
    data.update(fields)
    return data


def test_acting_follows_tmdb_gender_and_falls_back_to_a_neutral_word():
    texts = Spanish()
    assert people.role("Acting", 1, texts) == "Actriz"
    assert people.role("Acting", 2, texts) == "Actor"
    assert people.role("Acting", 0, texts) == "Intérprete"  # TMDb does not know
    assert people.role("Acting", 3, texts) == "Intérprete"  # non-binary


def test_directing_follows_gender_too():
    texts = Spanish()
    assert people.role("Directing", 1, texts) == "Directora"
    assert people.role("Directing", 2, texts) == "Director"
    assert people.role("Directing", 0, texts) == "Dirección"


def test_other_departments_have_one_word_and_unknown_ones_none():
    texts = Spanish()
    assert people.role("Writing", 1, texts) == "Guion"
    assert people.role("Editing", 2, texts) == "Editing"  # English until the plugin localises it
    assert people.role("Costume & Make-Up", 1, texts) == ""
    assert people.role("", 0, texts) == ""


def test_the_bio_in_spanish_else_in_english_from_the_united_states_first():
    assert people.biography(marta(biography="  Empezó en el teatro.  ")) == "Empezó en el teatro."
    assert people.biography(marta()) == "American bio."  # the Mexican Spanish one is empty
    spanish = marta()
    spanish["translations"]["translations"].append(
        {"iso_639_1": "es", "iso_3166_1": "ES", "data": {"biography": "Bio de España."}})
    spanish["translations"]["translations"][3]["data"]["biography"] = "Bio de México."
    assert people.biography(spanish) == "Bio de España."
    assert people.biography(marta(translations={"translations": []})) == ""


def test_the_meta_line_is_role_birth_year_and_town():
    texts = Spanish()
    assert people.meta(marta(), texts) == "Actriz · 1984 · Sevilla"
    assert people.meta(marta(place_of_birth="Seville, Andalusia, Spain"), texts) == "Actriz · 1984 · Seville"
    assert people.meta(marta(birthday=None, place_of_birth=None, gender=0), texts) == "Intérprete"
    assert people.meta(marta(known_for_department="Visual Effects", birthday="", place_of_birth=""), texts) == ""


def test_one_entry_per_title_most_popular_first_with_the_left_out_ones_gone():
    titles = people.credits(marta(), TODAY)
    assert [(title.kind, title.tmdb, title.title) for title in titles] == [
        ("Movie", "2", "Hielo fino"),  # 55
        ("Movie", "1", "Ámbar"),  # 40, cast and crew in one entry
        ("Series", "26", "Doce lunas"),  # 33, the newer of two at 33
        ("Series", "21", "Orilla norte"),
        ("Movie", "7", "Lince"),
        ("Movie", "8", "Distancia"),
        ("Series", "27", "Raíces"),
    ]
    amber = titles[1]
    assert amber.year == 2023 and amber.date == "2023-05-01" and amber.poster == "/p1.jpg"
    assert amber.characters == ("Lucía",) and amber.departments == ("Directing", "Writing")
    # Left out: as herself (3, 25), not out yet (4), no date (5), adult (6), thanks only (9),
    # talk, news and reality shows (22, 23, 24) in cast and crew
    assert not {"3", "4", "5", "6", "9", "22", "23", "24", "25"} & {title.tmdb for title in titles}


def test_appearing_as_oneself_in_english_or_spanish():
    for character in ("Self", "Self - Host", "Himself", "Herself (archive footage)", "Themselves", "Él mismo",
                      "ella misma", "Sí mismo"):
        assert people.is_self(character), character
    for character in ("Selfridge", "Lucía", "", None, "Host"):
        assert not people.is_self(character), character


def test_a_title_without_a_spanish_name_keeps_the_original():
    data = marta(movie_credits={"cast": [film(1, "", "2020-01-01", 1.0, original_title="Amber")], "crew": []},
                 tv_credits={})
    assert [title.title for title in people.credits(data, TODAY)] == ["Amber"]


def test_the_role_line_says_the_part_or_else_the_work():
    texts = Spanish()
    titles = {title.tmdb: title for title in people.credits(marta(), TODAY)}
    assert people.role_text(titles["1"], texts) == "como Lucía"
    assert people.role_text(titles["8"], texts) == "Dirección"
    assert people.role_text(titles["27"], texts) == "Producción"
    assert people.role_text(titles["7"], texts) == ""  # cast without a character
    assert people.line(titles["1"], texts) == "Ámbar · 2023 · como Lucía"
    assert people.line(titles["21"], texts, "Serie") == "Orilla norte · Serie · 2021 · como Lucía Varela"
    long_role = titles["1"]._replace(characters=("Lucía, la hermana mayor de la familia Varela",))
    assert people.role_text(long_role, texts) == "como Lucía, la hermana mayor de la…"
    unbroken = titles["1"]._replace(characters=("Abcdefghijklmnopqrstuvwxyzabcdefghijklmnopq",))
    assert len(people.role_text(unbroken, texts)) == people.ROLE_LENGTH
    both = titles["1"]._replace(characters=(), departments=("Directing", "Writing", "Sound"))
    assert people.role_text(both, texts) == "Dirección, Guion"


def test_roles_read_as_in_reparto():
    # TMDb's English notes and words, said as the item pages' Reparto says them (kodyfin.roles)
    texts = Spanish()
    title = people.credits(marta(), TODAY)[0]
    assert people.role_text(title._replace(characters=("Woody Boyd (voice)",)), texts) == "como Woody Boyd (voz)"
    assert people.role_text(title._replace(characters=("Waitress (uncredited)", "Ana")), texts) ==         "como Waitress / Ana"
    assert people.role_text(title._replace(characters=("Narrator",), departments=("Writing",)), texts) ==         "Narración"
    assert people.role_text(title._replace(characters=("Guest",), departments=("Writing",)), texts) == "Guion"


def test_jellyfin_first_then_the_users_services_and_nothing_else():
    titles = people.credits(marta(), TODAY)
    on_server = {("Movie", "1"), ("Series", "21"), ("Movie", "8")}
    # Films 2 and 7 and series 27 are on the user's services; 26 is on none: it is not shown. Film 8 is on
    # a service too, but the server has it: it is Jellyfin's
    on_services = {("Movie", "2"), ("Movie", "7"), ("Series", "27"), ("Movie", "8")}
    assert people.counts(titles, on_server, on_services) == {"all": 6, "movies": 4, "shows": 2}
    found = people.rows(titles, on_server, on_services)
    assert [t.tmdb for t in found["all"].server] == ["1", "21", "8"]
    assert [t.tmdb for t in found["all"].services] == ["2", "7", "27"]
    assert (found["all"].server_total, found["all"].services_total) == (3, 3)
    assert [t.tmdb for t in found["movies"].server] == ["1", "8"] and [t.tmdb for t in found["movies"].services] == ["2", "7"]
    assert [t.tmdb for t in found["shows"].server] == ["21"] and [t.tmdb for t in found["shows"].services] == ["27"]
    # No service of the user's has anything: the server's titles alone
    alone = people.rows(titles, on_server)
    assert alone["all"].services == [] and people.counts(titles, on_server)["all"] == 3
    assert set(people.FILTERS) == {"all", "movies", "shows"}


def test_rows_hold_twenty_and_count_them_all():
    data = marta(movie_credits={"cast": [film(n, "Film {}".format(n), "2020-01-01", float(n), character="X")
                                         for n in range(1, 31)], "crew": []}, tv_credits={})
    titles = people.credits(data, TODAY)
    everywhere = {("Movie", str(n)) for n in range(1, 31)}
    found = people.rows(titles, {("Movie", "30")}, everywhere)
    assert len(found["all"].services) == 20 and found["all"].services_total == 29
    assert found["all"].services[0].tmdb == "29" and found["all"].server_total == 1


def test_a_namesake_is_told_apart_by_the_title_of_the_page():
    data = marta()
    assert people.has_credit(data, "Movie", "1") and people.has_credit(data, "Movie", 8)
    assert people.has_credit(data, "Series", "27") and not people.has_credit(data, "Series", "1")
    assert not people.has_credit({}, "Movie", "1")


def test_the_eyebrow_says_where_the_page_came_from():
    assert people.eyebrow("Reparto", "Ámbar", 2023) == "REPARTO · ÁMBAR (2023)"
    assert people.eyebrow("Reparto", "Orilla norte") == "REPARTO · ORILLA NORTE"


def test_the_copy_kept_for_a_week_holds_only_what_the_page_reads():
    data = marta(biography="Bio.")
    kept = people.trim(data)
    assert "also_known_as" not in kept and "popularity" not in kept
    assert kept["name"] == "Marta Solís" and kept["gender"] == 1
    assert kept["movie_credits"]["cast"][0] == {
        "id": 1, "title": "Ámbar", "original_title": "Ámbar", "release_date": "2023-05-01",
        "poster_path": "/p1.jpg", "popularity": 40.0, "genre_ids": [18], "character": "Lucía"}
    assert [entry["iso_3166_1"] for entry in kept["translations"]["translations"]] == ["GB", "US"]
    # The page reads the trimmed copy as it reads TMDb's answer
    assert people.credits(kept, TODAY) == people.credits(data, TODAY)
    assert people.biography(kept) == "Bio." and people.meta(kept, Spanish()) == people.meta(data, Spanish())
    assert people.trim({}) == {"movie_credits": {"cast": [], "crew": []}, "tv_credits": {"cast": [], "crew": []},
                               "translations": {"translations": []}}


def test_a_name_the_fonts_cannot_draw_gives_way_to_one_they_can():
    # Kodi draws a letter its font lacks as an empty box: a voice actor named in kanji on TMDb showed
    # as a row of them, the person page's title and a Reparto card's name (the PC, 1 December 2026)
    assert people.drawn("Marta Solís") and people.drawn("Akari Mōrino") and people.drawn("Ольга") and people.drawn("")
    assert not people.drawn("森野 灯") and not people.drawn("김 민지") and not people.drawn("Kim 민지")
    invented = marta(name="森野 灯", also_known_as=["もりの あかり", "Akari Mōrino", "Akari Morino"])
    kept = people.trim(invented)
    assert kept["also_known_as"] == ["Akari Mōrino", "Akari Morino"]
    assert people.display_name(kept) == people.display_name(invented) == "Akari Mōrino"
    # none of TMDb's: the server's, when the fonts can draw it; else TMDb's all the same
    alone = marta(name="森野 灯", also_known_as=["もりの あかり"])
    assert people.trim(alone)["also_known_as"] == []  # kept empty: the copy says it was looked at
    assert people.display_name(alone, "Akari Morino") == "Akari Morino"
    assert people.display_name(alone, "森野灯") == "森野 灯"
    assert people.display_name(marta(), "Otro nombre") == "Marta Solís"
    assert people.display_name({"name": ""}, "Marta") == "Marta"
