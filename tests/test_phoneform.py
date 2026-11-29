import threading
import urllib.error
import urllib.parse
import urllib.request

import pytest

from kodyfin import phoneform

TEXTS = {"eyebrow": "TMDB", "title": "Tu clave de TMDb", "intro": "Pega la clave.", "submit": "Enviar a la tele",
         "done": "Recibida", "empty": "Escribe algo", "already": "Ya la tiene la tele", "failed": "No se pudo"}


@pytest.fixture
def form():
    received = []

    def receive(values):
        received.append(values)
        if values["key"] == "good":
            return True, "Clave aceptada"
        return False, "TMDb no la acepta"

    page = phoneform.PhoneForm([phoneform.Field("key", "Clave", secret=True)], TEXTS, receive,
                               ports=(0,), host="127.0.0.1")
    page.received = received
    yield page
    page.close()


def fetch(url, data=None):
    body = urllib.parse.urlencode(data).encode() if data is not None else None
    try:
        with urllib.request.urlopen(urllib.request.Request(url, data=body), timeout=5) as response:
            return response.status, response.read().decode("utf-8")
    except urllib.error.HTTPError as error:
        return error.code, error.read().decode("utf-8")


def test_the_page_is_only_on_its_secret_path(form):
    url = form.url("127.0.0.1")
    assert url.endswith("/" + form.token) and len(form.token) == phoneform.TOKEN_LENGTH
    status, page = fetch(url)
    assert status == 200 and "Tu clave de TMDb" in page and 'type="password"' in page
    assert fetch(url.rsplit("/", 1)[0] + "/other")[0] == 404
    assert fetch(url.rsplit("/", 1)[0] + "/")[0] == 404


def test_a_refused_value_shows_the_form_again_without_the_secret(form):
    url = form.url("127.0.0.1")
    status, page = fetch(url, {"key": "  wrong  "})
    assert status == 200 and "TMDb no la acepta" in page
    assert "wrong" not in page  # a password is never sent back
    assert form.received == [{"key": "wrong"}]  # stripped
    assert not form.taken.is_set()


def test_a_taken_value_ends_the_form(form):
    url = form.url("127.0.0.1")
    status, page = fetch(url, {"key": "good"})
    assert status == 200 and "Clave aceptada" in page
    assert form.taken.is_set()
    # Later visits and posts only say it is done
    assert "Ya la tiene la tele" in fetch(url)[1]
    assert "Ya la tiene la tele" in fetch(url, {"key": "again"})[1]
    assert form.received == [{"key": "good"}]


def test_empty_and_oversized_posts_are_refused(form):
    url = form.url("127.0.0.1")
    assert "Escribe algo" in fetch(url, {"key": ""})[1]
    status, _ = fetch(url, {"key": "x" * (phoneform.MAX_BODY + 10)})
    assert status == 400
    assert form.received == []


def test_texts_are_escaped():
    page = phoneform.form_page({"title": "<b>&</b>", "intro": "a\"b"}, [phoneform.Field("n", "<i>")])
    assert "<b>&</b>" not in page and "&lt;b&gt;&amp;&lt;/b&gt;" in page and "&lt;i&gt;" in page


def test_a_check_that_fails_lets_the_phone_try_again():
    def receive(values):
        raise RuntimeError("no network")

    page = phoneform.PhoneForm([phoneform.Field("key", "Clave")], TEXTS, receive, ports=(0,), host="127.0.0.1")
    try:
        status, body = fetch(page.url("127.0.0.1"), {"key": "abc"})
        assert status == 200 and "No se pudo" in body and 'value="abc"' in body  # not a secret: kept
        assert not page.taken.is_set()
    finally:
        page.close()


def test_a_busy_port_moves_to_the_next():
    first = phoneform.PhoneForm([phoneform.Field("a", "A")], TEXTS, lambda v: (True, ""), ports=(0,),
                                host="127.0.0.1")
    try:
        second = phoneform.PhoneForm([phoneform.Field("a", "A")], TEXTS, lambda v: (True, ""),
                                     ports=(first.port, 0), host="127.0.0.1")
        assert second.port != first.port
        second.close()
    finally:
        first.close()


def test_tokens_avoid_letters_that_look_alike():
    tokens = {phoneform.new_token() for _ in range(200)}
    assert len(tokens) == 200
    assert not set("".join(tokens)) & set("01ilo")
    assert threading.active_count() >= 1
