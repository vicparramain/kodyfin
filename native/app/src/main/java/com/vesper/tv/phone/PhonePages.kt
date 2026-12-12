package com.vesper.tv.phone

import org.json.JSONObject

/**
 * The words of the phone's page, in the TV's language (res/values*'s phone_web_*): PhoneHostAndroid reads them, the
 * tests make their own. [script] holds those the page's script shows as it goes, by name.
 */
data class PhoneWords(
    val lang: String,
    val title: String,
    val pairTitle: String,
    val pairText: String,
    val code: String,
    val pairButton: String,
    val wrongCode: String,
    val closed: String,
    val remote: String,
    val write: String,
    val now: String,
    val send: String,
    val back: String,
    val home: String,
    val playPause: String,
    val rewind: String,
    val forward: String,
    val up: String,
    val down: String,
    val left: String,
    val right: String,
    val ok: String,
    val writeHint: String,
    val writeButton: String,
    val nowNothing: String,
    val photos: String,
    val photosNote: String,
    val game: String,
    val gameNote: String,
    val script: Map<String, String>,
)

/**
 * The phone's two pages, made on the TV: the pairing form (no script) and the app, whose script (assets/phone/app.js)
 * and style (app.css) the server serves itself. Every word is escaped; the script's words go as a JSON block it reads,
 * never runs (the page's policy runs no script of the page itself). Pure, tested.
 */
object PhonePages {
    fun pair(words: PhoneWords, note: String?): String = page(words, words.pairTitle, """
<main class="pair">
  <div class="brand">${mark()}<span>Vesper</span></div>
  <h1>${esc(words.pairTitle)}</h1>
  <p>${esc(words.pairText)}</p>
  ${note?.let { """<p class="note" role="alert">${esc(it)}</p>""" } ?: ""}
  <form method="post" action="/pair" autocomplete="off">
    <label for="code">${esc(words.code)}</label>
    <input id="code" name="code" inputmode="numeric" pattern="[0-9]*" maxlength="6" autocomplete="one-time-code" required>
    <button type="submit">${esc(words.pairButton)}</button>
  </form>
</main>""", script = false)

    /** The app's page; [build] (PhoneHost.build) goes to the script with its words. */
    fun app(words: PhoneWords, build: String = ""): String = page(words, words.title, """
<header>
  <div class="brand">${mark()}<span>Vesper</span></div>
  <div id="status" class="status" role="status" aria-live="polite"></div>
</header>
<main>
  <section id="remote" class="tab" data-tab="remote">
    <div class="pad">
      <button class="arrow up" data-key="up" aria-label="${esc(words.up)}">${svg(CHEVRON, "rotate(-90 12 12)")}</button>
      <button class="arrow left" data-key="left" aria-label="${esc(words.left)}">${svg(CHEVRON, "rotate(180 12 12)")}</button>
      <button class="ok" data-key="ok" aria-label="${esc(words.ok)}">OK</button>
      <button class="arrow right" data-key="right" aria-label="${esc(words.right)}">${svg(CHEVRON)}</button>
      <button class="arrow down" data-key="down" aria-label="${esc(words.down)}">${svg(CHEVRON, "rotate(90 12 12)")}</button>
    </div>
    <div class="row">
      <button class="round" data-key="back" aria-label="${esc(words.back)}">${svg(BACK)}<span>${esc(words.back)}</span></button>
      <button class="round" data-key="home" aria-label="${esc(words.home)}">${svg(HOME)}<span>${esc(words.home)}</span></button>
    </div>
    <div class="row media">
      <button class="round small" data-key="rewind" aria-label="${esc(words.rewind)}">${svg(REWIND)}</button>
      <button class="round" data-key="playpause" aria-label="${esc(words.playPause)}">${svg(PLAY_PAUSE)}</button>
      <button class="round small" data-key="forward" aria-label="${esc(words.forward)}">${svg(FORWARD)}</button>
    </div>
  </section>
  <section id="write" class="tab" data-tab="write" hidden>
    <form id="writeForm" autocomplete="off">
      <textarea id="text" rows="4" maxlength="4000" placeholder="${esc(words.writeHint)}" aria-label="${esc(words.writeHint)}"></textarea>
      <button type="submit" class="wide">${esc(words.writeButton)}</button>
    </form>
    <div id="shared" class="card" hidden></div>
  </section>
  <section id="now" class="tab" data-tab="now" hidden>
    <div id="playing" class="card playing" hidden>
      <div class="kind" id="nowKind"></div>
      <div class="name" id="nowTitle"></div>
      <div class="line" id="nowLine"></div>
      <div class="bar"><i id="nowBar"></i></div>
      <div class="times"><span id="nowAt"></span><span id="nowEnd"></span></div>
      <div class="row media">
        <button class="round small" id="nowBack">${svg(REWIND)}</button>
        <button class="round" id="nowToggle" data-do="toggle" aria-label="${esc(words.playPause)}">${svg(PLAY_PAUSE)}</button>
        <button class="round small" id="nowAhead">${svg(FORWARD)}</button>
      </div>
    </div>
    <p id="nothing" class="quiet">${esc(words.nowNothing)}</p>
  </section>
  <section id="send" class="tab" data-tab="send" hidden>
    <label class="tile">
      <input type="file" id="photoFiles" accept="image/*" multiple>
      ${svg(PHOTO)}<b>${esc(words.photos)}</b><span>${esc(words.photosNote)}</span>
    </label>
    <label class="tile">
      <input type="file" id="gameFile" multiple>
      ${svg(GAME)}<b>${esc(words.game)}</b><span>${esc(words.gameNote)}</span>
    </label>
    <div id="systems" class="card" hidden></div>
    <div id="progress" class="progress" hidden><i id="progressBar"></i></div>
    <p id="sendNote" class="quiet" role="status" aria-live="polite"></p>
  </section>
</main>
<nav>
  <button data-go="remote">${svg(REMOTE)}<span>${esc(words.remote)}</span></button>
  <button data-go="write">${svg(KEYBOARD)}<span>${esc(words.write)}</span></button>
  <button data-go="now">${svg(PLAY)}<span>${esc(words.now)}</span></button>
  <button data-go="send">${svg(SEND)}<span>${esc(words.send)}</span></button>
</nav>
<script type="application/json" id="words">${json(if (build.isEmpty()) words.script else words.script + ("build" to build))}</script>""", script = true)

