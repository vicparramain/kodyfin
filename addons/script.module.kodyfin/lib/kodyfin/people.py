"""People: the word for what someone is known for. Pure: the caller passes the texts
(localised by the plugin from its strings.po)."""

# TMDb's gender codes: 0 not set, 1 female, 2 male, 3 non-binary
FEMALE, MALE = 1, 2
# TMDb's departments we name, besides acting and directing -> Texts attribute
DEPARTMENTS = {"Writing": "writing", "Production": "production", "Creator": "creator", "Sound": "sound",
               "Camera": "camera", "Editing": "editing"}


class Texts(object):
    """Role words. English here; the plugin fills them from strings.po."""
    actress = "Actress"
    actor = "Actor"
    performer = "Performer"  # acting, when TMDb gives no gender or a non-binary one
    director_female = "Director"
    director_male = "Director"
    directing = "Director"  # no gender: "Dirección" in Spanish
    writing = "Writer"
    production = "Producer"
    creator = "Creator"
    sound = "Sound"
    camera = "Cinematography"
    editing = "Editing"


def role(department, gender, texts):
    """Actriz, Actor or Intérprete for acting; Directora, Director or Dirección for directing;
    the department's word for the others we name; "" for the rest."""
    if department == "Acting":
        return texts.actress if gender == FEMALE else texts.actor if gender == MALE else texts.performer
    if department == "Directing":
        return (texts.director_female if gender == FEMALE else texts.director_male if gender == MALE
                else texts.directing)
    name = DEPARTMENTS.get(department)
    return getattr(texts, name) if name else ""
