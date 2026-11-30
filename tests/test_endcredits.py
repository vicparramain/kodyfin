"""Where the credits start without a sure mark (kodyfin.endcredits), on invented subtitles: the last
line of dialogue, what is no dialogue, a scene after the credits, and the order of the guesses."""

from kodyfin import endcredits, subtitletext
from kodyfin.segments import Mark

LENGTH = 6000.0  # 1 h 40 min


def srt(cues):
    def clock(seconds):
        whole = int(seconds)
        return "{:02d}:{:02d}:{:02d},{:03d}".format(whole // 3600, whole // 60 % 60, whole % 60,
                                                    int(round((seconds - whole) * 1000)))
    return "\n".join("{}\n{} --> {}\n{}\n".format(n + 1, clock(start), clock(end), text)
                     for n, (start, end, text) in enumerate(cues))


def talk(start, end, every=4.0):
    """A stretch of dialogue: a line every few seconds."""
    found, at = [], start
    while at < end:
        found.append((at, at + 2.5, "Línea a los {:.0f} s.".format(at)))
        at += every
    return found


def speech(cues):
    return endcredits.lines(subtitletext.parse(srt(cues), "srt"))


# The invented film: dialogue until 5560 s, the credits at 5600 s
FILM = talk(4800, 5560) + [(5557.5, 5560.0, "Hasta mañana, Inés.")]


def test_the_last_line_says_where_the_film_ends():
    found = speech(FILM)
    assert found[-1] == (5557.5, 5560.0)
    assert endcredits.film_end(found, LENGTH) == (5560.0, [])
    ending = endcredits.guess(LENGTH, found=found)
    assert ending == endcredits.Ending(5565.0, [], "dialogue")  # 5 s after it


def test_what_is_not_dialogue_is_left_out():
    late = [(5580, 5583, "[Música]"), (5600, 5604, "♪ Volveré a la orilla ♪"),
            (5604, 5608, "♪ Volveré a la orilla\ncuando caiga el sol"), (5608, 5612, "cuando caiga el sol ♪"),
            (5620, 5624, "LA ORILLA NORTE"), (5650, 5654, "Subtítulos: Ana Ruiz"),
            (5700, 5704, "Traducción:\nAna Ruiz"), (5750, 5754, "Subtitles by Ana Ruiz"),
            (5800, 5804, "www.subtitulos-inventados.es"), (5830, 5833, "(Risas)")]
    found = speech(FILM + late)
    assert found[-1] == (5557.5, 5560.0)
    assert endcredits.guess(LENGTH, found=found).start == 5565.0


def test_capitals_are_signs_unless_the_track_writes_everything_so():
    assert endcredits.lines([subtitletext.Cue(10, 12, "EL FARO DE LA ORILLA"), subtitletext.Cue(14, 16, "¡NO!"),
                             subtitletext.Cue(20, 22, "Bien.")]) == [(14, 16), (20, 22)]
    old_captions = [subtitletext.Cue(10 * n, 10 * n + 2, "WHERE ARE YOU GOING?") for n in range(5)]
    assert len(endcredits.lines(old_captions)) == 5


def test_a_title_card_credits_in_capitals_and_the_dubs_credits_are_signs():
    found = endcredits.lines([subtitletext.Cue(5560, 5562, "Lo hice yo."),
                              subtitletext.Cue(5590, 5594, "BASADA EN LOS\ncómics de la Orilla"),
                              subtitletext.Cue(5690, 5694, "Orilla Norte, ¿quién si no?"),
                              subtitletext.Cue(5700, 5704, "Supervisión creativa\nAna Ruiz")],
                             titles=["Orilla norte, ¿quien si no?"])
    assert found == [(5560, 5562)]


def test_signs_read_from_pictures_are_signs_too():
    # A track read from pictures takes I for l and ¡ for i: the end card is still a sign
    film = [subtitletext.Cue(*cue) for cue in talk(3000, 3260)]
    found = endcredits.lines(film + [subtitletext.Cue(3269, 3271, "iSí!"), subtitletext.Cue(3378, 3381, "FlN"),
                                     subtitletext.Cue(3382, 3386, "iHASTA LA PRÓXlMA AVENTURA!"),
                                     subtitletext.Cue(3390, 3392, "DÍA 1")])
    assert found[-1] == (3269, 3271)


