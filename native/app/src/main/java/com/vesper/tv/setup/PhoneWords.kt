package com.vesper.tv.setup

import android.content.Context
import com.vesper.tv.R

/**
 * The phone page's words in the TV's language (setup_strings.xml, English and Spanish) and its pages: the form, the done page and
 * the closed one. Vesper's look on the phone: its evening sky and a pane of glass (docs/redesign: Marca, Asistente),
 * written out whole, with no script, no font and no picture to load from anywhere.
 */
data class PhoneWords(
    val lang: String,
    val eyebrow: String,
    val titles: Map<PhoneAsk, String>,
    val intros: Map<PhoneAsk, String>,
    /** Each field's label, by its name. */
    val labels: Map<String, String>,
    /** Each field's example or help, by its name. */
    val hints: Map<String, String>,
    val codeLabel: String,
    val codeHint: String,
    val send: String,
    val privacy: String,
    val doneTitle: String,
    val wrongCode: String,
    val empty: String,
    val tooLong: String,
    val failed: String,
    val closedTitle: String,
    val closedNote: String,
) {
    /** The form for [ask]: [note] over it, the code [prefilled] when the QR code brought it, [kept] values back in. */
    fun formPage(ask: PhoneAsk, note: String? = null, kept: Map<String, String> = emptyMap(), prefilled: String? = null): String {
        val rows = StringBuilder()
        rows.append(field("code", codeLabel, prefilled.orEmpty(), codeHint, "text",
            " inputmode=\"numeric\" pattern=\"[0-9 ]*\" maxlength=\"7\" autocomplete=\"one-time-code\""))
        for (item in ask.fields) {
            val type = when {
                item.name == "password" || item.name == SubsAccount.PASSWORD -> "password"
                item.url -> "url"
                else -> "text"
            }
            val value = if (item.secret) "" else kept[item.name].orEmpty()
            rows.append(field(item.name, labels[item.name].orEmpty(), value, hints[item.name].orEmpty(), type,
                if (item.name == "password") " autocomplete=\"current-password\"" else " autocomplete=\"off\""))
        }
        val body = "<p class=\"eyebrow\">${escape(eyebrow)}</p><h1>${escape(titles[ask].orEmpty())}</h1>" +
            "<p>${escape(intros[ask].orEmpty())}</p>" +
            (note?.let { "<p class=\"note\">${escape(it)}</p>" } ?: "") +
            "<form method=\"post\" action=\"/\">$rows<button type=\"submit\">${escape(send)}</button></form>" +
            "<p class=\"small\">${escape(privacy)}</p>"
        return page(titles[ask].orEmpty(), body)
    }

    /** What the phone sees once the TV took the values. */
    fun donePage(note: String): String =
        page(doneTitle, "<p class=\"eyebrow\">${escape(eyebrow)}</p><h1>${escape(doneTitle)}</h1><p class=\"done\">${escape(note)}</p>")

    /** What the phone sees once the page closed. */
    fun closedPage(): String =
        page(closedTitle, "<p class=\"eyebrow\">${escape(eyebrow)}</p><h1>${escape(closedTitle)}</h1><p>${escape(closedNote)}</p>")

    private fun field(name: String, label: String, value: String, hint: String, type: String, extra: String): String =
        "<label for=\"$name\">${escape(label)}</label><input id=\"$name\" name=\"$name\" type=\"$type\" " +
            "value=\"${escape(value)}\" autocapitalize=\"off\" autocorrect=\"off\" spellcheck=\"false\"$extra" +
            (if (hint.isNotEmpty()) " placeholder=\"${escape(hint)}\"" else "") + ">"

    private fun page(title: String, body: String): String = """<!doctype html>
<html lang="$lang"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="color-scheme" content="dark">
<meta name="robots" content="noindex">
<title>${escape(title)}</title>
<style>
html{background:#080B1E}
body{margin:0;min-height:100vh;color:#F4F5F7;font:17px/1.45 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;
background:radial-gradient(120% 50% at 50% 105%,rgba(255,196,120,.30),rgba(255,196,120,0) 70%),
linear-gradient(180deg,#080B1E 0%,#16163A 42%,#33275A 72%,#6E4470 90%,#B87258 100%) fixed}
main{max-width:480px;margin:0 auto;padding:28px 16px 40px}
.mark{margin:0 0 18px 4px;font:32px/1 "Iowan Old Style",Georgia,serif;letter-spacing:.01em}
.mark span{color:#FFE3B0;font-size:18px;vertical-align:super;margin-left:4px}
.card{padding:24px 20px 22px;border-radius:24px;background:rgba(18,20,26,.62);border:1px solid rgba(255,255,255,.12);
box-shadow:inset 0 1px 0 rgba(255,255,255,.22)}
.eyebrow{margin:0;font-size:12px;font-weight:650;letter-spacing:.12em;text-transform:uppercase;color:#A3A7B0}
h1{margin:8px 0 8px;font-size:26px;line-height:1.2;font-weight:700;letter-spacing:-.01em}
p{margin:0 0 16px;color:#C9CCD3}
label{display:block;margin:16px 0 7px;font-weight:600;font-size:15px}
input{box-sizing:border-box;width:100%;padding:14px 16px;border:1px solid rgba(255,255,255,.16);border-radius:14px;
background:rgba(10,11,14,.66);color:#F4F5F7;font:16px ui-monospace,"SF Mono",Menlo,monospace}
input::placeholder{color:#8A8F99}
input:focus{outline:none;border-color:#F4F5F7}
button{width:100%;margin-top:24px;padding:16px;border:0;border-radius:999px;background:#F4F5F7;color:#0A0B0E;
font:600 17px system-ui,-apple-system,sans-serif}
.note{padding:12px 14px;border-radius:14px;background:rgba(255,138,112,.14);border:1px solid rgba(255,138,112,.4);color:#F4F5F7}
.done{padding:14px 16px;border-radius:14px;background:rgba(94,230,184,.12);border:1px solid rgba(94,230,184,.45);color:#F4F5F7}
.small{margin:18px 0 0;font-size:13px;color:#A3A7B0}
</style></head>
<body><main><p class="mark">Vesper<span>&#10022;</span></p><div class="card">$body</div></main></body></html>
"""

    companion object {
        fun escape(text: String): String = buildString(text.length) {
            for (c in text) when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }

        /** The words in the TV's language. */
        fun of(context: Context): PhoneWords {
            fun s(id: Int) = context.getString(id)
            return PhoneWords(
                lang = context.resources.configuration.locales[0]?.language ?: "es",
                eyebrow = s(R.string.setup_phone_eyebrow),
                titles = mapOf(PhoneAsk.ADDRESS to s(R.string.setup_phone_address_title),
                    PhoneAsk.ACCOUNT to s(R.string.setup_phone_account_title), PhoneAsk.KEYS to s(R.string.setup_phone_keys_title)),
                intros = mapOf(PhoneAsk.ADDRESS to s(R.string.setup_phone_address_intro),
                    PhoneAsk.ACCOUNT to s(R.string.setup_phone_account_intro), PhoneAsk.KEYS to s(R.string.setup_phone_keys_intro)),
                labels = mapOf("address" to s(R.string.setup_phone_address_label), "user" to s(R.string.setup_user),
                    "password" to s(R.string.setup_password), "tmdb" to s(R.string.setup_key_tmdb_label),
                    "gemini" to s(R.string.setup_key_gemini_label), "trakt" to s(R.string.setup_key_trakt_label),
                    "opensubtitles" to s(R.string.setup_key_opensubtitles_label),
                    SubsAccount.USER to s(R.string.setup_opensubtitles_user),
                    SubsAccount.PASSWORD to s(R.string.setup_opensubtitles_password)),
                hints = mapOf("address" to s(R.string.setup_address_hint), "tmdb" to s(R.string.setup_key_optional),
                    "gemini" to s(R.string.setup_key_optional), "trakt" to s(R.string.setup_key_optional),
                    "opensubtitles" to s(R.string.setup_key_optional), SubsAccount.USER to s(R.string.setup_opensubtitles_user_hint),
                    SubsAccount.PASSWORD to s(R.string.setup_key_optional)),
                codeLabel = s(R.string.setup_phone_code_label),
                codeHint = s(R.string.setup_phone_code_hint),
                send = s(R.string.setup_phone_send),
                privacy = s(R.string.setup_phone_privacy),
                doneTitle = s(R.string.setup_phone_done_title),
                wrongCode = s(R.string.setup_phone_wrong_code),
                empty = s(R.string.setup_phone_empty),
                tooLong = s(R.string.setup_phone_too_long),
                failed = s(R.string.setup_phone_failed),
                closedTitle = s(R.string.setup_phone_closed_title),
                closedNote = s(R.string.setup_phone_closed_note),
            )
        }
    }
}
