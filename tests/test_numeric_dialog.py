"""DialogNumeric.xml's Borrar todo, run on a model of Kodi's numeric dialog (CGUIDialogNumeric in Kodi 21 and 22:
OnBackSpace, OnPrevious, OnNumber's HandleInput* and the label FrameMove writes in control 4). Kodi has no
clear there, and its Retroceso only steps back through an IP address's or a time's blocks not typed in, so
the key's clicks must leave every mode empty, or be off for a date, which cannot be."""
import re
import xml.etree.ElementTree as ET
from pathlib import Path

SKIN = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv" / "1080i"
LAST_BLOCK = {"ip": 3, "time": 1, "seconds": 2, "date": 2}


class Numeric(object):
    """The dialog's state and what a click on 10 to 19, 20, 22 or 23 does to it, as GUIDialogNumeric.cpp."""

    def __init__(self, mode, number="", ip=(0, 0, 0, 0), time=(0, 0, 0), date=(1, 12, 2026), block=0,
                 dirty=False):
        self.mode, self.number, self.ip = mode, number, list(ip)
        self.hour, self.minute, self.second = time
        self.day, self.month, self.year = date
        self.block, self.dirty = block, dirty

    def label(self):
        if self.mode == "password":
            return "*" * len(self.number)
        if self.mode == "number":
            return self.number
        if self.mode == "time":
            return "{:2}:{:02}".format(self.hour, self.minute)
        if self.mode == "seconds":
            return "{:2}:{:02}:{:02}".format(self.hour, self.minute, self.second)
        if self.mode == "date":
            return "{:2}/{:2}/{:4}".format(self.day, self.month, self.year)
        return "{:3}.{:3}.{:3}.{:3}".format(*self.ip)

    def click(self, control):
        if 10 <= control <= 19:
            self.digit(control - 10)
        elif control == 20:  # OnPrevious
            if self.block:
                self.block -= 1
            self.dirty = False
        elif control == 22:  # OnNext
            if not (self.mode == "ip" and self.block == 0 and self.ip[0] == 0):
                self.block = min(self.block + 1, LAST_BLOCK.get(self.mode, 0))
            self.dirty = False
        elif control == 23:
            self.backspace()

    def backspace(self):
        if not self.dirty and self.block:
            self.block -= 1
            return
        if self.mode in ("number", "password"):
            self.number = self.number[:-1]
        elif self.mode == "ip":
            if self.ip[self.block]:
                self.ip[self.block] //= 10
            elif self.block:
                self.block, self.dirty = self.block - 1, False
        elif self.mode == "time":
            if self.block == 0:
                self.hour //= 10
            elif self.minute:
                self.minute //= 10
            else:
                self.block, self.dirty = 0, False
        elif self.mode == "seconds":
            if self.block == 0:
                self.hour //= 10
            elif self.block == 1:
                if self.minute:
                    self.minute //= 10
                else:
                    self.block, self.dirty = 0, False
            elif self.second:
                self.second //= 10
            else:
                self.block, self.dirty = 0, False

    def digit(self, num):
        if self.mode in ("number", "password"):
            self.number += str(num)
        elif self.mode == "ip":  # HandleInputIP
            value = self.ip[self.block]
            if self.dirty and (value < 25 or (value == 25 and num < 6) or not (self.block == 0 and num == 0)):
                self.ip[self.block] = value * 10 + num
            else:
                self.ip[self.block] = num
            if self.ip[self.block] > 25 or (self.ip[self.block] == 0 and num == 0):
                self.block = (self.block + 1) % 4
                self.dirty = False
            else:
                self.dirty = True
        elif self.mode == "time":  # HandleInputTime
            if self.block == 0:
                if self.dirty:
                    self.hour = self.hour * 10 + num if (self.hour < 2 or num < 4) else num
                    self.block, self.dirty = 1, False
                else:
                    self.hour = num
                    self.block, self.dirty = (1, False) if num > 2 else (0, True)
            elif self.dirty:
                self.minute = self.minute * 10 + num
                self.block, self.dirty = 0, False
            else:
                self.minute = num
                self.block, self.dirty = (0, False) if num > 5 else (1, True)
        elif self.mode == "seconds":  # HandleInputSeconds
            if self.block == 0:
                if self.dirty:
                    self.hour = self.hour * 10 + num
                    self.block, self.dirty = 1, False
                else:
                    self.hour, self.dirty = num, True
            elif self.block == 1:
                if self.dirty:
                    self.minute = self.minute * 10 + num
                    self.block, self.dirty = 2, False
                else:
                    self.minute = num
                    self.block, self.dirty = (2, False) if num > 5 else (1, True)
            elif self.dirty:
                self.second = self.second * 10 + num
                self.block, self.dirty = 0, False
            else:
                self.second = num
                self.block, self.dirty = (0, False) if num > 5 else (2, True)


