"""Window properties and conditions without Kodi's GUI lock (kodyfin.lockfree): a value quoted as Kodi's
StringUtils::Paramify quotes it comes back whole through Kodi's own split (CUtil::SplitParams, ported),
whatever it holds; and Home reads back what it wrote until Kodi's main loop, which runs builtins in the
order posted, has run it, and Kodi's value from then on."""

import json
import random
import threading

import pytest

from kodyfin import lockfree

HARD = ["", "plain", "a,b", "(a,b)", "a)b", "a(b", '"quoted"', 'say "hi", then go', "back\\slash", "ends with \\",
        "\\", "\\\\", '\\"', '"', '""', '\\"\\', " spaces at both ends ", "  ", "line\nbreak", "tab\there",
        "$INFO[System.Time]", "$LOCALIZE[31001]", "name=\"value\"", "x=\"y\",z", "Ñandú · «Él» — ¿qué? 🎬",
        "Movie:603|1764547200.123", "a\\,b", "a\\(b)", ",", ")", "(", "=\"", "C:\\Users\\name\\file.srt",
        '{"item_id": "abc", "playback_type": "DirectPlay"}']


class Kodi(object):
    """Kodi's main loop as far as Window(Home)'s properties go: posted builtins wait in a queue and run, in
    order, as it turns; an infolabel reads what has run."""

    def __init__(self):
        self.home, self.queue = {}, []

    def post(self, command):
        self.queue.append(command)

    def turn(self):
        while self.queue:
            function, params = lockfree.split_builtin(self.queue.pop(0))
            if function == "setproperty":
                assert len(params) == 3 and params[2] == "home"
                self.home[params[0]] = params[1]
            elif function == "clearproperty":
                assert len(params) == 2 and params[1] == "home"
                self.home[params[0]] = ""
            else:
                raise AssertionError(function)

    def read(self, label):
        prefix = "Window(home).Property("
        assert label.startswith(prefix) and label.endswith(")")
        return self.home.get(label[len(prefix):-1], "")


# ----- the quoting ------------------------------------------------------------------------------------

@pytest.mark.parametrize("value", HARD)
def test_a_quoted_value_comes_back_whole_through_kodis_split(value):
    command = "SetProperty(kodyfin.test,{},home)".format(lockfree.quote(value))
    assert lockfree.split_builtin(command) == ("setproperty", ["kodyfin.test", value, "home"])
    assert not lockfree.split_params(command[len("SetProperty("):-1])[1]  # nothing Kodi would log


def test_any_value_comes_back_whole():
    alphabet = '"\\,() =\n\tab$[]ñ'
    rng = random.Random(20261201)
    for _ in range(3000):
        value = "".join(rng.choice(alphabet) for _ in range(rng.randrange(0, 12)))
        params, warned = lockfree.split_params("kodyfin.test,{},home".format(lockfree.quote(value)))
        assert params == ["kodyfin.test", value, "home"] and not warned, repr(value)


def test_quoting_is_kodis_paramify():
    assert lockfree.quote('say "hi"\\') == '"say \\"hi\\"\\\\"'
    assert lockfree.quote("") == '""'


def test_the_split_is_kodis():
    # What builtins in the skin rely on: unquoted commas split, parentheses keep a function whole, spaces
    # round an unquoted parameter go, quotes whole go, name="value" loses its quotes
    assert lockfree.split_params("a, b ,c") == (["a", "b", "c"], False)
    assert lockfree.split_params("SetFocus(50),x") == (["SetFocus(50)", "x"], False)
    assert lockfree.split_params('"a, b"') == (["a, b"], False)
    assert lockfree.split_params('key="a b",c') == (["key=a b", "c"], False)
    assert lockfree.split_params("") == ([], False)
    assert lockfree.split_params("a,") == (["a", ""], False)
    assert lockfree.split_params('"open') == (['"open'], True)  # Kodi logs the parameters: a quote open
    assert lockfree.split_builtin("Skin.Reset(name)") == ("skin.reset", ["name"])
    assert lockfree.split_builtin("Action(back)") == ("action", ["back"])


