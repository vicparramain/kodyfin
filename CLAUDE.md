# CLAUDE.md

kodyfin is a Kodi front end for a friend's Jellyfin server: a TV skin (remote), later a touch skin (phone), a plugin, a playback service, a setup wizard and a Kodi repository. Full spec: docs/spec.md. Mockups: docs/mockups (PNG renders plus their canvas sources, with exact sizes and colors).

## Add-on ids
script.module.kodyfin, plugin.video.kodyfin, service.kodyfin, skin.kodyfin.tv, skin.kodyfin.touch, screensaver.kodyfin, script.kodyfin.setup, repository.kodyfin

## Hard rules
- Never change or require anything on the Jellyfin server. Normal user token only.
- Build for Kodi 21 Omega and 22 Piers at once: require xbmc.gui 5.17.0 and xbmc.python 3.0.0. Kodi 22 (RC2) still accepts both (abi 5.17.0 and 3.0.0); only Estuary 22 needs 5.18.0.
- JellyCon stays unmodified: we call its play URLs, read its window properties and set a few of its settings from the setup wizard (JellyCon integration in the spec).
- Logic shared by plugin and service lives in script.module.kodyfin with no Kodi imports, so pytest runs it on the computer.
- No live TV: the user dropped it (Live TV: dropped, in the spec).
- Every window the user can see uses our visual system. No Estuary or add-on default look anywhere.
- Light but never abrupt: animate only position, scale and opacity, 160 to 300 ms (Motion in the spec). Nothing scrolls by itself: a plot that does not fit ends in an ellipsis and the item pages offer Leer más (Kodi's autoscroll moves in steps; the user turned it down).
- Duplicates are one entry; play the highest resolution unless the user picks another version.
- The UI never says "servidor" (nor "en tu servidor"): say "Disponible" / "No disponible". Code and comments may say server.
- Only show what is on the server. Recommendation rows are computed once a day by the service and cached, never on Home load.
- English for code, comments, identifiers and source strings (resource.language.en_gb). Spanish lives in resource.language.es_es.
- No secrets or personal data in the repo: server URL, users, tokens, API keys, Trakt credentials. Local dev values go in .env, which git ignores (see .env.example).
- Cached rows, server-resized images, no live blur, rows load only for the visible section.

## Workflow
- Analyse feasibility and agree the plan before writing code for a new part. Work in the spec's build order.
- Check every Jellyfin endpoint against the server's OpenAPI document before using it: add it to tools/check_server.py and run it. Use only documented routes, never the legacy /Users/{userId}/… ones.
- Dev token: python tools/jellyfin_login.py logs in with Quick Connect and fills JELLYFIN_TOKEN in .env. No passwords anywhere.
- Build with python tools/build_repo.py (zips, addons.xml, addons.xml.md5). CI runs the tests and the skin lint, then publishes to GitHub Pages. Kodi only updates an add-on whose version went up: bump addon.xml to ship a change.
- Test fixtures come from python tools/record_fixtures.py, which strips anything identifying; never commit raw server responses.
- Tests: pytest with sanitised API fixtures for prefix stripping, duplicate grouping, the Seguir viendo merge and recommendation scoring.
- Small commits, one add-on per change when possible.

## Skin notes (Kodi behaviour that cost time)
- Each list item is clipped to its layout box, zoomed with it. Leave a margin in itemlayout/focusedlayout for the focus ring and shift the list to compensate.
- In static <content>, a value that is only digits is read as a string id ($LOCALIZE). Wrap numbers in $NUMBER[...].
- Labels do not wrap inside list layouts; use a textbox. Kodi has no bottom alignment for text.
- Two images with the same rounded mask add up at the anti-aliased corners and leave a light rim: draw one masked layer at a time, and keep overlays 1 px inside the curve.
- Rendering is about 1 % wider than the browser's; leave a few px of slack where the mockups fit text exactly.
- The Spanish language pack picks the region "Canarias (12 horas)"; set "España (24 horas)" for the 24-hour clock.
- Kodi loads an add-on's strings.po only when Kodi starts: after adding an add-on or changing its strings, use python tools/dev.py push <id> --restart. Skin strings reload with the skin.
- Run python tools/lint_skin.py before pushing: Kodi reports missing includes, fonts, textures and strings only at run time.
- A list picks one itemlayout for the whole list: layout conditions are not evaluated per item. It re-picks only when the layout in use stops matching, so a layout without a condition, once picked, stays: give the fallback a condition too. When no layout matches, Kodi draws the first one in the file, whatever is last: season tabs asking for a width no layout named came out 100 px wide, cut to "… 8". Items of different widths are impossible; buttons that fit their text are Kodi buttons with <width>auto</width> in a grouplist.
- Kodi reads no $INFO in a button's textures, and in its media windows it overwrites Label2 by the sort order: pass values as properties.
- In Kodi's video window, ListItem.* is always the view's item, whatever list has focus: read the focused list as Container($INFO[System.CurrentControlId]).ListItem (the item menu does).
- A list with its own <visible>false</visible> is never filled; one hidden by a parent group is filled with the path it had when the window opened, but Kodi does not process hidden controls, so a path that changes while it is hidden never loads: fold such a row with a time="0" fade instead. Keep lists that only feed values visible but off screen.
- Up, Down, Left or Right towards a control that cannot take focus (hidden, or a list with no items that is not loading) follows that control's own navigation in the same direction, running its non-navigation actions on the way. Inicio's empty rows rely on it.
- Inside a list's layouts and its onclick, Container(id).ListItemAbsolute(n) reads that list's own items, not list id's: static items must carry the values themselves (Kodi refreshes them once a second).
- After Back in the video window, focus stays on the old page's control even when it is hidden; Kodi moves it only if the old view had focus. Pages opened from the grid send Back through a hidden relay (9902).
- A SetFocus right after a plugin page loads, or right after a dialog closes, can go to the closing dialog and be lost: wait a moment first.
- Control.Move wraps around a list, so a large negative offset lands anywhere. To send a list back to its first item, move back by its CurrentItem (which wraps to the last) and then 1 forward.
- Kodi checks the conditions of all of one control's actions (an <onclick>, <onfocus>, <onback>... list) before it runs the first one (CGUIAction::ExecuteActions, Kodi 21 and 22), but the conditions of its navigation targets (bare control ids) only after those actions ran. Actions of another control that a SetFocus reaches are checked when they run, so they see the new state (a bar button opening its place). A row that resets itself and then picks its target by "am I at my first title?" sees itself there: navigate to a hidden relay that does the reset instead (the person page's 9904).
- SetProperty and ClearProperty without a window act on the focused window, and Window.Property(...) reads the topmost dialog: while a plugin page loads that is the busy dialog, so the value goes to it or comes from it. Name the window (SetProperty(x,1,videos), Window(videos).Property(x)) in anything that runs around a page change.
- An Action(back) or Action(parentdir) run from a control's actions is handled after the rest of that list: nothing after it may undo what the Back still needs. The person page's relay (9903) only sets its properties; the view that receives the focus clears them.
- A list can take the focus only when it holds items or is loading them, and a row of a page that has just opened starts loading only once the page is drawn: a SetFocus to it right away is lost. The person page names the row and a skin timer (Timers.xml) focuses it once Container(id).IsUpdating or it has items.
- A hidden list is not processed, so it keeps its items and its place while another page of the video window shows (a path that changes meanwhile does not load): Back finds a row as it was left, with no history. A list that reloads keeps its selected index unless it finds the old item's path among the new ones: give items a path that differs per filter when a row must start at its first title.
- In the video window, SetFocus to any view id (50) focuses the view on show, whichever it is. A page opened with Container.Update from a control that is not the view (the top bar's Mi lista) leaves the focus there: focus the view first (with kodyfin.back and kodyfin.leaving set, so the old page's view does not pass it on), and the new page's view gets it.
- A togglebutton (four textures: alttexture* while usealttexture holds) sizes its normal textures only when its label's width changes: one that loads "selected" with <width>auto</width> keeps them at nothing. Give <altlabel> a different text (a trailing no-break space, or a hair space, U+200A, which moves the buttons after it least). $VAR works in its textcolor and focusedcolor.
- A control whose look follows a state the page switches without loading again (Mi lista's heart) must stay one control: a togglebutton whose usealttexture reads the state. Two buttons shown by turns lose the focus, as the focused one hides.
- A button has one font. Where a look changes the weight (the top bar's focused pill and place on show in Inter SemiBold, the others in Medium), keep the button that takes the keys and let it hide while it has the focus (allowhiddenfocus: it keeps the focus, the keys and its clicks), and draw each other look as a disabled button of its own, shown instead. In a grouplist give those disabled buttons ids: the grouplist links its children by id for Left and Right (an id of 0 links nothing), and Kodi passes over the disabled ones along that chain.
- Nothing draws past the screen's edge: a list item ending at it (from 96, a row's seventh poster) gets its zoom and focus ring cut there. Keep the focus one place short of it (the row's movement).
- A skin file named custom*.xml with <window type="dialog" id="1130"> is a dialog of its own: ActivateWindow(1130) opens it (Kodi adds 10000 to the id).
- Kodi draws no SVG. Headless Edge (--headless=new) draws a background whatever --default-background-color says: tools/skin_assets.py tmdb draws TMDb's logo on black and on white and takes each pixel's alpha from the difference.
- Kodi loads the content of hidden lists too. ActivateWindow(window,path,return) with a path the window has seen keeps it where it was left: give each opening a unique parameter.
- Masked artwork that Kodi crops (aspectratio scale) needs scalediffuse="false", or the mask stretches with the image.
- Every image from the server or a list item needs background="true": without it Kodi loads it on the drawing thread, downloading it if it is not cached, and the screen freezes up to a quarter of a second when a card comes into view (measured on the Streamer). No fadetime inside list layouts: focus swaps itemlayout and focusedlayout, the image is new each time and would fade in again, a flash.
- List labels scroll while focused unless <scroll>false</scroll>; buttons pulse while focused unless <pulseonselect>false</pulseonselect>.
- Never wait for a builtin that runs Python (Container.Refresh, Container.Update, RunPlugin), as the dev bridge's builtin does: Kodi deadlocks. Use its async command.
- Every control with an orientation is vertical unless told <orientation>horizontal</orientation>, sliders too: a vertical slider scales its nib by the control's width and draws it huge. A slider scales its nib by its bar texture's height, so the bar is a clear strip as tall as the nib.
- Progress, ranges and slider controls move a texture taller than their background down by half the difference, and a progress fill at 0 % still draws its 9-slice ends: give them a background exactly as tall (clear when it should not show) and hide the fill at 0.
- A ranges control reads its info as "start,end,..." percentages with std::stof: anything but plain numbers there aborts Kodi.
- Test keymaps over JSON-RPC with Input.ButtonEvent (button, keymap "KB"): Input.Up and Input.ExecuteAction skip the keymaps. Each of them resets System.IdleTime, as a key does.
- An <onback> that runs a builtin (SetFocus(...)) lets the window handle Back afterwards too, so a dialog closes: name the control to go to instead (<onback>9201</onback>).
- An <onback> whose conditions all fail is as good as absent: the window handles Back, and a Python window's onAction gets it. The TopBar include turns the bar's own Back off that way (back_if) in Buscar's window, whose Python takes it.
- After the Streamer wakes from sleep, Kodi leaves no control in focus (System.CurrentControlId empty) and the first key only brings it back. service.kodyfin sends SetFocus(9900) a second after System.OnWake (xbmc.Monitor.onNotification, sender "xbmc") while Home has nothing in focus. JSON-RPC answered 3.7 s after the wake key: act on the notification, not on a timer.
- A grouplist keeps Left and Right (or Up and Down) for its own items; its own onleft and onright run at its ends, and only when the grouplist has an id.
- Kodi gives the keys to the dialog opened last, whatever <zorder> says (it only orders drawing): to take the keys back, close a dialog and open it again.
- Window.IsVisible(SkipDialog.xml) names an add-on's window by its file, as JellyCon's dialogs have no fixed id.
- A list or panel whose onup, ondown, onleft or onright all have conditions wraps around when none of them meets (the grid's Up from its first row went to the last poster): add a noop for the remaining case.
- Container.Update(path) puts the path on the video window's history, and Back walks back through it; with replace, Kodi rebuilds the history from the path's parents (a plugin's root). Where the URL changes in place (the grid's filters), Back names a relay whose onfocus runs Action(PreviousMenu): the window leaves on PreviousMenu whatever its history.
- While a new listing loads, the video window still holds the last one, so the default control's conditions read the old listing. A view hidden while empty cannot take the focus then: keep it visible.
- Kodi lists ".." in an empty folder even with parent items off (NumItems stays 0): the layouts draw nothing for ListItem.IsParentFolder.
- Container.Property reads the media window's listing from a static list's item labels, conditions and onclick, and from inside list layouts; only ListItem infos (Container(id).ListItem too) turn to the layout's own item there.
- A button sized to its label counts trailing spaces too: Inter's em, en, third-em and hair spaces (U+2003, 2002, 2004, 200A) leave room for icons in the texture's fixed borders on both sides.
- Keys sent while the busy dots show go to that dialog and are lost: when testing over JSON-RPC, wait for a plugin path to load before the next key.
- Kodi 22 RC2 on Windows leaves the Dim screensaver's 20 % layer on after waking, in Estuary too, so a dark capture (max luma 51) is not the skin. dev.py --pc setup turns the PC's screensaver off and dev.py reload clears a stuck one. Check the TV before relying on Dim there.
- Kodi runs a list's <onclick> only when the list has a provider (static <content> or a path). A list filled from Python sends the click to the window's onClick instead, and a static list's click never reaches Python's onClick: Buscar reads OK on its static keys in onAction.
- Python's ControlList.getSelectedPosition() and getSelectedItem() know only the items Python added: on a list with static <content> they answer -1 and None. Read Container(id).CurrentItem (1-based) instead.
- A Python window's onAction gets every action after Kodi has handled it, Back included: handle Back either in Python or in the skin's <onback>, never both.
- A Python window's callbacks (onInit, onAction, onClick) run only in the thread that made the window, while that thread waits in Kodi (xbmc.sleep, doModal, waitForAbort). waitForAbort and xbmc.sleep look every 100 ms at most; doModal wakes at once.
- WindowXML.close() always makes Kodi go back a window, whichever window is on show, and doModal ends only through close(). To end a Python window left under other windows, run it with show() and an xbmc.sleep loop, then drop the object: Kodi deletes a window that is not on show without touching the screen.
- While Kodi stops a script, its GUI thread waits for it (Stop holds the lock the GUI thread takes every frame, up to 5 s and more), and a window on show can only be closed by that thread. A service stops when it updates, so a service must never own a window: Kodi froze for minutes with Buscar on screen. Buscar's window is a script of the plugin (RunScript), which Kodi stops only when it quits.
- In Kodi's keyboard dialog the remote's Back (backspace) deletes a character, and its long press does nothing (VirtualKeyboard keymap): only Hecho and Cancelar close it.
- An animation's explicit center is in its parent's coordinates: the window's for a control at the top, the layout's inside a list item.
- A Conditional animation whose condition already holds when the window opens starts applied (its end state), and reversed it plays back over its whole time. So a fade 100 to 0 on "not on show" makes a layer that starts transparent and fades in and out on one condition, staying visible to Kodi: an image hidden by <visible> frees its texture and loads nothing, one at alpha 0 keeps loading (the screensaver preloads its backdrops so). With reversible="false" it snaps back the moment the condition goes false.
- Kodi 22's image control keeps showing its old texture until the new one is ready, so both sit in memory meanwhile: set the path empty first to let the old one go.
- A label without <aligny> puts its baseline at its top plus the font's ascent, which Kodi takes from the font's bounding box (Archivo Expanded 1.104 em, Inter 1.108, JetBrains Mono 1.02); aligny center centres that whole box (Archivo's is 1.52 em), lower than CSS sets the text.
- A Python dialog's close() runs its WindowClose animation; Kodi removes it once the animation ends, even after the script dropped the object.
- Kodi caches a picture under the address it was asked for: list items' art as image://<url, CURL::Encode'd: lowercase hex, letters, digits and -._!() kept>/. The same picture asked for as a plain URL is downloaded and cached again, so the screensaver asks as list art does (kodyfin.screensaver.kodi_image); Textures.GetTextures (filter url is) tells a cached picture's size, with no request.
- Kodi runs a Python screensaver (xbmc.ui.screensaver) as a script when the screensaver starts and only tells it the end (xbmc.Monitor.onScreensaverDeactivated); it kills one still running 15 s after the key. Any input over JSON-RPC (Input.*, ExecuteAction too) ends a screensaver first and Kodi drops it, so dev.py --pc shot takes the screenshot with the TakeScreenshot built-in while one runs.
- While a screensaver is set (screensaver.mode not empty, Kodi's Dim included), Kodi keeps the OS screensaver off: on Android FLAG_KEEP_SCREEN_ON (CheckOSScreenSaverInhibitionSetting), so Google TV never sleeps while Kodi is in front. Kodi has no DPMS on Android: only emptying screensaver.mode lets the screen go, and Kodi's own screensaver stays active until a key meanwhile (screensaver.kodyfin gives way so after an hour).

## Testing on the TV
- The dev computer runs Windows without admin rights. Desktop Kodi 22 from the Microsoft Store (no admin needed) is for quick checks: python tools/dev.py --pc <command>, set up once with --pc setup. It runs in a 1600x900 window, so captures are compared after scaling. The Google TV Streamer is the final check (1080p pixels, the remote). It runs Kodi 22 RC2, sideloaded over the Play Store's 21.2 (so Play no longer updates it), and 32-bit Android: install the armeabi-v7a APK, not arm64.
- adb comes from Android platform-tools in %LOCALAPPDATA%\Android\platform-tools (no admin rights). With USB debugging on, the Streamer takes adb on port 5555 without pairing (TV_ADB_ADDRESS in .env). Windows Firewall's prompt for adb can be cancelled: only outgoing connections are used.
- Loop with tools/dev.py: push <addon_id> (installs it and reloads the skin), shot <name> (capture to captures/), log, status. Compare captures with the matching PNG in docs/mockups; the TV renders at 1920x1080 like the mockups. A key over JSON-RPC and a shot take about a second between them, so a capture never shows a 240 ms animation midway.
- Kodi keeps its data on the TV under Android/data/org.xbmc.kodi/files/.kodi/ (add-ons in addons/, log in temp/kodi.log). On Android 14 adb can read it and rewrite existing files, but cannot create files there. So dev.py stages add-ons in /sdcard/kodyfin-dev and the dev bridge (tools/devbridge, never published) copies them into place, called through Kodi's JSON-RPC ("Allow remote control via HTTP" on, credentials in .env).
- Kodi must be the app in front: Android freezes it in the background and its JSON-RPC stops answering. python tools/dev.py front brings it back, but ask first if someone may be watching the TV.
- Before a skin under development becomes active, check that tools/dev.py estuary switches Kodi back to Estuary.
- Keep captures and logs out of the repo.
