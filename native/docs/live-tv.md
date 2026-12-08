# Live TV and free services in Vesper: the risk check and the notes

The rule, from the user: **play inside Vesper whenever the broadcaster's own stream is open** (free,
no DRM, no token or terms circumvented). Otherwise open the official app, on the title or channel
when its deep links allow. No DRM channel is ever extracted.

Kodi's Kodyfin dropped Pluto TV and Samsung TV Plus on 2 December 2026, for three reasons:

- With inputstream.adaptive the picture went black after the refresh-rate switch (MediaCodec reopened
  during the display reset).
- Kodi's own HLS stalled.
- The home network's DNS answers 127.0.0.1 for i.mjh.nz, Samsung TV Plus's data mirror.

## 1. The risk check: Pluto TV in Media3 (built, not run yet)

`python native/tools/tvspike.py live --yes [--channel NAME] [--seconds 120] [--refresh surface|mode|off]`

1. The app boots an anonymous Pluto session as Kodyfin's old `livetv.py` did (git 14a29e9b), with the
   same web-player parameters and the user agent `vesper` (Pluto refuses one naming Kodi).
2. It lists the channels and plays one's stitched HLS (`…/stitch/hls/channel/<id>/master.m3u8?jwt=…`)
   in Media3's HLS player.
3. The token never reaches a log. Neither does boot's answer, which names the network's city.

The report says:

- the time to boot and list, and to the first frame;
- the **EXT-X-DISCONTINUITY sequence numbers that entered the live window** while it played: the
  stitched ad breaks that went by;
- stalls and their total time, errors by code name;
- with the default `surface` strategy, the frame rate set on the surface once the format is known, so
  the **refresh switch happens mid-playback**, Kodi's failure case. For each display-mode change, it
  counts the frames rendered in the 3 s after it. A black picture shows up as zero.

Media3 keeps the SurfaceView's surface and the decoder across a display mode change, unlike Kodi's
reopen. The user confirms on screen.

## 2. Samsung TV Plus without the blocked mirror (notes only)

- Samsung publishes no open API for the TV Plus line-up.
- The data Kodyfin used (`i.mjh.nz/SamsungTVPlus/.channels.json.gz` and its XMLTV) is Matt Huisman's
  community mirror.
- Streams go through his `jmp2.uk/<slug>` redirect to Samsung's partners' HLS. Thirteen Widevine
  channels are left out.

A native app has two ways round the household's DNS, neither touching the TV's settings:

- **DNS over HTTPS inside Vesper.** OkHttp's `okhttp-dnsoverhttps` resolves `i.mjh.nz` through
  Cloudflare or Google for Vesper's own requests only. Kodi could not do this.
- **The same files on GitHub.** `raw.githubusercontent.com/matthuisman/i.mjh.nz/master/SamsungTVPlus/.channels.json.gz`
  answered 200 on 7 December 2026. GitHub resolves at home (Juegos' covers come from it), but it is
  still the community mirror.

Samsung's own apps and web player use private endpoints, undocumented and liable to change without
notice. Reverse-engineering them is not recommended.

**Built (8 December 2026).** Vesper reads the mirror's Spanish line-up and guide from GitHub and offers only
the free channels picked by hand (`LiveCatalog.SAMSUNG`), never one the mirror marks with a licence URL
(Widevine). Their streams still go through `jmp2.uk`: before offering them, the keeper resolves that host,
and where the household's DNS answers nothing, or a loopback or private address, Samsung's channels are
quietly left out (`Samsung.reachable`). Samsung's own guide in the mirror runs only 8 to 11 hours ahead, so
it is read again whenever what is kept of it ends within three hours.

## 3. Spanish TDT channels: in Vesper or in their app

The table comes from TDTChannels' public list (`tdtchannels.com/lists/tv.json`, updated 6 December
2026), which carries only broadcasters' own stream URLs. It was checked against each host. "Geo"
means the broadcaster limits the stream to Spain or Catalonia; the household is in Spain.

