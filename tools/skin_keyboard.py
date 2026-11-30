"""Write the TV skin's DialogKeyboard.xml: Kodi's keyboard dialog, which serves every text input.

Usage: python tools/skin_keyboard.py

Kodi fills its keys from the language's layout (system/keyboardlayouts: 4 rows of up to 13 keys,
ids 100 + 20 * row + column; Spanish has 12) and hides the keys a layout leaves empty. Around
them: the heading (311), the text (edit 312), Mayús (302), Bloq Mayús (303), Símbolos (304),
Espacio (32), Borrar (8), the cursor (305, 306), Hecho (300), Cancelar (301), Borrar todo (308),
Dirección IP (307), the layout (309) and, for passwords, Mostrar (310).

Voice mode (Buscar's mic, Window(Home).Property(kodyfin.keyboard.voice)): the keys give way to a
mic, and the dialog sends Action(VoiceRecognizer) to itself as it opens, Kodi's only way to
Android's speech to text. What is heard lands in the text; Buscar takes it from there. Volver a
escuchar starts again, Usar el teclado brings the keys back, Cancelar closes. Kodi's own toasts of
speech to text (Escuchando…, Ningún resultado…) are hidden (DialogNotification.xml): the hint says
the outcome instead (KeyboardVoiceHint, from kodyfin.keyboard.heard), and the mic stops breathing.
The look is Buscar's keys (mockup 05) in the dialog of mockup 10.
"""
from pathlib import Path

OUT = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv" / "1080i" / "DialogKeyboard.xml"

ROWS, COLUMNS = 4, 13
KEY, STEP = 64, 72  # a key and the distance to the next
PANEL_LEFT, PANEL_TOP, PANEL_WIDTH = 310, 190, 1300
PAD = 56
KEYS_TOP = 204  # inside the panel
SIDE_LEFT = PAD + COLUMNS * STEP + 16  # the column of Hecho, Cancelar...
SIDE_WIDTH = PANEL_WIDTH - PAD - SIDE_LEFT
ROW_TOP = KEYS_TOP + ROWS * STEP + 8  # the row of Mayús, Espacio...
PANEL_HEIGHT = ROW_TOP + KEY + 48
VOICE = "!String.IsEmpty(Window(Home).Property(kodyfin.keyboard.voice))"
TYPING = "String.IsEmpty(Window(Home).Property(kodyfin.keyboard.voice))"
# While Android listens: no outcome yet (searchwindow.confirm_heard sets kodyfin.keyboard.heard when Kodi's
# speech to text says it heard nothing or failed: its own toast is hidden, DialogNotification.xml)
LISTENING = "String.IsEmpty(Window(Home).Property(kodyfin.keyboard.heard))"

# The row under the keys: (id, label, width in key steps)
FUNCTIONS = [(302, "$LOCALIZE[31157]", 2), (303, "$LOCALIZE[31158]", 2), (304, "$LOCALIZE[31159]", 2),
             (32, "$LOCALIZE[31155]", 3), (8, "$LOCALIZE[31156]", 2), (305, "", 1), (306, "", 1)]
# The column beside the keys, top to bottom: (id, label); 309 and 310 share the last place
SIDE = [(300, "$LOCALIZE[31160]"), (301, "$LOCALIZE[31161]"), (308, "$LOCALIZE[31162]"), (307, "$LOCALIZE[31163]")]
LAST = "last"  # the column's last place: 309 or 310
# Voice mode's buttons: listen again, type instead, cancel (Kodi's own Cancelar is in the hidden
# column, so this one clicks it). Ids from 500: Kodi types the label of any other button clicked.
VOICE_BUTTONS = [(531, "$LOCALIZE[31167]", ["ClearProperty(kodyfin.keyboard.heard,home)",
                                             "SetProperty(kodyfin.keyboard.again,true,home)",
                                             "Action(VoiceRecognizer,10103)"]),
                 (530, "$LOCALIZE[31165]", ["ClearProperty(kodyfin.keyboard.voice,home)", "SetFocus(100)"]),
                 (532, "$LOCALIZE[31161]", ["SendClick(10103,301)"])]


def key_id(row, column):
    return 100 + 20 * row + column


def function_at(column):
    """The id of the function button under a key column."""
    start = 0
    for control_id, _, width in FUNCTIONS:
        if start <= column < start + width:
            return control_id
        start += width
    return FUNCTIONS[-1][0]


