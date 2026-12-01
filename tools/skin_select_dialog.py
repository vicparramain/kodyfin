"""Write the TV skin's DialogSelect.xml, Kodi's select dialog (mockups 10, 15, 55 and L32).

Usage: python tools/skin_select_dialog.py

Two kinds of callers share it. Our menus (the item menu, the question where to start, the
versions, a title not here) set an eyebrow and an icon per row through the plugin (Window(Home).Property(
kodyfin.menu.*), ListItem.Property(icon)); a title not here (mockup L32) also says where to watch it
under its name, after its app's mark (where, mark), and has its own line under the options (hint). Kodi's own lists (a setting's values, add-ons, a
multiple choice) bring a heading and, at times, the value in use (ListItem.IsSelected, a check),
an add-on's icon and summary (the detailed list), and buttons: Aceptar for a multiple choice,
Más… for add-ons (5 and 8). Kodi does not size this dialog to its items, so there is a panel for
every count up to MAX_ROWS, with and without the eyebrow and the buttons, centred; a longer list
scrolls inside eight rows with a scrollbar. Edit the sizes here and run it again.
"""
from pathlib import Path

OUT = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv" / "1080i" / "DialogSelect.xml"

ROW = 72          # 64 px row + 8 px gap
MAX_ROWS = 8
WIDTH, PAD = 760, 40
ROW_W = WIDTH - 2 * PAD
# With an eyebrow (our menus, mockups 10 and 15): padding 38, eyebrow 24, gap 6, title 46, gap 30;
# a plain heading (Kodi's lists, mockup 55): padding 40, title 46, gap 22
HEADER = {True: 144, False: 108}
TITLE = {True: 68, False: 40}
PROGRESS = 41     # the resume question's progress row: gap 20 and 21 px
WHERE = 44        # a title from elsewhere's line of where to watch it (mockup L32): gap 14 and 30 px
WHERE_ROWS = 5    # its options: Añadir a Mi lista, Ver en <app>, Ver tráiler, Ya la he visto, No me interesa
BUTTONS = 80      # gap 24 and Kodi's buttons, 56
HINT_GAP = {True: 24, False: 46}
BOTTOM = {True: 40, False: 54}
HINT = 22
EYEBROW = "!String.IsEmpty(Window(Home).Property(kodyfin.menu.eyebrow))"
PLAIN = "String.IsEmpty(Window(Home).Property(kodyfin.menu.eyebrow))"
PROGRESS_ON = "!String.IsEmpty(Window(Home).Property(kodyfin.menu.progress))"
PROGRESS_OFF = "String.IsEmpty(Window(Home).Property(kodyfin.menu.progress))"
WHERE_ON = "!String.IsEmpty(Window(Home).Property(kodyfin.menu.where))"
WHERE_OFF = "String.IsEmpty(Window(Home).Property(kodyfin.menu.where))"
HINT_OWN = "!String.IsEmpty(Window(Home).Property(kodyfin.menu.hint))"
WITH_BUTTONS = "[Control.IsVisible(5) | Control.IsVisible(8)]"
NO_BUTTONS = "![Control.IsVisible(5) | Control.IsVisible(8)]"
LONG = "[Integer.IsGreater(Container(3).NumItems,{0}) | Integer.IsGreater(Container(6).NumItems,{0})]".format(MAX_ROWS)


def count(n):
    test = "Integer.IsEqual" if n < MAX_ROWS else "Integer.IsGreater"
    value = n if n < MAX_ROWS else MAX_ROWS - 1
    return "[{0}(Container(3).NumItems,{1}) | {0}(Container(6).NumItems,{1})]".format(test, value)


def height(n, eyebrow, buttons, progress, where=False):
    return (HEADER[eyebrow] + (PROGRESS if progress else 0) + (WHERE if where else 0) + n * ROW - 8
            + (BUTTONS if buttons else 0) + HINT_GAP[eyebrow] + HINT + BOTTOM[eyebrow])


# Every shape the dialog takes: (rows, eyebrow, buttons, progress, where). The progress row comes only
# with the resume question: two rows, an eyebrow, no buttons; the line of where with a title not here:
# up to WHERE_ROWS rows, an eyebrow, no buttons.
VARIANTS = [(n, e, b, False, False) for n in range(1, MAX_ROWS + 1) for e in (True, False) for b in (False, True)]
VARIANTS.append((2, True, False, True, False))
VARIANTS += [(n, True, False, False, True) for n in range(1, WHERE_ROWS + 1)]


