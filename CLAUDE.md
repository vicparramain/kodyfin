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
- adb comes from Android platform-tools in %LOCALAPPDATA%\Android\platform-tools (no admin rights). With USB debugging on, the Streamer takes adb on port 5555 without pairing (TV_ADB_ADDRESS in .env). Windows Firewall's prompt for adb can be cancelled: only outgoing connections are used.
- Loop with tools/dev.py: push <addon_id> (installs it and reloads the skin), shot <name> (capture to captures/), log, status. Compare captures with the matching PNG in docs/mockups; the TV renders at 1920x1080 like the mockups.
- Kodi keeps its data on the TV under Android/data/org.xbmc.kodi/files/.kodi/ (add-ons in addons/, log in temp/kodi.log). On Android 14 adb can read it and rewrite existing files, but cannot create files there. So dev.py stages add-ons in /sdcard/kodyfin-dev and the dev bridge (tools/devbridge, never published) copies them into place, called through Kodi's JSON-RPC ("Allow remote control via HTTP" on, credentials in .env).
- Kodi must be the app in front: Android freezes it in the background and its JSON-RPC stops answering. python tools/dev.py front brings it back, but ask first if someone may be watching the TV.
- Before a skin under development becomes active, check that tools/dev.py estuary switches Kodi back to Estuary.
- Kodi's automatic update stays off on the TV while we target Kodi 21.
- Keep captures and logs out of the repo.
