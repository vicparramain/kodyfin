# CLAUDE.md

kodyfin is a Kodi front end for a friend's Jellyfin server: a TV skin (remote), later a touch skin (phone), a plugin, a playback service, a setup wizard and a Kodi repository. Full spec: docs/spec.md. Mockups: docs/mockups (PNG renders plus their canvas sources, with exact sizes and colors).

## Add-on ids
script.module.kodyfin, plugin.video.kodyfin, service.kodyfin, skin.kodyfin.tv, skin.kodyfin.touch, script.kodyfin.setup, repository.kodyfin

## Hard rules
- Never change or require anything on the Jellyfin server. Normal user token only.
- Target Kodi 21 Omega (Python 3). Port to Kodi 22 when it is stable.
- JellyCon stays unmodified: we call its play URLs, read its window properties and set a few of its settings from the setup wizard (JellyCon integration in the spec).
- Logic shared by plugin and service lives in script.module.kodyfin with no Kodi imports, so pytest runs it on the computer.
- Every window the user can see uses our visual system. No Estuary or add-on default look anywhere.
- Light but never abrupt: animate only position, scale and opacity, 160 to 300 ms (Motion in the spec).
- Duplicates are one entry; play the highest resolution unless the user picks another version.
- Only show what is on the server. Recommendation rows are computed once a day by the service and cached, never on Home load.
- English for code, comments, identifiers and source strings (resource.language.en_gb). Spanish lives in resource.language.es_es.
- No secrets or personal data in the repo: server URL, users, tokens, API keys, Trakt credentials. Local dev values go in .env, which git ignores (see .env.example).
- Cached rows, server-resized images, no live blur, rows load only for the visible section.

## Workflow
- Analyse feasibility and agree the plan before writing code for a new part. Work in the spec's build order.
- Check every Jellyfin endpoint against the server's OpenAPI document before using it: add it to tools/check_server.py and run it. Use only documented routes, never the legacy /Users/{userId}/… ones.
- Dev token: python tools/jellyfin_login.py logs in with Quick Connect and fills JELLYFIN_TOKEN in .env. No passwords anywhere.
- Build with python tools/build_repo.py (zips, addons.xml, addons.xml.md5). CI publishes to GitHub Pages.
- Tests: pytest with sanitised API fixtures for prefix stripping, duplicate grouping, the Seguir viendo merge and recommendation scoring.
- Small commits, one add-on per change when possible.

## Testing on the TV
- The dev computer runs Windows without admin rights and has no desktop Kodi. Every test runs on the Google TV Streamer.
- adb comes from Android platform-tools, unzipped in a user folder outside the repo. Connect with wireless debugging (adb pair, then adb connect). It needs the Streamer on Wi-Fi and may need pairing again after a reboot.
- Loop: build, push the changed add-on to the TV, reload the skin, capture the screen with adb exec-out screencap -p, compare it with the matching PNG in docs/mockups, then read kodi.log.
- Kodi keeps its data on the TV under Android/data/org.xbmc.kodi/files/.kodi/ (add-ons in addons/, log in temp/kodi.log). Check that adb can write there before relying on it.
- Before a skin under development becomes active, check that tools/dev.py can switch Kodi back to Estuary.
- Kodi's automatic update stays off on the TV while we target Kodi 21.
- Keep captures and logs out of the repo.