def function_columns():
    start, columns = 0, {}
    for control_id, _, width in FUNCTIONS:
        columns[control_id] = (start, width)
        start += width
    return columns


def button(control_id, left, top, width, label, nav, extra=(), visible=None, font="label"):
    lines = ['      <control type="button" id="{}">'.format(control_id),
             "        <left>{}</left>".format(left),
             "        <top>{}</top>".format(top),
             "        <width>{}</width>".format(width),
             "        <height>{}</height>".format(KEY),
             "        <label>{}</label>".format(label),
             "        <font>{}</font>".format(font),
             "        <textcolor>body</textcolor>",
             "        <focusedcolor>ink</focusedcolor>",
             "        <disabledcolor>quiet</disabledcolor>",
             "        <align>center</align>",
             "        <aligny>center</aligny>",
             "        <pulseonselect>false</pulseonselect>",
             '        <texturefocus border="14" colordiffuse="text">shapes/r12.png</texturefocus>',
             '        <texturenofocus border="14" colordiffuse="surface">shapes/r12.png</texturenofocus>',
             '        <animation effect="zoom" start="100" end="{}" center="auto" time="160" tween="cubic" '
             'easing="out" condition="Control.HasFocus({}) + !Skin.HasSetting(kodyfin.lessmotion)">Conditional</animation>'.format(
                 108 if width == KEY else 104, control_id)]
    for direction in ("up", "down", "left", "right"):
        target = nav.get(direction)
        if target == LAST:  # Mostrar for a password, else the layout
            lines.append('        <on{0} condition="Control.IsVisible(310)">310</on{0}>'.format(direction))
            target = 309
        if target is not None:
            lines.append("        <on{0}>{1}</on{0}>".format(direction, target))
    lines += ["        " + line for line in extra]
    if visible:
        lines.append("        <visible>{}</visible>".format(visible))
    lines.append("      </control>")
    # The key's 1 px edge, over it while it is not focused
    lines += ['      <control type="image">',
              "        <left>{}</left>".format(left),
              "        <top>{}</top>".format(top),
              "        <width>{}</width>".format(width),
              "        <height>{}</height>".format(KEY),
              '        <texture border="14" colordiffuse="keyline">shapes/outline-r12.png</texture>',
              "        <visible>Control.IsVisible({0}) + !Control.HasFocus({0})</visible>".format(control_id),
              "      </control>"]
    return lines