| Channel(s) | Official open stream | In Vesper? |
|---|---|---|
| RTVE: La 1, La 2, 24h | `rtvelivestream.rtve.es` / `ztnr.rtve.es` HLS | **Yes** |
| RTVE: Clan, Teledeporte | same hosts, geo Spain | **Yes** (rights-limited events may be blocked: RTVE Play app then) |
| À Punt | Brightcove (`fastly.live.brightcove.com`) | **Yes** |
| 3Cat: TV3, 3CatInfo, Exclusius… | `directes-tv-cat/-es.3catdirectes.cat`, geo Catalonia/Spain | **Yes** |
| Canal Sur, Canal Sur 2 | Canal Sur's providers (`interactvty.pro`, Flumotion) | **Yes** |
| ETB 1, ETB 2 | `cdn1.etbon.eus` | **Yes** |
| TVG, TVG 2 | CRTVG's Flumotion streams | **Yes** |
| TRECE | `play.cdn.enetres.net` | **Yes** |
| Telemadrid, La Otra | web player only (`tlmad.es`), no open stream listed | Official app or web: check the player for an open HLS before deciding |
| Aragón TV | web only (`aragonplay.es`) | Official app or web |
| **La Séptima** (SIETE, on air since 5 November 2026) | a **YouTube live** on its channel `UCOCGPFW1UqPP9zdol7vEK1A`, embedded on `laseptima.com/la-septima-tv-directo/`; the page's static HTML holds no HLS (its player is added by script; the page loads a Vimeo embed plugin, worth a look in a browser) | **In Vesper, from the live's HLS** (8 December 2026, spike.md's En directo): the channel's `/live` page names the live video, NewPipe Extractor gives its HLS, and the channel player plays it as any channel; YouTube's app at the live page only where that fails. (First plan: the YouTube app at the live; YouTube's embedded IFrame player caps quality on a TV and handles the remote poorly.) |
| Mediaset: Telecinco, Cuatro, FDF, Energy, Divinity, Boing | none: TDTChannels lists only the web pages (external, geo), and Mediaset describes its streaming as protected end to end by DRM | **Official app** (Mediaset Infinity) |
| Atresmedia: Antena 3, laSexta, Neox, Nova, Mega, Atreseries | none: not even listed by TDTChannels; no open stream found | **Official app** (atresplayer, `com.antena3.atresplayer.tv`) |
| DMAX, DKISS, Ten, Veo7, BeMad | none listed | Their apps, if any |

### Deep links into a live channel (to read on the TV)

The installed APKs hold the answer, and only the TV has them. `python native/tools/tvspike.py apks`
reads them, read only: it pulls each installed Atresplayer, Mediaset, YouTube, Netflix, RTVE, À Punt,
3Cat or EITB APK and dumps its manifest's intent filters with aapt2. The same by hand:

```sh
adb -s $TV shell "pm list packages | grep -i -E 'atres|mitele|mediaset'"
adb -s $TV shell pm path com.antena3.atresplayer.tv
adb -s $TV pull <path from above> atresplayer.apk
aapt2 dump xmltree --file AndroidManifest.xml atresplayer.apk
```

Whether OK can land on the channel playing, or only on the app's live section, depends on those
filters: a VIEW filter for `https://www.atresplayer.com/directos/antena3/` or a scheme of its own. Not
known yet. A filter that exists can then be tried with `adb shell am start -a android.intent.action.VIEW
-d '<link>' -p <package>`, with the user's OK, as it opens the app on the TV.

## 4. A public Spanish TV guide (XMLTV)

| Guide | Covers | Size | Updates |
|---|---|---|---|
| TDTChannels, `https://www.tdtchannels.com/epg/TV.xml.gz` | 189 channels, about 4 days; RTVE, Mediaset, À Punt, Telemadrid, TV3, Canal Sur, ETB, TVG, La Séptima (`LaSeptima.TV`)… **not Atresmedia** | 650 KB gzipped | daily (Last-Modified 7 Dec 2026, 20:00 UTC) |
| dobleM, `https://raw.githubusercontent.com/davidmuma/EPG_dobleM/master/guiatv.xml.gz` | 627 channels, **Atresmedia included** (Antena 3, laSexta, Neox, Nova, Mega, Atreseries), RTVE, Mediaset, regionals; a week ahead | 8 MB gzipped (about 95 MB of XML) | daily commits (last 7 Dec 2026, 19:53 UTC) |

What Vesper does (`live/LiveKeeper.kt`, `live/Xmltv.kt`, 8 December 2026):

