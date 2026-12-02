"""kodyfin.xray (¿Quién es este?) and kodyfin.scenes (Buscar una escena), on the boards' invented Orilla Norte
(tests/fixtures/recap_invented.json), whose episode in progress goes on after the point with words no request
or answer may hold. Its cast, its ids and Gemini's answers here are invented too: nothing comes from a server."""

import json

import pytest

from kodyfin import ai, recap, scenes, xray
from kodyfin import subtitletext as st

PEOPLE = [
    {"Id": "xr-person-1", "Name": "Daniel Grau", "Role": "Tomás Arrieta", "Type": "Actor", "PrimaryImageTag": "t1"},
    {"Id": "xr-person-2", "Name": "Lucía Ferrer", "Role": "Inés Salgado", "Type": "Actor"},
    {"Id": "xr-person-3", "Name": "Carmen Vidal", "Role": "Rosa (voice)", "Type": "GuestStar"},
    {"Id": "xr-person-4", "Name": "Iván Soler", "Role": "Marcos Elorza", "Type": "Actor"},
    {"Id": "xr-person-5", "Name": "Pau Riba", "Role": "Guard 2", "Type": "Actor"},
    {"Id": "xr-person-6", "Name": "Eva Sanz", "Role": "Self", "Type": "Actor"},
    {"Id": "xr-person-7", "Name": "Jorge Mas", "Role": "", "Type": "Director"},
]


@pytest.fixture
def sample(fixture):
    data = fixture("recap_invented")
    data["cues"] = [st.Cue(*cue) for cue in data["cues"]]
    return data


def replaying(answer):
    """A Gemini client that answers `answer` (the model's JSON) and keeps what was sent."""
    sent = []
    body = {"candidates": [{"content": {"parts": [{"text": json.dumps(answer, ensure_ascii=False)}]},
                            "finishReason": "STOP"}],
            "usageMetadata": {"promptTokenCount": 900, "candidatesTokenCount": 60}, "modelVersion": "gemini-test"}

    def transport(method, target, headers, data):
        sent.append(json.loads(data.decode("utf-8")))
        return 200, {}, json.dumps(body).encode("utf-8")
    return ai.Client("key", transport=transport, sleep=lambda seconds: None), sent


# ----- who is around ------------------------------------------------------------------------------

def test_the_cast_is_found_by_its_characters_names():
    found = xray.cast(PEOPLE)
    assert [(person["Id"], character, words) for person, character, words in found] == [
        ("xr-person-1", "Tomás Arrieta", ["tomas", "arrieta"]), ("xr-person-2", "Inés Salgado", ["ines", "salgado"]),
        ("xr-person-3", "Rosa", ["rosa"]), ("xr-person-4", "Marcos Elorza", ["marcos", "elorza"])]
    # Titles, kin and trades are no one's name; a family name two characters share stands for neither
    assert xray.name_words("Dr. Elena Ruiz") == ["elena", "ruiz"] and xray.name_words("Young Arya") == ["arya"]
    shared = xray.cast([{"Name": "A", "Role": "Cersei Lannister", "Type": "Actor"},
                        {"Name": "B", "Role": "Jaime Lannister", "Type": "Actor"}])
    assert [words for _, _, words in shared] == [["cersei"], ["jaime"]]


def test_around_the_moment_are_those_named_before_it(sample):
    # At the point only Tomás is named in the last ten minutes; Inés last at minute 24
    found = xray.around(sample["cues"], sample["point"], PEOPLE)
    assert [entry.character for entry in found] == ["Tomás Arrieta"]
    assert found[0].said == ["Tomás"] and found[0].person["Id"] == "xr-person-1"
    # Rosa twice in the last five minutes; with one name there, the last ten add Inés, the most named first
    assert [entry.character for entry in xray.around(sample["cues"], 700, PEOPLE)] == ["Rosa", "Inés Salgado"]
    # Marcos is named only after the point: around a later moment, never around the point
    later = [entry.character for entry in xray.around(sample["cues"], 2300, PEOPLE)]
    assert later == ["Marcos Elorza", "Inés Salgado"]
    assert "Marcos Elorza" not in [entry.character for entry in found]


def test_a_name_that_is_also_a_word_counts_at_a_sentence_start_only_when_never_written_small():
    cues = [st.Cue(10, 12, "La camisa rosa está en la cala."), st.Cue(20, 22, "Rosa dice que no.")]
    assert xray.around(cues, 30, PEOPLE) == []
    cues.append(st.Cue(25, 27, "Mira, es Rosa."))
    assert [entry.character for entry in xray.around(cues, 30, PEOPLE)] == ["Rosa"]


# ----- the request and its answer ------------------------------------------------------------------

MOMENT = 1830  # Tomás named a moment ago, Inés six minutes before


