package com.vesper.tv.music

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.Out
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Normalizer

/**
 * The signed-in account's name, as YouTube Music's account menu says it (account/account_menu, a read), kept with the
 * session in [MusicStore] (sealed by the device's keystore) and never logged: Música's lines leave it out ([AccountWords]),
 * as on the household's TV it only repeated the account's own name under every row and list ("Vuelve a escucharlo" and
 * "<lista> · <nombre> · 29 canciones", the user, 9 December 2026). [current] is Compose state: the lines read it as they
 * draw, so they change once it is known.
 */
object AccountName {
    var current by mutableStateOf<String?>(null)
        private set

    @Volatile
    private var askedAt = 0L

    /** The name, from the session kept or once asked of YouTube Music (signed in; again at most every 10 minutes). */
    suspend fun learn(context: Context) {
        val account = withContext(Dispatchers.IO) { MusicStore.load(context) }
        if (account == null) {
            withContext(Dispatchers.Main) { current = null }
            return
        }
        account.name?.let { name ->
            withContext(Dispatchers.Main) { current = name }
            return
        }
        val now = System.currentTimeMillis()
        if (now - askedAt < ASK_AGAIN_MS) return
        askedAt = now
        val name = try {
            MusicParse.accountName(MusicHub.tube(context).accountMenu())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Out.i("music: the account's name not read (${e.javaClass.simpleName})")
            null
        } ?: return
        withContext(Dispatchers.IO) {
            // The session as it is now (a sign-out meanwhile keeps it out)
            MusicStore.load(context)?.takeIf { it.cookie == account.cookie }?.let { MusicStore.save(context, it.copy(name = name)) }
        }
        withContext(Dispatchers.Main) { current = name }
    }

    /** Signed out: no name. */
    fun forget() {
        current = null
        askedAt = 0L
    }

    /** The shots' and the tests' name: no request. */
    internal fun preset(name: String?) {
        current = name
    }

    private const val ASK_AGAIN_MS = 10 * 60_000L
}

/**
 * What YouTube Music writes, without the signed-in account's own name (pure, tested with invented names): a part that is
 * only the name goes ("Ana Ejemplo • 29 canciones" is "29 canciones"), one made for the account says it as Vesper speaks
 * ("Creado para Ana Ejemplo" is "Creado para ti"), and any other part that names it goes. A name of one word is taken
 * out only where it is a part on its own. Matched without case or accents (a row's strapline comes in capitals).
 */
object AccountWords {
    private val SEPARATORS = listOf(" • ", " · ")
    /** What a part made for someone becomes: YouTube Music's Spanish, and its English for an untranslated string. */
    private val FOR_YOU = listOf("para" to "ti", "for" to "you")

    fun line(text: String, name: String?): String {
        val who = name?.let(::plain)?.trim()?.takeIf { it.isNotEmpty() } ?: return text
        val separator = SEPARATORS.firstOrNull { it in text }
        val parts = if (separator == null) listOf(text) else text.split(separator)
        val wholeWords = who.contains(' ')
        val kept = parts.mapNotNull { part ->
            val bare = plain(part).trim()
            when {
                bare == who -> null
                !wholeWords || !Regex("(^|[^\\p{L}\\p{N}])" + Regex.escape(who) + "($|[^\\p{L}\\p{N}])").containsMatchIn(bare) -> part
                else -> madeFor(part, who)
            }
        }
        return kept.joinToString(separator ?: "")
    }

    /** A row's strapline (YouTube Music's line over a row's name), or null where it is only the account's name. */
    fun note(text: String?, name: String?): String? = text?.let { line(it, name) }?.trim()?.takeIf { it.isNotEmpty() }

    /** "Creado para <name>" as "Creado para ti"; null for any other part that names the account. */
    private fun madeFor(part: String, who: String): String? {
        val trimmed = part.trim()
        val bare = plain(trimmed)
        // The original's letters line up with the plain ones (precomposed accents): else the part simply goes
        if (bare.length != trimmed.length) return null
        return FOR_YOU.firstNotNullOfOrNull { (before, you) ->
            if (!bare.endsWith(" $before $who") && bare != "$before $who") return@firstNotNullOfOrNull null
            trimmed.dropLast(who.length).trimEnd() + " " + you
        }
    }

    /** Lower case without accents: "VÍCTOR" and "víctor" are one name. */
    private fun plain(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
}