def test_the_commas_of_a_title_split_a_value_left_unquoted():
    # Why every value is quoted: the plugin's notice of new episodes, and a title with a comma
    assert lockfree.split_builtin("SetProperty(kodyfin.notice,Lucy, Ricky y Fred,home)")[1] == \
        ["kodyfin.notice", "Lucy", "Ricky y Fred", "home"]
    assert lockfree.split_builtin(lockfree.set_property("kodyfin.notice", "Lucy, Ricky y Fred"))[1] == \
        ["kodyfin.notice", "Lucy, Ricky y Fred", "home"]


# ----- names, builtins, labels -----------------------------------------------------------------------------

def test_names_are_lowered_as_python_lowers_them_and_must_be_plain():
    assert lockfree.name_of("Kodyfin.NP.Title") == "kodyfin.np.title"
    assert lockfree.name_of("plugin.video.jellycon-currently_playing_id") == "plugin.video.jellycon-currently_playing_id"
    for bad in ("", "a,b", "a b", "a(b)", 'a"b', "a\\b", "a$b"):
        with pytest.raises(ValueError):
            lockfree.name_of(bad)


def test_the_builtins_and_label_of_a_property():
    assert lockfree.set_property("Kodyfin.Refresh", "17") == 'SetProperty(kodyfin.refresh,"17",home)'
    assert lockfree.set_property("kodyfin.refresh", "") == "ClearProperty(kodyfin.refresh,home)"
    assert lockfree.clear_property("kodyfin.refresh") == "ClearProperty(kodyfin.refresh,home)"
    assert lockfree.property_label("Kodyfin.Refresh") == "Window(home).Property(kodyfin.refresh)"


# ----- conditions ------------------------------------------------------------------------------------------

def test_conditions_go_in_one_request_and_come_back_in_order():
    conditions = ["Window.IsActive(home) + Control.HasFocus(5000)", "Player.Paused", "System.ScreenSaverActive"]
    request = json.loads(lockfree.booleans_request(conditions))
    assert request["method"] == "XBMC.GetInfoBooleans" and request["params"] == {"booleans": conditions}
    # Kodi keys its answer by each condition as sent
    reply = json.dumps({"id": 1, "jsonrpc": "2.0", "result": {conditions[1]: True, conditions[0]: False,
                                                               conditions[2]: True}})
    assert lockfree.booleans_answer(conditions, reply) == [False, True, True]


def test_a_condition_kodi_did_not_answer_does_not_hold():
    conditions = ["Player.Paused", "Window.IsActive(home)"]
    assert lockfree.booleans_answer(conditions, json.dumps({"result": {"Player.Paused": True}})) == [True, False]
    assert lockfree.booleans_answer(conditions, json.dumps({"error": {"code": -32602}})) == [False, False]
    assert lockfree.booleans_answer(conditions, "") == [False, False]
    assert lockfree.booleans_answer(conditions, json.dumps({"result": {"Player.Paused": "true"}})) == [False, False]


# ----- Home ------------------------------------------------------------------------------------------------

def marked(kodi, token="run1"):
    return lockfree.Home(kodi.post, kodi.read, mark="kodyfin.test.landed", token=token)


def test_without_a_mark_what_was_written_reads_as_written_and_the_rest_from_kodi():
    # A plugin call: Mover reads back the row's version the apps row's save just wrote
    kodi = Kodi()
    kodi.home["kodyfin.apps.listed"] = "100.000"
    home = lockfree.Home(kodi.post, kodi.read)
    home.setProperty("Kodyfin.Apps", "101.000")
    assert kodi.queue == ['SetProperty(kodyfin.apps,"101.000",home)']  # and no mark
    assert home.getProperty("kodyfin.apps") == "101.000"  # before Kodi ran it
    assert home.getProperty("kodyfin.apps.listed") == "100.000"
    kodi.turn()
    kodi.home["kodyfin.apps.listed"] = "101.000"  # the row listed again
    assert home.getProperty("KODYFIN.APPS.LISTED") == "101.000"
    home.clearProperty("kodyfin.apps")
    assert home.getProperty("kodyfin.apps") == ""
    kodi.turn()
    assert kodi.home["kodyfin.apps"] == ""