    private fun page(words: PhoneWords, title: String, body: String, script: Boolean) = """<!doctype html>
<html lang="${esc(words.lang)}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<meta name="color-scheme" content="dark">
<meta name="theme-color" content="#0E0F13">
<meta name="referrer" content="no-referrer">
<title>${esc(title)}</title>
<link rel="stylesheet" href="/app.css">
<link rel="icon" href="/icon.png">
<link rel="apple-touch-icon" href="/icon.png">
</head>
<body>$body
${if (script) """<script src="/app.js"></script>""" else ""}
</body>
</html>
"""

    /** Text safe in HTML, in an element or an attribute. */
    fun esc(text: String): String = buildString(text.length) {
        for (c in text) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(c)
        }
    }

    /** The script's words as JSON that cannot end its block: every less-than sign written as its escape, u003c. */
    fun json(words: Map<String, String>): String = JSONObject(words as Map<*, *>).toString().replace("<", "\\u003c")

    /** Vesper's icon (its launcher's V on Noche), served by the page itself. */
    private fun mark() = """<img class="mark" src="/icon.png" alt="" width="32" height="32">"""

    private fun svg(path: String, transform: String? = null) =
        """<svg viewBox="0 0 24 24" aria-hidden="true"><path d="$path"${transform?.let { " transform=\"$it\"" } ?: ""} fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg>"""

    // Vesper's own icons (ui/look/Icons.kt), as strokes on 24 x 24
    private const val CHEVRON = "M9 6l6 6-6 6"
    private const val BACK = "M9 14L4 9l5-5M4 9h10.5a5.5 5.5 0 0 1 0 11H11"
    private const val HOME = "M3 10.5L12 3l9 7.5V20a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z"
    private const val PLAY_PAUSE = "M5 5v14l8-7zM16 5v14M20 5v14"
    private const val REWIND = "M11 19l-9-7 9-7zM22 19l-9-7 9-7z"
    private const val FORWARD = "M13 19l9-7-9-7zM2 19l9-7-9-7z"
    private const val PLAY = "M7 4.5v15l12-7.5z"
    private const val REMOTE = "M8.5 2h7A2.5 2.5 0 0 1 18 4.5v15a2.5 2.5 0 0 1-2.5 2.5h-7A2.5 2.5 0 0 1 6 19.5v-15A2.5 2.5 0 0 1 8.5 2zM12 7.5a2.5 2.5 0 1 0 0 5a2.5 2.5 0 1 0 0-5zM10 17h4"
    private const val KEYBOARD = "M4.5 5h15A2.5 2.5 0 0 1 22 7.5v9a2.5 2.5 0 0 1-2.5 2.5h-15A2.5 2.5 0 0 1 2 16.5v-9A2.5 2.5 0 0 1 4.5 5zM6 9h.01M10 9h.01M14 9h.01M18 9h.01M6 13h.01M18 13h.01M8 16h8"
    private const val SEND = "M22 2L11 13M22 2l-7 20-4-9-9-4z"
    private const val PHOTO = "M4.5 4h15A2.5 2.5 0 0 1 22 6.5v11a2.5 2.5 0 0 1-2.5 2.5h-15A2.5 2.5 0 0 1 2 17.5v-11A2.5 2.5 0 0 1 4.5 4zM2.5 16l5.5-5.5 4.5 4.5 3-3 6 6M15.5 8.5h.01"
    private const val GAME = "M6 9h4M8 7v4M15 10h.01M18 8h.01M7.5 4h9a5.5 5.5 0 0 1 5.4 6.5l-1 5.4a3 3 0 0 1-5.2 1.4L13.5 15h-3l-2.2 2.3a3 3 0 0 1-5.2-1.4l-1-5.4A5.5 5.5 0 0 1 7.5 4z"
}
