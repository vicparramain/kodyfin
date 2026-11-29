"""What a person is known for, in the UI's words."""

from kodyfin import people


class Spanish(people.Texts):
    actress, actor, performer = "Actriz", "Actor", "Intérprete"
    director_female, director_male, directing = "Directora", "Director", "Dirección"
    writing = "Guion"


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
