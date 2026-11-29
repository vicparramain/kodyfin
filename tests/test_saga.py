"""A film's saga: its collection from the server or TMDb, kept, and its films in release order."""

import datetime

import pytest

from kodyfin import saga, tmdb

TODAY = datetime.date(2026, 11, 29)


class FakeTmdb(object):
    def __init__(self, films=None, collections=None, fail=False):
        self.films, self.collections, self.fail = films or {}, collections or {}, fail
        self.calls, self.closed = [], False

    def movie(self, film):
        self.calls.append("movie " + film)
        if self.fail:
            raise tmdb.TmdbError("GET /3/movie: HTTP 500")
        return self.films.get(film), []

    def collection_info(self, collection):
        self.calls.append("collection " + collection)
        return self.collections[collection]

    def close(self):
        self.closed = True


def film(tmdb_id, collection=None):
    ids = {"Tmdb": tmdb_id}
    if collection:
        ids["TmdbCollection"] = collection
    return {"Id": "x" + tmdb_id, "Type": "Movie", "ProviderIds": ids}


PARTS = ("Marea Viva - Colección", [("1", "2016-03-01"), ("2", "2019-05-01"), ("3", "2022-10-01"),
                                     ("4", "2025-02-01"), ("5", "2027-01-01"), ("6", "")])


def test_names_lose_tmdbs_last_word():
    assert saga.clean_name("Harry Potter - Colección") == "Harry Potter"
    assert saga.clean_name("Batman (El caballero oscuro) - Colección") == "Batman (El caballero oscuro)"
    assert saga.clean_name("The Matrix Collection") == "The Matrix"
    assert saga.clean_name("Colección Star Wars") == "Star Wars"
    assert saga.clean_name("Colección") == "Colección"  # nothing left: as it was


def test_the_servers_collection_counts_only_when_it_is_not_the_films_own_id():
    assert saga.own_collection(film("603", "2344")) == "2344"
    assert saga.own_collection(film("603", "603")) is None  # the server's way of saying nothing
    assert saga.own_collection(film("603")) is None


def test_a_saga_from_the_servers_collection_asks_tmdb_once_for_its_films(tmp_path):
    fake = FakeTmdb(collections={"C": PARTS})
    cache = saga.Cache(str(tmp_path / "sagas.json"), now=1000)
    found = saga.lookup(film("3", "C"), cache, lambda: fake, TODAY)
    assert found == saga.Saga("C", "Marea Viva", ["1", "2", "3", "4"])  # unreleased ones left out
    assert fake.calls == ["collection C"] and fake.closed
    cache.save()
    again = FakeTmdb()
    assert saga.lookup(film("2", "C"), saga.Cache(str(tmp_path / "sagas.json"), now=2000), lambda: again,
                       TODAY).films == ["1", "2", "3", "4"]
    assert again.calls == []  # kept


def test_without_the_servers_collection_tmdb_says_and_is_kept(tmp_path):
    fake = FakeTmdb(films={"3": "C"}, collections={"C": PARTS})
    cache = saga.Cache(str(tmp_path / "sagas.json"), now=1000)
    assert saga.lookup(film("3", "3"), cache, lambda: fake, TODAY).collection == "C"
    assert fake.calls == ["movie 3", "collection C"]
    lonely = FakeTmdb()
    assert saga.lookup(film("8"), cache, lambda: lonely, TODAY) is None
    assert lonely.calls == ["movie 8"]
    assert saga.lookup(film("8"), cache, lambda: FakeTmdb(fail=True), TODAY) is None  # kept as none


def test_old_answers_are_asked_again(tmp_path):
    path = str(tmp_path / "sagas.json")
    cache = saga.Cache(path, now=0)
    cache.put("film/3", "C")
    cache.put("collection/C", ["Marea Viva - Colección", [["1", "2016-03-01"], ["3", "2022-10-01"]]])
    cache.save()
    later = saga.Cache(path, now=saga.KEEP_COLLECTION + 1)
    fake = FakeTmdb(collections={"C": PARTS})
    assert saga.lookup(film("3"), later, lambda: fake, TODAY).films == ["1", "2", "3", "4"]
    assert fake.calls == ["collection C"]  # the film's collection is kept longer


def test_without_a_key_only_what_is_kept_answers(tmp_path):
    cache = saga.Cache(str(tmp_path / "sagas.json"), now=0)
    assert saga.lookup(film("3", "C"), cache, None, TODAY) is None
    assert saga.lookup({"Id": "x", "ProviderIds": {}}, cache, None, TODAY) is None


def test_tmdb_failing_is_the_callers_to_handle(tmp_path):
    fake = FakeTmdb(fail=True)
    with pytest.raises(tmdb.TmdbError):
        saga.lookup(film("3"), saga.Cache(str(tmp_path / "s.json")), lambda: fake, TODAY)
    assert fake.closed


def test_the_film_on_show_keeps_its_place_whatever_tmdb_dates_it():
    assert saga.released([("1", "2016-03-01"), ("2", "2030-01-01")], TODAY, keep=("2",)) == ["1", "2"]
    assert saga.released([("1", "2016-03-01"), ("2", "")], TODAY) == ["1"]
