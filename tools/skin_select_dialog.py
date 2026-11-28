"""Write the TV skin's DialogSelect.xml, the dialog our menus use (mockups 10 and 15).

Usage: python tools/skin_select_dialog.py

Kodi does not size this dialog to its items, so it gets one panel size per item count,
centred, from the row, header and footer heights below. Edit those and run it again.
"""
from pathlib import Path

OUT = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv" / "1080i" / "DialogSelect.xml"

ROW = 72          # 64 px row + 8 px gap
HEADER = 140      # padding 40, eyebrow 19, gap 12, title 41, gap 28
PROGRESS = 38     # the resume question's progress row: gap 20 and 18 px
FOOTER = 82       # gap 24, hint 18, padding 40
MAX_ROWS = 8
TITLE_BOTTOM = 112  # padding 40, eyebrow 19, gap 12, title 41
PROGRESS_ON = "!String.IsEmpty(Window(Home).Property(kodyfin.menu.progress))"


def height(n, progress=False):
    return HEADER + (PROGRESS if progress else 0) + n * ROW - 8 + FOOTER


def count(n):
    test = "Integer.IsEqual" if n < MAX_ROWS else "Integer.IsGreater"
    value = n if n < MAX_ROWS else MAX_ROWS - 1
    return "[{0}(Container(3).NumItems,{1}) | {0}(Container(6).NumItems,{1})]".format(test, value)


base_top = (1080 - height(MAX_ROWS)) // 2
panels, slides = [], []
for n, progress in [(n, False) for n in range(1, MAX_ROWS + 1)] + [(2, True)]:
    h = height(n, progress)
    top = (1080 - h) // 2
    condition = count(n) + (" + " if progress else " + !") + PROGRESS_ON
    for texture, colour, border in (("shapes/r20.png", "dialog", 22), ("shapes/outline-r22.png", "dialogline", 24)):
        panels.append("\n".join([
            '      <control type="image">',
            "        <width>760</width>",
            "        <height>{}</height>".format(h),
            '        <texture border="{}" colordiffuse="{}">{}</texture>'.format(border, colour, texture),
            "        <visible>{}</visible>".format(condition),
            "      </control>"]))
    if top != base_top:
        slides.append('      <animation effect="slide" end="0,{}" time="0" condition="{}">Conditional</animation>'
                      .format(top - base_top, condition))


def label(left, width, font, colour, info, align=None):
    lines = ['          <control type="label">',
             "            <left>{}</left>".format(left),
             "            <width>{}</width>".format(width),
             "            <height>64</height>"]
    if align:
        lines.append("            <align>{}</align>".format(align))
    lines += ["            <aligny>center</aligny>",
              "            <font>{}</font>".format(font),
              "            <textcolor>{}</textcolor>".format(colour),
              "            <label>$INFO[{}]</label>".format(info),
              "          </control>"]
    return lines


def layout(tag, focused, icons):
    text_x = 64 if icons else 24
    text_w = 680 - text_x - 24
    lines = ['        <{} width="680" height="{}">'.format(tag, ROW),
             '          <control type="image">',
             "            <width>680</width>",
             "            <height>64</height>",
             '            <texture border="16" colordiffuse="{}">{}</texture>'.format(
                 "text" if focused else "line", "shapes/r14.png" if focused else "shapes/outline-r14.png"),
             "          </control>"]
    if icons:
        lines += ['          <control type="image">',
                  "            <left>24</left>",
                  "            <top>20</top>",
                  "            <width>24</width>",
                  "            <height>24</height>",
                  '            <texture colordiffuse="{}">$INFO[ListItem.Property(icon),icons/action-,.png]</texture>'
                  .format("ink" if focused else "body"),
                  "          </control>"]
    lines += label(text_x, text_w, "button22" if focused else "label22", "ink" if focused else "body", "ListItem.Label")
    lines += label(text_x, text_w, "mono18", "inksub" if focused else "quiet", "ListItem.Label2", align="right")
    lines.append("        </{}>".format(tag))
    return lines


