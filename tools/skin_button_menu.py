"""Write the TV skin's DialogButtonMenu.xml: Kodi's power menu as our select dialog (mockup 55).

Usage: python tools/skin_button_menu.py

Kodi lists the choices this device offers (on the Streamer, Salir alone) as static items with
their conditions, and does not size the dialog to them, so there is a panel for each count.
"""
from pathlib import Path

out = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv" / "1080i" / "DialogButtonMenu.xml"
ROW, WIDTH, PAD = 72, 760, 40
HEADER, HINT_GAP, HINT, BOTTOM = 108, 46, 22, 54
ITEMS = [
    ("$LOCALIZE[13012]", ["Quit()"], ["System.ShowExitButton"]),
    ("$LOCALIZE[13016]", ["Powerdown()"], ["System.CanPowerDown"]),
    ("$LOCALIZE[20150]", ["AlarmClock(shutdowntimer,Shutdown())"],
     ["!System.HasAlarm(shutdowntimer)", "System.CanPowerDown | System.CanSuspend | System.CanHibernate"]),
    ("$LOCALIZE[20151] $INFO[System.AlarmPos,(,)]", ["CancelAlarm(shutdowntimer)"], ["System.HasAlarm(shutdowntimer)"]),
    ("$LOCALIZE[13011]", ["Dialog.Close(shutdownmenu)", "Suspend()"], ["System.CanSuspend"]),
    ("$LOCALIZE[13010]", ["Dialog.Close(shutdownmenu)", "Hibernate()"], ["System.CanHibernate"]),
    ("$LOCALIZE[13013]", ["Reset()"], ["System.CanReboot"]),
    ("$LOCALIZE[20126] $INFO[System.ProfileName]", ["Dialog.Close(all,true)", "System.LogOff"],
     ["System.HasLoginScreen | Integer.IsGreater(System.ProfileCount,1)", "System.Loggedon"]),
    ("$LOCALIZE[13017]", ["InhibitIdleShutdown(true)"], ["System.HasShutdown + !System.IdleShutdownInhibited"]),
    ("$LOCALIZE[13018]", ["InhibitIdleShutdown(false)"], ["System.HasShutdown + System.IdleShutdownInhibited"]),
]
MAX = 8


def count(n):
    return ("Integer.IsEqual(Container(9000).NumItems,{})".format(n) if n < MAX
            else "Integer.IsGreater(Container(9000).NumItems,{})".format(MAX - 1))


def height(n):
    return HEADER + min(n, MAX) * ROW - 8 + HINT_GAP + HINT + BOTTOM


panels, moves = [], []
for n in range(1, MAX + 1):
    h = height(n)
    top = (1080 - h) // 2
    for texture, colour, border in (("shapes/r20.png", "dialog", 22), ("shapes/outline-r22.png", "dialogline", 24)):
        panels.append("""      <control type="image">
        <top>{}</top>
        <width>{}</width>
        <height>{}</height>
        <texture border="{}" colordiffuse="{}">{}</texture>
        <visible>{}</visible>
      </control>""".format(top, WIDTH, h, border, colour, texture, count(n)))
    moves.append('        <animation effect="slide" end="0,{}" time="0" condition="{}">Conditional</animation>'
                 .format(top, count(n)))

items = []
for label, actions, conditions in ITEMS:
    lines = ["          <item>", "            <label>{}</label>".format(label)]
    lines += ["            <onclick>{}</onclick>".format(action) for action in actions]
    lines += ["            <visible>{}</visible>".format(condition) for condition in conditions]
    lines.append("          </item>")
    items.append("\n".join(lines))


def row(focused):
    return """          <control type="image">
            <width>680</width>
            <height>64</height>
            <texture border="16" colordiffuse="{fill}">{texture}</texture>
          </control>
          <control type="label">
            <left>24</left>
            <width>632</width>
            <height>64</height>
            <aligny>center</aligny>
            <scroll>false</scroll>
            <font>{font}</font>
            <textcolor>{colour}</textcolor>
            <selectedcolor>{colour}</selectedcolor>
            <label>$INFO[ListItem.Label]</label>
          </control>""".format(fill="text" if focused else "line", texture="shapes/r14.png" if focused else "shapes/outline-r14.png",
                               font="button" if focused else "label", colour="ink" if focused else "body")


hint_moves = "\n".join('          <animation effect="slide" end="0,{}" time="0" condition="{}">Conditional</animation>'
                       .format((min(n, MAX) - 1) * ROW, count(n)) for n in range(2, MAX + 1))
xml = """<?xml version="1.0" encoding="UTF-8"?>
<!-- Kodi's power menu (the shutdown menu): what this device can do (on the Streamer, Salir alone),
     in our select dialog's look (mockup 55), a panel for each count of choices.
     Written by tools/skin_button_menu.py: edit it there and run it again. -->
<window>
  <defaultcontrol always="true">9000</defaultcontrol>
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
      <left>{left}</left>
      <top>0</top>
{panels}
      <control type="group">
{moves}
        <control type="label">
          <left>{pad}</left>
          <top>40</top>
          <width>680</width>
          <height>46</height>
          <font>heading</font>
          <textcolor>text</textcolor>
          <label>$LOCALIZE[13005]</label>
        </control>
        <control type="list" id="9000">
          <left>{pad}</left>
          <top>{header}</top>
          <width>680</width>
          <height>{list_h}</height>
          <orientation>vertical</orientation>
          <scrolltime tween="cubic" easing="out">200</scrolltime>
          <itemlayout width="680" height="{row}">
{rest}
          </itemlayout>
          <focusedlayout width="680" height="{row}">
{focus}
          </focusedlayout>
          <content>
{items}
          </content>
        </control>
        <control type="label">
          <left>{pad}</left>
          <top>{hint_top}</top>
          <width>680</width>
          <height>{hint}</height>
          <font>hint</font>
          <textcolor>quiet</textcolor>
          <label>$LOCALIZE[31033]</label>
{hint_moves}
        </control>
      </control>
    </control>
  </controls>
</window>
""".format(left=(1920 - WIDTH) // 2, panels="\n".join(panels), moves="\n".join(moves), pad=PAD, header=HEADER,
           list_h=MAX * ROW - 8, row=ROW, rest=row(False), focus=row(True), items="\n".join(items),
           hint_top=HEADER + ROW - 8 + HINT_GAP, hint=HINT, hint_moves=hint_moves)
out.write_text(xml, encoding="utf-8", newline="\n")
print(out.name, xml.count("\n"), "lines")