def test_the_request_holds_the_dialogue_up_to_the_point_and_the_names_found(sample):
    found = xray.around(sample["cues"], MOMENT, PEOPLE)
    data = xray.xray_input(sample["cues"], MOMENT, found)
    system, text, schema = xray.prompt(data)
    assert data["until"] == 30 and [entry["n"] for entry in data["characters"]] == [1, 2]
    assert ("1. Tomás Arrieta (Tomás). Se le nombra en: «Tomás, ¿has visto lo que pone en el registro?» · "
            "«Tomás, la radio no tiene corriente.»\n2. Inés Salgado (Inés). Se le nombra en: ") in text
    assert data["characters"][1]["lines"] == ["Alguien lo corrigió, Inés. Con otra letra.", "Inés, deberíamos irnos."]
    assert "Y aun así se enciende." not in text and not any(word in text for word in sample["after"])
    # Never the actors, the title or an id
    assert not any(word in text + system for word in ("Daniel Grau", "Lucía Ferrer", "Orilla", "xr-person"))


def test_the_answer_keeps_the_numbers_sent_and_drops_what_the_text_never_says(sample):
    found = xray.around(sample["cues"], MOMENT, PEOPLE)
    data = xray.xray_input(sample["cues"], MOMENT, found, PEOPLE)
    assert "marcos" in data["unsaid"] and "grau" in data["unsaid"] and "tomas" not in data["unsaid"]
    client, sent = replaying({"personajes": [
        {"n": 1, "texto": "Busca con Inés quién corrigió el registro. La radio no tiene corriente."},
        {"n": 2, "texto": "Encuentra la nota de su padre. Marcos la espera en el puerto."},
        {"n": 7, "texto": "Alguien que no se ha pedido."},
        {"n": 1, "texto": "Repetido."}]})
    texts, dropped, answer = xray.ask(client, data)
    assert texts == {1: "Busca con Inés quién corrigió el registro. La radio no tiene corriente.",
                     2: "Encuentra la nota de su padre."}
    assert dropped == 1 and answer.usage["prompt"] == 900
    assert "unsaid" not in sent[0]["contents"][0]["parts"][0]["text"] and "Marcos" not in str(sent[0])
    config = sent[0]["generationConfig"]
    assert config["temperature"] == recap.TEMPERATURE and sent[0]["store"] is False
    with pytest.raises(ai.AiError):
        xray.answered({"otra": []}, data)


def test_the_panel_takes_the_blocks_that_fit():
    found = [xray.Found({}, "P{}".format(n), [], 1.0) for n in range(4)]
    long = "Una frase de las que ocupan sitio en el panel, " * 2
    shown = xray.fitted(found, {1: long, 2: long, 3: long, 4: long})
    assert 2 <= len(shown) < 4 and shown[0][1] == long
    assert len(xray.fitted(found, {})) == 4


# ----- Buscar una escena ------------------------------------------------------------------------------

def test_a_quote_is_read_from_the_request():
    assert scenes.wanted("cuando dicen «se acerca el invierno»") == ("se acerca el invierno", True)
    assert scenes.wanted('la frase "No respondas"') == ("No respondas", True)
    assert scenes.wanted("cuando dicen winter is coming") == ("winter is coming", True)
    assert scenes.wanted("cuando dice que se va") == ("cuando dice que se va", False)
    assert scenes.wanted("la escena del faro") == ("la escena del faro", False)


def test_a_quote_is_found_in_the_dialogue_without_asking(sample):
    cues = sample["cues"]
    assert scenes.local(cues, "cuando dice «no respondas»") == [20, 21]
    assert scenes.local(cues, "LA HORA DE LA VOZ") == [28]
    # A line split in two cues: found where it starts
    split = [st.Cue(1, 2, "Se acerca"), st.Cue(2, 3, "el invierno.")]
    assert scenes.local(split, "se acerca el invierno") == [0]
    assert scenes.local(cues, "la escena del restaurante") == []
    moments = scenes.moments(cues, [20, 35], sample["point"])
    assert moments[0] == scenes.Moment(20, cues[20].start - scenes.LEAD, "No respondas.", False)
    assert moments[1].ahead and moments[1].line == "Yo envié las cartas."
    assert scenes.clock(4350) == "1:12:30" and scenes.clock(2112) == "35:12"


def test_a_description_asks_for_numbers_only_and_keeps_those_sent(sample):
    data = scenes.described(sample["cues"], "cuando encuentran la nota del padre")
    system, text, schema = scenes.prompt(data)
    assert "19: Hay una nota pegada. Es la letra de mi padre." in text and "[5:00]" in text
    assert "Gaviotas" not in text and "Orilla" not in text
    client, sent = replaying({"lineas": [19, 19, 999, 0, 20]})
    indexes, answer = scenes.ask(client, data)
    assert indexes == [18, 19]
    assert sent[0]["generationConfig"]["temperature"] == recap.TEMPERATURE
    with pytest.raises(ai.AiError):
        scenes.answered({"otra": 1}, data)