def test_a_scene_after_the_credits_is_stepped_aside_for():
    # The credits roll from 5600 s; at the very end a short scene with three lines
    post = [(5962, 5964, "¿Hay alguien?"), (5966, 5968, "Aquí."), (5970, 5973, "Ya era hora.")]
    found = speech(FILM + post)
    assert endcredits.film_end(found, LENGTH) == (5560.0, [(5952.0, 5978.0)])
    ending = endcredits.guess(LENGTH, found=found)
    assert ending == endcredits.Ending(5565.0, [(5952.0, 5978.0)], "dialogue")
    # A lone line at the very end too: the panel goes before it
    found = speech(FILM + [(5990, 5992, "¿Inés?")])
    assert endcredits.guess(LENGTH, found=found).scenes == [(5980.0, 5997.0)]


def test_lines_after_a_long_silence_count_as_the_film_away_from_the_end():
    # A wordless stretch of three minutes, then the film's last words, then the credits: never
    # covered (the panel comes later rather than over the film)
    words = [(5745, 5748, "Vuelvo a casa, Tomás.")]
    found = speech(FILM + words)
    assert endcredits.film_end(found, LENGTH) == (5748.0, [])
    assert endcredits.guess(LENGTH, found=found).start == 5753.0


def test_a_track_that_stops_short_says_nothing():
    found = speech(talk(100, 4000))  # its last line 2000 s before the end: another cut, a partial track
    assert endcredits.film_end(found, LENGTH) is None
    assert endcredits.guess(LENGTH, found=found).source == "length"
    assert endcredits.film_end([], LENGTH) is None


def test_a_probable_mark_is_taken_where_it_fits():
    found = speech(FILM)
    # From the file's chapters: taken whatever the dialogue says (a song written as lines plays over it)
    chapters = Mark("credits", 5520, 6000, False, "chapters")
    assert endcredits.guess(LENGTH, chapters, found=found) == endcredits.Ending(5520, [], "mark")
    # From another source: taken when it starts soon after the last line...
    agreeing = Mark("credits", 5600, 6000, False, "introdb")
    assert endcredits.guess(LENGTH, agreeing, found=found).start == 5600
    # ...not before it, nor long after it
    for start in (5400, 5900):
        assert endcredits.guess(LENGTH, Mark("credits", start, 6000, False, "theintrodb"), found=found).start == 5565.0
    # Without lines: taken, when it is near the end at all
    assert endcredits.guess(LENGTH, agreeing).start == 5600
    assert endcredits.guess(LENGTH, Mark("credits", 2668, 6000, False, "introdb")).source == "length"
    # The plan's scene after a mark it takes
    assert endcredits.guess(LENGTH, agreeing, (5900, 5990), found).scenes == [(5900, 5990)]


def test_a_sure_mark_or_the_files_chapters_decide_without_the_dialogue():
    assert endcredits.decided(LENGTH, Mark("credits", 5600, 6000, True, "theintrodb"))
    assert endcredits.decided(LENGTH, Mark("credits", 5600, 6000, False, "chapters"))
    assert not endcredits.decided(LENGTH, Mark("credits", 2000, 6000, False, "chapters"))  # not near the end
    assert not endcredits.decided(LENGTH, Mark("credits", 5600, 6000, False, "introdb"))
    assert not endcredits.decided(LENGTH)


def test_without_lines_or_a_mark_a_share_of_a_films_length_or_an_episodes_last_minute():
    assert endcredits.guess(LENGTH) == endcredits.Ending(5580.0, [], "length")  # 7 % before the end
    assert endcredits.guess(2400.0).start == 2220.0  # at least 3 minutes
    assert endcredits.guess(2400.0, film=False).start == 2340.0
    assert endcredits.guess(0) is None