def condition(n, eyebrow, buttons, progress, where=False):
    parts = [count(n), EYEBROW if eyebrow else PLAIN, WITH_BUTTONS if buttons else NO_BUTTONS]
    if eyebrow:
        parts.append(PROGRESS_ON if progress else PROGRESS_OFF)
        parts.append(WHERE_ON if where else WHERE_OFF)
    return " + ".join(parts)


panels, moves = [], []
for variant in VARIANTS:
    h = height(*variant)
    top = (1080 - h) // 2
    test = condition(*variant)
    for texture, colour, border in (("shapes/r20.png", "dialog", 22), ("shapes/outline-r22.png", "dialogline", 24)):
        panels.append("\n".join([
            '      <control type="image">',
            "        <top>{}</top>".format(top),
            "        <width>{}</width>".format(WIDTH),
            "        <height>{}</height>".format(h),
            '        <texture border="{}" colordiffuse="{}">{}</texture>'.format(border, colour, texture),
            "        <visible>{}</visible>".format(test),
            "      </control>"]))
    moves.append('        <animation effect="slide" end="0,{}" time="0" condition="{}">Conditional</animation>'
                 .format(top, test))


def slide(y, test, indent=8):
    return '{}<animation effect="slide" end="0,{}" time="0" condition="{}">Conditional</animation>'.format(
        " " * indent, y, test)


def label(left, width, font, colour, info, align=None, top=0, height_=64, visible=None):
    lines = ['          <control type="label">',
             "            <left>{}</left>".format(left),
             "            <top>{}</top>".format(top),
             "            <width>{}</width>".format(width),
             "            <height>{}</height>".format(height_)]
    if align:
        lines.append("            <align>{}</align>".format(align))
    lines += ["            <aligny>center</aligny>",
              "            <scroll>false</scroll>",
              "            <font>{}</font>".format(font),
              "            <textcolor>{}</textcolor>".format(colour),
              # A list draws a selected item's labels in their selectedcolor, by default none
              "            <selectedcolor>{}</selectedcolor>".format(colour),
              "            <label>$INFO[{}]</label>".format(info)]
    if visible:
        lines.append("            <visible>{}</visible>".format(visible))
    lines.append("          </control>")
    return lines


def image(left, top, size, texture, colour=None, visible=None, aspect=None):
    lines = ['          <control type="image">',
             "            <left>{}</left>".format(left),
             "            <top>{}</top>".format(top),
             "            <width>{}</width>".format(size),
             "            <height>{}</height>".format(size),
             "            <texture{}>{}</texture>".format(' colordiffuse="{}"'.format(colour) if colour else "", texture)]
    if aspect:
        lines.append("            <aspectratio>{}</aspectratio>".format(aspect))
    if visible:
        lines.append("            <visible>{}</visible>".format(visible))
    lines.append("          </control>")
    return lines


SELECTED = "ListItem.IsSelected"
OURS = "!String.IsEmpty(ListItem.Property(icon))"  # our menus: an action icon on each row
# Añadir app (board L24): each app with the picture its tile has on Inicio, small (Property(tile): the
# kind; the art as appsrow.tile_art gives it, so each layer draws only what the item has)
APP = "!String.IsEmpty(ListItem.Property(tile))"
KODIS = "String.IsEmpty(ListItem.Property(icon)) + String.IsEmpty(ListItem.Property(tile))"
# The small tile: 16:9 at the row's height less 12 px above and below
MINI_W, MINI_H = 71, 40
HAS_ICON = "!String.IsEmpty(ListItem.Icon)"
HAS_SUMMARY = "!String.IsEmpty(ListItem.Label2)"