def expressions():
    tree = ET.parse(SKIN / "SettingsIncludes.xml")
    return {node.get("name"): node.text for node in tree.iter("expression")}


def holds(condition, label, named):
    """A condition of the key's, on the dialog's label: $EXP names, String.Contains of Control.GetLabel(4),
    |, + and ! over brackets."""
    text = re.sub(r"\$EXP\[(\w+)\]", lambda found: "[" + named[found.group(1)] + "]", condition or "true")
    text = re.sub(r"String\.Contains\(Control\.GetLabel\(4\),(.)\)",
                  lambda found: " True " if found.group(1) in label else " False ", text)
    text = text.replace("true", " True ").replace("[", "(").replace("]", ")")
    text = text.replace("!", " not ").replace("|", " or ").replace("+", " and ")
    return eval(text)  # only the words above are left: True, False, not, or, and and brackets


def borrar_todo():
    key = next(control for control in ET.parse(SKIN / "DialogNumeric.xml").iter("control") if control.get("id") == "30")
    clicks = [(node.get("condition"), node.text.strip()) for node in key.findall("onclick")]
    return key.findtext("enable"), clicks


def press(dialog):
    """OK on Borrar todo: Kodi checks every action's condition first, then runs those that hold (CGUIAction).
    False when the key is off."""
    named = expressions()
    enable, clicks = borrar_todo()
    if enable and not holds(enable, dialog.label(), named):
        return False
    runs = [action for condition, action in clicks if holds(condition, dialog.label(), named)]
    for action in runs:
        dialog.click(int(re.fullmatch(r"SendClick\((\d+)\)", action).group(1)))
    return True


def test_a_number_and_a_code_end_empty():
    for dialog in (Numeric("number", "8080"), Numeric("password", "4711"), Numeric("number", "9" * 20)):
        assert press(dialog) and dialog.label() == ""


def test_an_ip_address_ends_in_zeros_wherever_the_cursor_was():
    # Kodi's own Retroceso, 24 times from the first block, cleared only that block: 0.168.1.20
    plain = Numeric("ip", ip=(192, 168, 1, 20))
    for _ in range(24):
        plain.click(23)
    assert plain.label() == "  0.168.  1. 20"
    for block, dirty in ((0, False), (2, False), (3, True), (1, True)):
        dialog = Numeric("ip", ip=(192, 168, 1, 2), block=block, dirty=dirty)
        assert press(dialog)
        assert dialog.label() == "  0.  0.  0.  0" and (dialog.block, dialog.dirty) == (0, False)


def test_a_time_ends_at_nothing_from_its_first_block():
    for mode, time, block, dirty, empty in (("time", (12, 34, 0), 0, False, " 0:00"),
                                            ("time", (1, 3, 0), 1, True, " 0:00"),
                                            ("seconds", (1, 30, 15), 2, False, " 0:00:00"),
                                            ("seconds", (0, 45, 7), 1, True, " 0:00:00")):
        dialog = Numeric(mode, time=time, block=block, dirty=dirty)
        assert press(dialog)
        assert dialog.label() == empty and (dialog.block, dialog.dirty) == (0, False)


def test_a_date_cannot_be_empty_so_the_key_is_off():
    dialog = Numeric("date", date=(1, 12, 2026))
    assert not press(dialog) and dialog.label() == " 1/12/2026"
