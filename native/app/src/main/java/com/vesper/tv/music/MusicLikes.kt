package com.vesper.tv.music

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.Out
import com.vesper.tv.ui.MusicCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Me gusta on the song that plays (Sonando ahora's thumb; the household's wish of 9 December 2026: "me falta un botón de
 * me gusta en las canciones para añadirlas a mi lista de me gusta"): YouTube Music's own like, which puts a song in the
 * account's «Canciones que te gustan» (the LM list Biblioteca reads) and takes it out again, signed in only. A song's
 * like comes from next's answers ([learn]: a radio's queue, the lyrics' page, or [read] for the song on show where none
 * said it), and [LikeKeeper] keeps it with the household's presses. The log says states and codes, never a song or the
 * account. Its calls are the main thread's.
 */
object MusicLikes {
    /** The songs asked of next in a run, at most: each once. */
    private const val ASKED_KEEP = 500

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** The app's InnerTube, for the presses (MusicHub.tube). */
    @Volatile
    private var tube: InnerTube? = null
    /** The shots' own: what they set stays, and nothing is asked or sent. */
    @Volatile
    private var held = false
    private val keeper = LikeKeeper(scope) { id, liked ->
        if (held) LikeSent.KEPT
        else (tube ?: throw MusicException(0)).like(id, liked).also { sent ->
            // Biblioteca's «Canciones que te gustan» asks again as it next shows, its old rows on show meanwhile
            if (sent == LikeSent.SENT) MusicCache.library?.let { MusicCache.library = 0L to it.second }
        }
    }
    private val asked = HashSet<String>()

    /** Whether a song can be liked here: an account signed in (null until Sonando ahora reads it, as it opens). */
    var account by mutableStateOf<Boolean?>(null)
        private set

    /** One more for each press YouTube Music refused: Sonando ahora says so. */
    val refusals: Int get() = keeper.refusals

    fun liked(id: String): Boolean = keeper.liked(id)

    /** What an answer said of its songs' likes (MusicParse.likes), but where the household pressed since. */
    fun learn(likes: Map<String, Boolean>) {
        if (!held && likes.isNotEmpty()) keeper.learn(likes)
    }

    /** Whether an account is signed in now (the session is kept in memory once read: no wait after the first). */
    suspend fun learnAccount(context: Context) {
        if (held) return
        account = withContext(Dispatchers.IO) { MusicStore.load(context) != null }
    }

    /** OK on the thumb: the song liked, or its like taken back. */
    fun toggle(context: Context, id: String) {
        if (id.startsWith(MusicHub.STATION)) return
        tube = MusicHub.tube(context)
        keeper.toggle(id)
    }

    /**
     * The like of [id] where no answer said it yet (signed in): next's answer for it alone, once a song in a run. The
     * lyrics' own answer says it as they are fetched; one kept from before asks nothing, and this asks in its place.
     */
    suspend fun read(context: Context, id: String) {
        if (held || id.startsWith(MusicHub.STATION) || keeper.known(id) || id in asked) return
        if (withContext(Dispatchers.IO) { MusicStore.load(context) } == null) return
        if (asked.size >= ASKED_KEEP) asked.clear()
        asked += id
        val answer = try {
            MusicHub.tube(context).next(id, null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        learn(MusicParse.likes(answer))
    }

    /** Signed out or in again: another account's likes are not these. */
    fun forget() {
        keeper.forget()
        asked.clear()
        account = null
    }

    /** The shots': signed in or not, the songs [liked]; nothing asked or sent from then on. */
    internal fun preset(signedIn: Boolean, liked: Set<String> = emptySet()) {
        held = true
        keeper.forget()
        account = signedIn
        keeper.learn(liked.associateWith { true })
    }
}

/**
 * Each song's Me gusta as Vesper shows it, and the presses that change it (pure but for its Compose state; tested): what
 * YouTube Music's answers said ([learn]), and the household's presses since, which an answer never undoes (one asked
 * before a press still says the song as it was). A press shows at once ([toggle]) and goes out through [send], one at a
 * time a song and the last wish last: pressed again while the first is on its way, the song ends as the last press left
 * it. One YouTube Music refuses (or never answers) goes back to what the account holds and counts a refusal
 * ([refusals]); one the PC's dry run keeps stays as pressed, unsent, and is no refusal. Its calls are the main thread's.
 */
class LikeKeeper(private val scope: CoroutineScope, private val send: suspend (id: String, liked: Boolean) -> LikeSent) {
    /** What each song's thumb shows. */
    private val shown = mutableStateMapOf<String, Boolean>()
    /** What the account holds as far as Vesper knows: YouTube Music's answers, and the presses it took. */
    private val held = HashMap<String, Boolean>()
    /** The songs pressed in this run. */
    private val pressed = HashSet<String>()
    /** The songs whose press is on its way. */
    private val sending = HashSet<String>()
    /** The songs known, the least recent first: a long radio's answers keep [KEEP] of them. */
    private val order = LinkedHashSet<String>()

    /** One more for each press YouTube Music refused. */
    var refusals by mutableIntStateOf(0)
        private set

    /** Whether [id] shows liked: unknown, it does not, until an answer or a press says so. */
    fun liked(id: String): Boolean = shown[id] == true

    fun known(id: String): Boolean = id in shown

    fun learn(likes: Map<String, Boolean>) {
        for ((id, liked) in likes) {
            if (id in pressed) continue
            held[id] = liked
            shown[id] = liked
            seen(id)
        }
    }

    fun toggle(id: String) {
        val wish = !liked(id)
        shown[id] = wish
        pressed += id
        seen(id)
        // On its way already: that call's loop sends this wish after it
        if (!sending.add(id)) return
        val before = !wish
        scope.launch {
            try {
                while (true) {
                    val want = shown[id] ?: break
                    if (held[id] == want) break
                    val outcome = try {
                        send(id, want)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Out.i(refused(e))
                        null
                    }
                    // Forgotten meanwhile (another account): nothing of it is kept
                    if (id !in shown) break
                    if (outcome == null) {
                        // As the account holds it, else as it showed before the press
                        shown[id] = held[id] ?: before
                        pressed -= id
                        refusals++
                        break
                    }
                    held[id] = want
                    Out.i(when {
                        outcome == LikeSent.KEPT -> "music: like kept by the dry run"
                        want -> "music: liked"
                        else -> "music: like taken back"
                    })
                }
            } finally {
                sending -= id
            }
        }
    }

    /** Every song forgotten (another account); a press on its way ends with the song unknown. */
    fun forget() {
        shown.clear()
        held.clear()
        pressed.clear()
        order.clear()
    }

    /** The log's line for a press that did not go: its code, never the song. */
    private fun refused(e: Exception): String = when {
        e is MusicException && e.code > 0 -> "music: like refused ${e.code}"
        e is MusicException && e.signedOut -> "music: like not sent (signed out)"
        e is MusicException -> "music: like not sent (no answer)"
        else -> "music: like failed (${e.javaClass.simpleName})"
    }

    private fun seen(id: String) {
        order.remove(id)
        order += id
        while (order.size > KEEP) {
            val oldest = order.first()
            if (oldest in sending) break
            order.remove(oldest)
            shown.remove(oldest)
            held.remove(oldest)
            pressed.remove(oldest)
        }
    }

    companion object {
        /** Songs kept: a day's radio and more. */
        const val KEEP = 1000
    }
}