- TDTChannels' guide for the broadcasters and most apps' channels; dobleM's for Atresmedia's alone, and
  only while atresplayer is on the TV; Samsung's and Pluto's own for theirs (Pluto's timelines, ten
  channels a request, with the anonymous session).
- Each guide is read once a day as a stream, gunzipped on the way, keeping only the offered channels'
  programmes from an hour ago to a day and a half ahead: never a whole file in memory, never at Inicio's
  load, never while something plays or a key was just pressed. dobleM's file lists its channels in blocks,
  so the read stops once Atresmedia's have passed, about a third of the file in.
- 3Cat's `directes-tv-es` streams answer 403 outside Spain (the PC's checks went out in the UK): the
  catalog takes them first, and the `-int` stream where TDTChannels lists one.

## 5. Free on-demand services in Vesper's rows

TMDb's own classification comes from sampling titles' ES `watch/providers` on 7 December 2026.
TMDb's `discover` filters provider and monetization independently, so its counts cannot tell this.

| Service | Plays inside Vesper? | Else: its app | TMDb ES lists it as | Account |
|---|---|---|---|---|
| **RTVE Play** | Partly. Many programmes play from RTVE's own clear HLS/MP4, but through its web player's undocumented API; films and fiction are often DRM | RTVE Play app | `rtve` (541), **free** | none (optional for a list) |
| **Pluto TV** on demand | **Yes**: the same anonymous session and stitched HLS as live, no DRM | | `Pluto TV` (300), **ads** | none |
| **Rakuten TV** free section | No (Widevine) | Rakuten TV app | `Rakuten TV` (35): its free titles under **ads** (films also rent and buy) | a free Rakuten account, to confirm |
| **Plex** free films and series | No (DRM on most free titles) | Plex app | `Plex` (538), **ads** | a free Plex account |
| **Atresplayer** free tier | No (protected) | atresplayer | `Atres Player` (62): series' free episodes under **ads**, films and the rest **flatrate** (premium) | a free atresplayer account for most on-demand |
| **Mediaset Infinity** free tier | No (DRM end to end) | Mediaset Infinity | **not listed by TMDb in ES**: Vesper's rows cannot find its titles | a free account for part of it |
| **3Cat** | Partly: much is clear HLS from its own platform (geo Spain/Catalonia), some is protected | 3Cat app | `3Cat` (2237), **free** | optional |
| **Regional public channels** | À Punt (Brightcove, mostly open), CRTVG, EITB, Canal Sur Más, Telemadrid: their own players, item by item | their apps | only `AGalega` (2676, CRTVG): **ads/free**. À Punt, Telemadrid, Canal Sur and EITB are not listed | none |

What this means for the rows:

- **TMDb finds what each service has.** rtve and 3Cat are listed as free; Pluto, Plex, Rakuten,
  Atresplayer's free tier and AGalega as ads. So Vesper can treat the user's free services as Kodyfin
  treats the paid ones (Mis servicios), with one extra monetization type each.
- **What plays where.**
  - Only Pluto TV, and the open part of RTVE Play and 3Cat, play inside Vesper.
  - The open part of RTVE Play and 3Cat goes through their web players' undocumented APIs: allowed by
    no published terms. The conservative choice is their apps until each broadcaster's terms are read.
  - Everything else opens the service's app, on the title when its deep links allow. `tvspike.py apks`
    reads them for the apps installed on the TV.
- **Accounts.** The user signs up where an account is needed: Rakuten (to confirm), Plex, Atresplayer
  and Mediaset Infinity.

## Sources

- TDTChannels' public lists and guide: https://www.tdtchannels.com/lists/tv.json,
  https://www.tdtchannels.com/epg/TV.xml.gz (fetched 7 December 2026, read only).
- dobleM's guide: https://github.com/davidmuma/EPG_dobleM
- Matt Huisman's Samsung TV Plus helper (its data URLs): https://github.com/matthuisman/samsung-tvplus-for-channels
- Mediaset España's streaming platform (end-to-end DRM): https://agiletv.com/building-a-flexible-ott-platform-for-mediaset-espana/
- La Séptima's live page: https://laseptima.com/la-septima-tv-directo/
- TMDb's watch providers (ES), read with the household's TMDb key, nothing written.
- Kodyfin's `livetv.py` (git 14a29e9b, removed in 66b5bff9) and its check in `tools/check_server.py` (cb998dd7).