def test_what_was_written_reads_back_until_kodi_has_run_it():
    kodi = Kodi()
    home = marked(kodi)
    home.setProperty("kodyfin.np.ccount", "12")
    assert home.getProperty("kodyfin.np.ccount") == "12"  # before Kodi ran it
    kodi.turn()
    assert home.getProperty("kodyfin.np.ccount") == "12"
    assert "kodyfin.np.ccount" not in home.pending  # Kodi's from now on


def test_a_value_written_twice_before_kodi_runs_either_reads_as_the_last():
    kodi = Kodi()
    kodi.home["kodyfin.np.title"] = "Old"
    home = marked(kodi)
    home.setProperty("kodyfin.np.title", "New")
    home.clearProperty("kodyfin.np.title")
    assert home.getProperty("kodyfin.np.title") == ""
    kodi.turn()
    assert kodi.home["kodyfin.np.title"] == "" and home.getProperty("kodyfin.np.title") == ""


def test_what_the_skin_writes_after_a_write_has_run_is_what_reads():
    # The skin clears a skip's window on Back, and sets a recap's state as its dialog opens: once Kodi
    # has run the service's write, the property is Kodi's, so a value set again reaches it
    kodi = Kodi()
    home = marked(kodi)
    home.setProperty("kodyfin.recap.state", "ready")
    kodi.turn()
    kodi.home["kodyfin.recap.state"] = "loading"  # the skin, a moment later
    assert home.getProperty("kodyfin.recap.state") == "loading"
    home.setProperty("kodyfin.recap.state", "ready")
    kodi.turn()
    assert kodi.home["kodyfin.recap.state"] == "ready"


def test_a_mark_from_another_run_is_not_ours():
    kodi = Kodi()
    kodi.home["kodyfin.test.landed"] = "run0:99"  # the service before an update
    home = marked(kodi, token="run1")
    home.setProperty("kodyfin.x", "1")
    assert home.getProperty("kodyfin.x") == "1"
    assert kodi.queue[-1] == 'SetProperty(kodyfin.test.landed,"run1:1",home)'


def test_a_batch_posts_one_mark_after_its_writes():
    kodi = Kodi()
    home = marked(kodi)
    with home.batch():
        for key in ("a", "b", "c"):
            home.setProperty("kodyfin.np." + key, key.upper())
        assert home.getProperty("kodyfin.np.b") == "B"
    assert [command for command in kodi.queue if "landed" in command] == ['SetProperty(kodyfin.test.landed,"run1:3",home)']
    kodi.turn()
    assert kodi.home["kodyfin.np.c"] == "C"


def test_names_never_read_again_are_let_go_once_kodi_has_them():
    kodi = Kodi()
    home = marked(kodi)
    for number in range(home.PRUNE):
        home.setProperty("kodyfin.w.{}".format(number), "1")
    kodi.turn()
    home.setProperty("kodyfin.w.last", "1")
    assert list(home.pending) == ["kodyfin.w.last"]


def test_writes_from_several_threads_end_as_the_last_of_each():
    kodi = Kodi()
    home = marked(kodi)

    def write(name):
        for number in range(200):
            home.setProperty(name, str(number))
    threads = [threading.Thread(target=write, args=("kodyfin.t{}".format(n),)) for n in range(4)]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    kodi.turn()
    assert all(kodi.home["kodyfin.t{}".format(n)] == "199" for n in range(4))
    assert kodi.home["kodyfin.test.landed"] == "run1:800"