def layout(tag, focused, detailed):
    """A row: white with focus, outlined at rest; the value in use checked at the right."""
    ink = "ink" if focused else "body"
    sub = "inksub" if focused else "quiet"
    font = "button" if focused else "label"
    right = ROW_W - 24
    lines = ['        <{} width="{}" height="{}">'.format(tag, ROW_W, ROW),
             '          <control type="image">',
             "            <width>{}</width>".format(ROW_W),
             "            <height>64</height>",
             # 2 px of nothing at the sides (settings/row*.png): the layout box clips what it holds
             '            <texture border="20,16,20,16" colordiffuse="{}">{}</texture>'.format(
                 "text" if focused else "line", "settings/row.png" if focused else "settings/row-outline.png"),
             "          </control>"]
    lines += image(right - 24, 20, 24, "settings/check.png", "ink" if focused else "accent", visible=SELECTED)
    if not detailed:
        lines += label(24, right - 24 - 24, font, ink, "ListItem.Label", visible="!" + SELECTED)
        lines += label(24, right - 24 - 48, font, ink, "ListItem.Label", visible=SELECTED)
        lines += label(24, right - 24, "metasmall", sub, "ListItem.Label2", align="right", visible="!" + SELECTED)
        lines += label(24, right - 24 - 40, "metasmall", sub, "ListItem.Label2", align="right", visible=SELECTED)
    else:
        # Our menus: the action's icon, the label, a value at the right
        lines += image(24, 20, 24, "$INFO[ListItem.Property(icon),icons/action-,.png]", ink, visible=OURS)
        lines += label(64, right - 64, font, ink, "ListItem.Label", visible=OURS)
        lines += label(64, right - 64, "metasmall", sub, "ListItem.Label2", align="right", visible=OURS)
        # An app (Añadir app): its banner, or its icon on the surface, or the surface alone, as on Inicio
        icon = 28
        for art, left, top, width, height, extra in (
                ("surface", 16, 12, MINI_W, MINI_H, ""),
                ("icon", 16 + (MINI_W - icon) // 2, 12 + (MINI_H - icon) // 2, icon, icon, "keep"),
                ("thumb", 16, 12, MINI_W, MINI_H, "mask")):
            lines += ['          <control type="image">',
                      "            <left>{}</left>".format(left),
                      "            <top>{}</top>".format(top),
                      "            <width>{}</width>".format(width),
                      "            <height>{}</height>".format(height),
                      '            <texture{} background="true">$INFO[ListItem.Art({})]</texture>'.format(
                          ' diffuse="masks/app.png"' if extra == "mask" else "", art)]
            if extra == "keep":
                lines.append("            <aspectratio>keep</aspectratio>")
            elif extra == "mask":
                lines.append('            <aspectratio scalediffuse="false">scale</aspectratio>')
            lines += ["            <visible>{}</visible>".format(APP), "          </control>"]
        lines += label(16 + MINI_W + 17, right - 16 - MINI_W - 17, font, ink, "ListItem.Label", visible=APP)
        # Kodi's details (add-ons): its icon, the name and a line of summary under it; with no
        # summary (the peripherals) the name in the middle of the row
        lines += image(16, 12, 40, "$INFO[ListItem.Icon]", visible=KODIS + " + " + HAS_ICON, aspect="keep")
        for left, test in ((72, KODIS + " + " + HAS_ICON), (24, KODIS + " + !" + HAS_ICON)):
            width = right - left - 40
            lines += label(left, width, font, ink, "ListItem.Label", top=6, height_=30,
                           visible=test + " + " + HAS_SUMMARY)
            lines += label(left, width, font, ink, "ListItem.Label", visible=test + " + !" + HAS_SUMMARY)
            lines += label(left, width, "note19", sub, "ListItem.Label2", top=34, height_=24, visible=test)
    lines.append("        </{}>".format(tag))
    return lines


def list_control(list_id, detailed):
    lines = ['      <control type="list" id="{}">'.format(list_id),
             "        <left>{}</left>".format(PAD),
             "        <top>{}</top>".format(HEADER[True]),
             "        <width>{}</width>".format(ROW_W),
             "        <height>{}</height>".format(MAX_ROWS * ROW - 8),
             "        <orientation>vertical</orientation>",
             "        <pagecontrol>61</pagecontrol>",
             '        <scrolltime tween="cubic" easing="out">200</scrolltime>',
             "        <ondown>9001</ondown>",
             slide(PROGRESS, PROGRESS_ON),
             slide(WHERE, WHERE_ON),
             slide(HEADER[False] - HEADER[True], PLAIN)]
    lines += layout("itemlayout", False, detailed) + layout("focusedlayout", True, detailed)
    lines.append("      </control>")
    return "\n".join(lines)


def footer_slides():
    """The buttons and the hint follow the last row."""
    lines = [slide((min(n, MAX_ROWS) - 1) * ROW, count(n)) for n in range(2, MAX_ROWS + 1)]
    lines += [slide(PROGRESS, PROGRESS_ON), slide(WHERE, WHERE_ON), slide(HEADER[False] - HEADER[True], PLAIN)]
    return "\n".join(lines)


def dialog_button(control_id):
    return "\n".join([
        '          <control type="button" id="{}">'.format(control_id),
        "            <width>auto</width>",
        "            <height>56</height>",
        "            <textoffsetx>26</textoffsetx>",
        "            <aligny>center</aligny>",
        "            <font>button22</font>",
        "            <textcolor>body</textcolor>",
        "            <focusedcolor>ink</focusedcolor>",
        '            <texturefocus border="20,16,20,16" colordiffuse="text">settings/row.png</texturefocus>',
        '            <texturenofocus border="20,16,20,16" colordiffuse="line">settings/row-outline.png</texturenofocus>',
        "            <pulseonselect>false</pulseonselect>",
        "          </control>"])


first_footer = HEADER[True] + ROW - 8 + 24  # one row, an eyebrow: where the buttons start
# Kodi's save question while Juegos resumes a game (kodyfin.games.SAVES_DIALOG)
RESUMING = "Window.IsActive(10830) + String.IsEqual(Window(Home).Property(kodyfin.games.resume),1)"
xml = """<?xml version="1.0" encoding="UTF-8"?>
<!-- Kodi's select dialog (mockups 10, 15, 55 and L32). Our menus (the item menu, the question where to
     start, the versions, a title not here) bring an eyebrow and the header's progress line or line of
     where to watch it in
     Window(Home).Property(kodyfin.menu.*) and an icon and a value on each row; Kodi's own lists
     bring the value in use (checked), an add-on's icon and summary, and buttons such as Aceptar
     for a multiple choice (5, 8). Kodi does not size this dialog to its items, so there is a
     panel for every count up to {max_rows}, with and without the eyebrow and the buttons, centred;
     a longer list scrolls in {max_rows} rows with a scrollbar.
     Kodi asks which save as a game with saves starts with no core named (window 10830, the newest
     first): while Juegos resumes (Home's kodyfin.games.resume, the plugin's gamespage.py) it is answered
     with the newest and drawn hidden; three seconds on the flag goes, so a question left open shows.
     Written by tools/skin_select_dialog.py: edit the sizes there and run it again. -->
<window>
  <defaultcontrol always="true">3</defaultcontrol>
  <include>DialogMotion</include>
  <onload condition="{resuming}">Action(Select)</onload>
  <onload condition="{resuming}">AlarmClock(kodyfinresume,ClearProperty(kodyfin.games.resume,home),00:03,silent)</onload>
  <controls>
    <control type="image">
      <left>0</left>
      <top>0</top>
      <width>1920</width>
      <height>1080</height>
      <texture colordiffuse="dialogdim">white.png</texture>
      <animation effect="fade" start="100" end="0" time="0" condition="{resuming}">Conditional</animation>
    </control>
    <control type="group">
      <left>{left}</left>
      <top>0</top>
      <animation effect="fade" start="100" end="0" time="0" condition="{resuming}">Conditional</animation>
{panels}
      <control type="group">
{moves}
      <control type="label">
        <left>{pad}</left>
        <top>38</top>
        <width>{row_w}</width>
        <height>24</height>
        <font>caption</font>
        <textcolor>quiet</textcolor>
        <label>$INFO[Window(Home).Property(kodyfin.menu.eyebrow)]</label>
      </control>
      <control type="label" id="1">
        <left>{pad}</left>
        <top>{title}</top>
        <width>{row_w}</width>
        <height>46</height>
        <font>heading</font>
        <textcolor>text</textcolor>
{title_slide}
      </control>
      <control type="group">
        <left>{pad}</left>
        <top>{progress_top}</top>
        <visible>{progress_on}</visible>
        <control type="progress">
          <top>7</top>
          <width>320</width>
          <height>6</height>
          <texturebg border="3" colordiffuse="dialogtrack">shapes/bar.png</texturebg>
          <midtexture border="3" colordiffuse="accent">shapes/bar.png</midtexture>
          <info>Container(6).ListItemAbsolute(0).PercentPlayed</info>
        </control>
        <control type="label">
          <left>336</left>
          <width>340</width>
          <height>21</height>
          <aligny>center</aligny>
          <font>metasmall</font>
          <textcolor>meta</textcolor>
          <label>$INFO[Window(Home).Property(kodyfin.menu.progress)]</label>
        </control>
      </control>
      <!-- A title from elsewhere (mockup L32): where to watch it, after its service's official logo
           (TMDb's, kodyfin.menu.mark; the mask and edge of media/sources) -->
      <control type="grouplist">
        <left>{pad}</left>
        <top>{where_top}</top>
        <width>{row_w}</width>
        <height>30</height>
        <orientation>horizontal</orientation>
        <itemgap>12</itemgap>
        <usecontrolcoords>true</usecontrolcoords>
        <visible>{where_on}</visible>
        <control type="group">
          <width>30</width>
          <height>30</height>
          <visible>!String.IsEmpty(Window(Home).Property(kodyfin.menu.mark))</visible>
          <control type="image">
            <width>30</width>
            <height>30</height>
            <texture diffuse="masks/logo.png" background="true">$INFO[Window(Home).Property(kodyfin.menu.mark)]</texture>
            <aspectratio>stretch</aspectratio>
          </control>
          <control type="image">
            <width>30</width>
            <height>30</height>
            <texture>sources/edge-30.png</texture>
          </control>
        </control>
        <control type="label">
          <width>auto</width>
          <height>30</height>
          <aligny>center</aligny>
          <font>mono19</font>
          <textcolor>body</textcolor>
          <label>$INFO[Window(Home).Property(kodyfin.menu.where)]</label>
        </control>
      </control>
{simple}
{detailed}
      <control type="scrollbar" id="61">
        <left>{bar_left}</left>
        <top>{list_top}</top>
        <width>6</width>
        <height>{list_h}</height>
        <orientation>vertical</orientation>
        <showonepage>false</showonepage>
        <texturesliderbackground border="3" colordiffuse="line">shapes/bar.png</texturesliderbackground>
        <texturesliderbar border="3" colordiffuse="quiet">shapes/bar.png</texturesliderbar>
        <texturesliderbarfocus border="3" colordiffuse="quiet">shapes/bar.png</texturesliderbarfocus>
        <textureslidernib/>
        <textureslidernibfocus/>
        <onleft condition="Control.IsVisible(3)">3</onleft>
        <onleft condition="Control.IsVisible(6)">6</onleft>
        <visible>{long}</visible>
{list_slides}
      </control>
      <control type="group">
        <left>{pad}</left>
        <top>{footer}</top>
{footer_slides}
        <control type="grouplist" id="9001">
          <width>{row_w}</width>
          <height>56</height>
          <orientation>horizontal</orientation>
          <itemgap>12</itemgap>
          <onup condition="Control.IsVisible(3)">3</onup>
          <onup condition="Control.IsVisible(6)">6</onup>
{button5}
{button8}
        </control>
        <control type="label">
          <width>{row_w}</width>
          <height>{hint}</height>
          <font>hint</font>
          <textcolor>quiet</textcolor>
          <label>$LOCALIZE[31033]</label>
          <visible>!{hint_own}</visible>
          <animation effect="slide" end="0,{hint_gap}" time="0" condition="{plain}">Conditional</animation>
          <animation effect="slide" end="0,{buttons}" time="0" condition="{with_buttons}">Conditional</animation>
        </control>
        <!-- A menu's own line instead: a title not here credits JustWatch for where to watch it -->
        <control type="label">
          <width>{row_w}</width>
          <height>{hint}</height>
          <font>hint</font>
          <textcolor>quiet</textcolor>
          <label>$INFO[Window(Home).Property(kodyfin.menu.hint)]</label>
          <visible>{hint_own}</visible>
          <animation effect="slide" end="0,{hint_gap}" time="0" condition="{plain}">Conditional</animation>
          <animation effect="slide" end="0,{buttons}" time="0" condition="{with_buttons}">Conditional</animation>
        </control>
      </control>
      <!-- Kodi's Cancelar: Back does it -->
      <control type="button" id="7"><visible>false</visible></control>
      </control>
    </control>
  </controls>
</window>
""".format(max_rows=MAX_ROWS, left=(1920 - WIDTH) // 2, resuming=RESUMING, panels="\n".join(panels), moves="\n".join(moves),
           pad=PAD, row_w=ROW_W, title=TITLE[True], title_slide=slide(TITLE[False] - TITLE[True], PLAIN),
           progress_top=TITLE[True] + 46 + 20, progress_on=PROGRESS_ON, simple=list_control(3, False),
           detailed=list_control(6, True), bar_left=PAD + ROW_W + 12, list_top=HEADER[True],
           list_h=MAX_ROWS * ROW - 8, long=LONG,
           list_slides="\n".join([slide(PROGRESS, PROGRESS_ON), slide(WHERE, WHERE_ON),
                                   slide(HEADER[False] - HEADER[True], PLAIN)]),
           where_top=TITLE[True] + 46 + 12, where_on=WHERE_ON, hint_own=HINT_OWN,
           footer=first_footer, footer_slides=footer_slides(), button5=dialog_button(5), button8=dialog_button(8),
           hint=HINT, hint_gap=HINT_GAP[False] - HINT_GAP[True], plain=PLAIN, buttons=BUTTONS,
           with_buttons=WITH_BUTTONS)
OUT.write_text(xml, encoding="utf-8", newline="\n")
print("{}: {} lines, {} shapes".format(OUT.name, xml.count("\n"), len(VARIANTS)))