def arrow(control_id, left, top, flip):
    """The cursor buttons carry an arrow (icons/arrow-right.png), dark on the focused key."""
    lines = []
    for colour, focused in (("body", False), ("ink", True)):
        lines += ['      <control type="image">',
                  "        <left>{}</left>".format(left + (KEY - 20) // 2),
                  "        <top>{}</top>".format(top + (KEY - 20) // 2),
                  "        <width>20</width>",
                  "        <height>20</height>",
                  '        <texture colordiffuse="{}"{}>icons/arrow-right.png</texture>'.format(
                      colour, ' flipx="true"' if flip else ""),
                  '        <animation effect="zoom" start="100" end="108" center="{},{}" time="160" tween="cubic" '
                  'easing="out" condition="Control.HasFocus({}) + !Skin.HasSetting(kodyfin.lessmotion)">Conditional</animation>'.format(
                      left + KEY // 2, top + KEY // 2, control_id),
                  "        <visible>{}Control.HasFocus({})</visible>".format("" if focused else "!", control_id),
                  "      </control>"]
    return lines


def main():
    side_left = SIDE_LEFT
    side_ids = [control_id for control_id, _ in SIDE]
    columns = function_columns()
    out = ['<?xml version="1.0" encoding="UTF-8"?>',
           "<!-- Written by tools/skin_keyboard.py: Kodi's keyboard dialog (every text input), and Buscar's",
           "     voice mode. Edit the script and run it again. -->",
           "<window>",
           '  <defaultcontrol always="true">100</defaultcontrol>',
           "  <include>DialogMotion</include>",
           "  <!-- Voice mode: the mic button takes the focus and speech to text starts (Android; elsewhere",
           "       Kodi only logs that it has none). Closing the dialog ends the mode, whoever opened it. -->",
           '  <onload condition="{}">SetFocus({})</onload>'.format(VOICE, VOICE_BUTTONS[0][0]),
           '  <onload condition="{}">Action(VoiceRecognizer,10103)</onload>'.format(VOICE),
           "  <onunload>ClearProperty(kodyfin.keyboard.voice,home)</onunload>",
           "  <controls>",
           '    <control type="image">',
           "      <left>0</left>",
           "      <top>0</top>",
           "      <width>1920</width>",
           "      <height>1080</height>",
           '      <texture colordiffuse="dialogdim">white.png</texture>',
           "    </control>",
           '    <control type="group">',
           "      <left>{}</left>".format(PANEL_LEFT),
           "      <top>{}</top>".format(PANEL_TOP),
           '      <control type="image">',
           "        <width>{}</width>".format(PANEL_WIDTH),
           "        <height>{}</height>".format(PANEL_HEIGHT),
           '        <texture border="22" colordiffuse="dialog">shapes/r20.png</texture>',
           "      </control>",
           '      <control type="image">',
           "        <width>{}</width>".format(PANEL_WIDTH),
           "        <height>{}</height>".format(PANEL_HEIGHT),
           '        <texture border="24" colordiffuse="dialogline">shapes/outline-r22.png</texture>',
           "      </control>",
           '      <control type="label" id="311">',
           "        <left>{}</left>".format(PAD),
           "        <top>40</top>",
           "        <width>{}</width>".format(PANEL_WIDTH - 2 * PAD),
           "        <height>46</height>",
           "        <aligny>center</aligny>",
           "        <font>heading</font>",
           "        <textcolor>text</textcolor>",
           "        <visible>{}</visible>".format(TYPING),
           "      </control>",
           '      <control type="label">',
           "        <left>{}</left>".format(PAD),
           "        <top>40</top>",
           "        <width>{}</width>".format(PANEL_WIDTH - 2 * PAD),
           "        <height>46</height>",
           "        <aligny>center</aligny>",
           "        <font>heading</font>",
           "        <textcolor>text</textcolor>",
           "        <label>$LOCALIZE[31164]</label>",
           "        <visible>{}</visible>".format(VOICE),
           "      </control>",
           "      <!-- The text and its line, as Buscar's query -->",
           '      <control type="edit" id="312">',
           "        <left>{}</left>".format(PAD),
           "        <top>104</top>",
           "        <width>{}</width>".format(PANEL_WIDTH - 2 * PAD),
           "        <height>72</height>",
           "        <aligny>center</aligny>",
           "        <font>title34</font>",
           "        <textcolor>text</textcolor>",
           "        <focusedcolor>text</focusedcolor>",
           "        <texturefocus/>",
           "        <texturenofocus/>",
           "      </control>",
           '      <control type="image">',
           "        <left>{}</left>".format(PAD),
           "        <top>176</top>",
           "        <width>{}</width>".format(PANEL_WIDTH - 2 * PAD),
           "        <height>2</height>",
           '        <texture colordiffuse="line">white.png</texture>',
           "      </control>",
           "",
           "      <!-- Keys, the row under them and the column beside them: hidden in voice mode -->",
           '      <control type="group">',
           # It may take the focus while hidden: Usar el teclado focuses a key in the frame that
           # shows them
           "        <visible allowhiddenfocus=\"true\">{}</visible>".format(TYPING)]
    body = []
    for row in range(ROWS):
        for column in range(COLUMNS):
            nav = {"up": key_id(row - 1, column) if row else None,
                   "down": key_id(row + 1, column) if row < ROWS - 1 else function_at(column),
                   "left": key_id(row, column - 1) if column else None,
                   "right": key_id(row, column + 1) if column < COLUMNS - 1 else side_ids[min(row, len(side_ids) - 1)]}
            body += button(key_id(row, column), PAD + column * STEP, KEYS_TOP + row * STEP, KEY, "", nav)
    for index, (control_id, label, width) in enumerate(FUNCTIONS):
        start, _ = columns[control_id]
        left = PAD + start * STEP
        nav = {"up": key_id(ROWS - 1, start),
               "left": FUNCTIONS[index - 1][0] if index else None,
               "right": FUNCTIONS[index + 1][0] if index < len(FUNCTIONS) - 1 else LAST}
        body += button(control_id, left, ROW_TOP, width * STEP - 8, label, nav)
        if control_id in (305, 306):
            body += arrow(control_id, left, ROW_TOP, flip=control_id == 305)
    for index, (control_id, label) in enumerate(SIDE):
        nav = {"up": side_ids[index - 1] if index else None,
               "down": side_ids[index + 1] if index < len(side_ids) - 1 else LAST,
               "left": key_id(index, COLUMNS - 1)}
        body += button(control_id, side_left, KEYS_TOP + index * STEP, SIDE_WIDTH, label, nav)
    # The layout's name (Kodi sets it) or, for a password, Mostrar (Kodi shows it then)
    last = {"up": side_ids[-1], "left": FUNCTIONS[-1][0]}
    body += button(309, side_left, ROW_TOP, SIDE_WIDTH, "", last, visible="!Control.IsVisible(310)")
    body += button(310, side_left, ROW_TOP, SIDE_WIDTH, "", last)
    out += ["  " + line for line in body]
    out += ["      </control>",
            "",
            "      <!-- Voice mode: a mic in a soft circle that breathes while Kodi listens, a hint, and",
            "           Usar el teclado to type instead. Hecho and Cancelar are the dialog's own. -->",
            '      <control type="group">',
            "        <visible>{}</visible>".format(VOICE),
            '        <control type="image">',
            "        <left>{}</left>".format((PANEL_WIDTH - 160) // 2),
            "        <top>{}</top>".format(KEYS_TOP + 16),
            "        <width>160</width>",
            "        <height>160</height>",
            '        <texture colordiffuse="surface">masks/circle.png</texture>',
            '        <animation type="Conditional" condition="{}" loop="true" reversible="false">'.format(LISTENING),
            '          <effect type="zoom" start="100" end="112" center="auto" time="900" tween="sine" easing="inout"/>',
            '          <effect type="zoom" start="100" end="89.3" center="auto" time="900" delay="900" tween="sine" '
            'easing="inout"/>',
            "        </animation>",
            "        </control>",
            '        <control type="image">',
            "        <left>{}</left>".format((PANEL_WIDTH - 72) // 2),
            "        <top>{}</top>".format(KEYS_TOP + 16 + 44),
            "        <width>72</width>",
            "        <height>72</height>",
            '        <texture colordiffuse="text">icons/mic-large.png</texture>',
            "        </control>",
            '        <control type="label">',
            "        <left>{}</left>".format(PAD),
            "        <top>{}</top>".format(KEYS_TOP + 200),
            "        <width>{}</width>".format(PANEL_WIDTH - 2 * PAD),
            "        <height>30</height>",
            "        <align>center</align>",
            "        <aligny>center</aligny>",
            "        <font>metasmall</font>",
            "        <textcolor>quiet</textcolor>",
            "        <label>$VAR[KeyboardVoiceHint]</label>",
            "        </control>"]
    out += ['        <control type="grouplist">',
            "          <left>{}</left>".format(PAD),
            "          <top>{}</top>".format(ROW_TOP),
            "          <width>{}</width>".format(PANEL_WIDTH - 2 * PAD),
            "          <height>{}</height>".format(KEY),
            "          <orientation>horizontal</orientation>",
            "          <align>center</align>",
            "          <itemgap>16</itemgap>"]
    for control_id, label, actions in VOICE_BUTTONS:
        out += ['          <control type="button" id="{}">'.format(control_id),
                "            <width>auto</width>",
                "            <height>{}</height>".format(KEY),
                "            <label>{}</label>".format(label),
                "            <font>label</font>",
                "            <textcolor>body</textcolor>",
                "            <focusedcolor>ink</focusedcolor>",
                "            <textoffsetx>32</textoffsetx>",
                "            <aligny>center</aligny>",
                "            <pulseonselect>false</pulseonselect>",
                '            <texturefocus border="20,16,20,16" colordiffuse="text">settings/row.png</texturefocus>',
                '            <texturenofocus border="20,16,20,16" colordiffuse="line">settings/row-outline.png</texturenofocus>']
        out += ["            <onclick>{}</onclick>".format(action) for action in actions]
        out.append("          </control>")
    out += ["        </control>",
            "      </control>",
            "    </control>",
            "  </controls>",
            "</window>"]
    OUT.write_text("\n".join(out) + "\n", encoding="utf-8", newline="\n")
    print("written", OUT.name)


if __name__ == "__main__":
    main()
