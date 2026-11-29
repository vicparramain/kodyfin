import pytest

from kodyfin import roles


@pytest.mark.parametrize("raw, line", [
    # A character keeps its name
    ("Columbus", "como Columbus"),
    ("Spider-Man", "como Spider-Man"),
    ("Agent Smith - Younger", "como Agent Smith - Younger"),
    ("Waiter (uncredited)", "como Waiter"),
    ("Dr. Rhodes (segment \"The Lab\")", "como Dr. Rhodes"),
    ("Mike (as Mike Smith)", "como Mike"),
    ("Kid (young)", "como Kid (young)"),  # a note that says something stays
    # A voice role says so
    ("Woody (voice)", "como Woody (voz)"),
    ("Abuela (voz)", "como Abuela (voz)"),
    ("(voice)", "Voz"),
    ("Voice", "Voz"),
    ("Additional Voices (voice)", "Voces adicionales"),
    # What someone does on a show, in Spanish and without "como"
    ("Self - Host", "Presentación"),
    ("Herself - Host", "Presentación"),
    ("Host", "Presentación"),
    ("Presenter", "Presentación"),
    ("Self - Co-Host", "Copresentación"),
    ("Narrator", "Narración"),
    ("Narrator (voice)", "Narración"),
    ("Self - Narrator", "Narración"),
    ("Self - Judge", "Jurado"),
    ("Self - Contestant", "Concursante"),
    ("Various Characters", "Varios personajes"),
    # Themselves: said when the word gives the gender
    ("Himself", "como él mismo"),
    ("Herself (archive footage)", "como ella misma"),
    ("Himself - Guest", "como él mismo"),
    ("Él mismo", "como él mismo"),
    # Left out: nothing to say well
    ("Self", ""),
    ("Self (archive footage)", ""),
    ("Themselves", ""),
    ("Self - Guest", ""),
    ("Self - Musical Guest", ""),
    ("Guest", ""),
    ("(uncredited)", ""),
    ("", ""),
    (None, ""),
])
def test_roles_as_the_line_under_a_name(raw, line, spanish):
    assert roles.line(raw, spanish) == line


def test_english_texts_without_the_plugin():
    from kodyfin.present import Texts
    assert roles.line("Woody (voice)", Texts()) == "as Woody (voice)"
    assert roles.line("Self - Host", Texts()) == "Host"


@pytest.mark.parametrize("raw, name", [
    ("Columbus", "Columbus"),
    ("Woody (voice)", "Woody (voz)"),
    ("Waiter (uncredited)", "Waiter"),
    ("Self - Host", ""),  # what someone does is no character
    ("Narrator", ""),
    ("Himself", ""),
    ("Guest", ""),
])
def test_the_character_a_role_names(raw, name, spanish):
    # The person page joins up to two of these after one "como"
    assert roles.character(raw, spanish) == name