def list_control(list_id, icons):
    lines = ['      <control type="list" id="{}">'.format(list_id),
             "        <left>40</left>",
             "        <top>{}</top>".format(HEADER),
             "        <width>680</width>",
             "        <height>{}</height>".format(MAX_ROWS * ROW - 8),
             "        <orientation>vertical</orientation>",
             '        <scrolltime tween="cubic" easing="out">200</scrolltime>',
             '        <animation effect="slide" end="0,{}" time="0" condition="{}">Conditional</animation>'
             .format(PROGRESS, PROGRESS_ON)]
    lines += layout("itemlayout", False, icons) + layout("focusedlayout", True, icons)
    lines.append("      </control>")
    return "\n".join(lines)


hint_slides = "\n".join(
    '        <animation effect="slide" end="0,{}" time="0" condition="{}">Conditional</animation>'.format(
        min(n, MAX_ROWS) * ROW, count(n)) for n in range(1, MAX_ROWS + 1))

xml = """<?xml version="1.0" encoding="UTF-8"?>
<!-- Kodi's select dialog, which our menus use (mockups 10 and 15): the item menu, the
     question where to start, the versions. The plugin puts an icon (ListItem.Property(icon))
     and a value (Label2) on each row, and the header's eyebrow and progress line in
     Window(Home).Property(kodyfin.menu.*). Kodi does not size this dialog to its items, so
     there is a panel for each count up to {max_rows}, centred.
     Written by tools/skin_select_dialog.py: edit the heights there and run it again. -->
<window>
  <defaultcontrol always="true">3</defaultcontrol>
  <include>DialogMotion</include>
  <controls>
    <control type="image">
      <left>0</left>
      <top>0</top>
      <width>1920</width>
      <height>1080</height>
      <texture colordiffuse="dialogdim">white.png</texture>
    </control>
    <control type="group">
      <left>580</left>
      <top>{base_top}</top>
{slides}
{panels}
      <control type="label">
        <left>40</left>
        <top>38</top>
        <width>680</width>
        <height>22</height>
        <font>mono16</font>
        <textcolor>quiet</textcolor>
        <label>$INFO[Window(Home).Property(kodyfin.menu.eyebrow)]</label>
      </control>
      <control type="label" id="1">
        <left>40</left>
        <top>66</top>
        <width>680</width>
        <height>44</height>
        <font>title34</font>
        <textcolor>text</textcolor>
      </control>
      <control type="group">
        <left>40</left>
        <top>{progress_top}</top>
        <visible>{progress_on}</visible>
        <control type="progress">
          <top>6</top>
          <width>320</width>
          <height>6</height>
          <texturebg border="3" colordiffuse="herotrack">shapes/bar.png</texturebg>
          <midtexture border="3" colordiffuse="accent">shapes/bar.png</midtexture>
          <info>Container(6).ListItemAbsolute(0).PercentPlayed</info>
        </control>
        <control type="label">
          <left>336</left>
          <width>340</width>
          <height>18</height>
          <aligny>center</aligny>
          <font>mono18</font>
          <textcolor>meta</textcolor>
          <label>$INFO[Window(Home).Property(kodyfin.menu.progress)]</label>
        </control>
      </control>
{simple}
{detailed}
      <control type="label">
        <left>40</left>
        <top>{hint_top}</top>
        <width>680</width>
        <height>20</height>
        <font>mono15</font>
        <textcolor>quiet</textcolor>
        <label>$LOCALIZE[31033]</label>
        <animation effect="slide" end="0,{progress}" time="0" condition="{progress_on}">Conditional</animation>
{hint_slides}
      </control>
      <!-- Buttons Kodi expects; our menus do not use them -->
      <control type="button" id="5"><visible>false</visible></control>
      <control type="button" id="7"><visible>false</visible></control>
      <control type="button" id="8"><visible>false</visible></control>
    </control>
  </controls>
</window>
""".format(max_rows=MAX_ROWS, base_top=base_top, slides="\n".join(slides), panels="\n".join(panels),
           progress_top=TITLE_BOTTOM + 20, progress_on=PROGRESS_ON, simple=list_control(3, False),
           detailed=list_control(6, True), hint_top=HEADER - 8 + 24, progress=PROGRESS, hint_slides=hint_slides)
OUT.write_text(xml, encoding="utf-8", newline="\n")
print("{}: {} lines, base top {}".format(OUT.name, xml.count("\n"), base_top))
