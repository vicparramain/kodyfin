package com.vesper.tv.sonos

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import com.vesper.tv.Out
import com.vesper.tv.Quiet
import com.vesper.tv.dev.DryRun
import com.vesper.tv.player.PlayReport
import com.vesper.tv.player.ReportKind
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** Whether Vesper knows a soundbar: none looked for yet, none answered a search, or one found (and kept). */
enum class Presence { UNKNOWN, NONE, FOUND }

/** A flip the speaker did not take: which switch, and whether the PC's dry run kept it rather than the speaker. */
data class Refusal(val eq: Eq, val dryRun: Boolean)

/**
 * What the soundbar shows, for Ajustes › Sonido, the player's panel and the quick panel's row (Soundbar's state).
 *
 * @property presence whether a speaker is known: once found it stays known, so its rows never vanish under the focus.
 * @property looking a search is under way.
 * @property answers the speaker known answered its last request (true from the start for one kept, as Kodyfin's rows).
 * @property model the speaker's model as it names itself ("Sonos Arc"), for the screen alone: never logged.
 * @property night Modo noche, null while never read; [speech] Mejora de diálogos. A flip shows at once.
 * @property nightAuto Modo noche automático and [speechAuto] Mejora de diálogos automática (Ajustes' switches, off).
 * @property from the hour the night's hours start, until 7:00.
 * @property nightNow the night's hours hold now: with an automatic switch on, a play starting now turns it on.
 * @property turnedOn what Vesper turned on itself for a play in the night's hours, put back a minute after it ends.
 * @property pending the switches on their way to the speaker.
 * @property refused the last flip the speaker did not take (its row says so until the next flip).
 */
data class SoundbarState(
    val presence: Presence = Presence.UNKNOWN,
    val looking: Boolean = false,
    val answers: Boolean = false,
    val model: String = "",
    val night: Boolean? = null,
    val speech: Boolean? = null,
    val nightAuto: Boolean = false,
    val speechAuto: Boolean = false,
    val from: Int = SoundbarHours.DEFAULT,
    val nightNow: Boolean = false,
    val turnedOn: Set<Eq> = emptySet(),
    val pending: Set<Eq> = emptySet(),
    val refused: Refusal? = null,
) {
    val known get() = presence == Presence.FOUND

    fun value(eq: Eq): Boolean? = if (eq == Eq.NIGHT) night else speech

    fun auto(eq: Eq): Boolean = if (eq == Eq.NIGHT) nightAuto else speechAuto

    /** Whether [eq]'s automatic switch acts on a play starting now: on, and the night's hours hold. */
    fun scheduled(eq: Eq): Boolean = auto(eq) && nightNow

    internal fun with(eq: Eq, on: Boolean?) = if (eq == Eq.NIGHT) copy(night = on) else copy(speech = on)

    internal fun withAuto(eq: Eq, on: Boolean) = if (eq == Eq.NIGHT) copy(nightAuto = on) else copy(speechAuto = on)
}

/** Where the soundbar keeps what it knows: the speaker, the switches' last values, the automatic switches and their memory. */
interface SoundbarStore {
    fun load(): JSONObject?

    fun save(json: JSONObject)

    /** The device's file in the app's own files, written whole through a temporary one. */
    class OnDisk(private val file: File) : SoundbarStore {
        override fun load(): JSONObject? = runCatching { JSONObject(file.readText()) }.getOrNull()

        override fun save(json: JSONObject) {
            val temporary = File(file.parentFile, file.name + ".new")
            temporary.writeText(json.toString())
            if (!temporary.renameTo(file)) throw IOException("not renamed")
        }
    }

    /** The tests' store. */
    class InMemory(var json: JSONObject? = null) : SoundbarStore {
        override fun load() = json?.let { JSONObject(it.toString()) }

        override fun save(json: JSONObject) {
            this.json = JSONObject(json.toString())
        }
    }
}

/**
 * The household's Sonos soundbar in Vesper (Kodyfin's kodyfin.sonos and service.kodyfin's sonosservice.py; Kodyfin's spec:
 * Player additions, the soundbar; the household's wish of 2 December 2026, brought to Vesper on 9 December): Modo noche
 * and Mejora de diálogos, switched from Ajustes › Sonido and the player's Audio y subtítulos, and by the night's hours.
 * One for the process (VesperApp.soundbar).
 *
 * - The speaker: [START_MS] after Vesper starts ([keep], MainActivity's keeper), the speaker kept is read again; with none,
 *   or one that stops answering, a search (Ssdp, then each player's description), again every [SEARCH_AGAIN_MS] while none
 *   answers. Ajustes' first row searches at once ([lookNow]). Ajustes and the player's panel read both values as they open
 *   ([refresh]); nothing else is asked of the speaker while nothing plays.
 * - A flip ([flip], [set]): the switch moves at once, the speaker follows in turn; one that does not take it shows its own
 *   value again, and the row says so ([SoundbarState.refused]). A read meanwhile leaves a switch on its way alone.
 * - The night's hours (Nights.kt's [Auto], one for each switch): a play of a Jellyfin title starting in them turns on the
 *   switches whose automatic switch is on ([heard]: the playback reports' Start and Stopped), and Vesper puts them back a
 *   minute after it ends, or at once as Vesper leaves the front ([left]). One the household turned off in Sonos's app
 *   meanwhile stays off until 7:00, whether the next play or the put back finds it so (the household's choices of 9
 *   December 2026). Modo noche automático is Kodyfin's; Mejora de diálogos automática is new here, off too.
 *
 * One request at a time, in the order asked ([turn]), each through the Guard, which the PC's dry run answers for SetEQ
 * unsent (dev/DryRun.kt): what the night or a flip would set is logged, and the speaker's own value shown again. The log
 * says "a speaker", states and counts alone: never its address, name, room, model or id.
 *
 * For the quick panel's "Barra de sonido" row: [state] (a [StateFlow] of [SoundbarState]: none found or found, each
 * switch on or off, whether the night's hours hold now), [set] and [flip] for the switches, [refresh] as the panel opens.
 */
class Soundbar internal constructor(
    private val client: SonosClient,
    private val searcher: SsdpSearch,
    private val store: SoundbarStore,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** The wall clock (epoch ms), for the night's hours. */
    private val wall: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** The device's uptime, for the put back's minute. */
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val quiet: suspend () -> Unit = { Quiet.await() },
) {
    /** Every request to the speaker, and the memory around it, one at a time in the order asked (Mutex is fair). */
    private val turn = Mutex()

    @Volatile
    private var speaker: Speaker? = null
    private val autos: Map<Eq, Auto>

    /** The flips on their way to the speaker, by switch: a read leaves those alone. */
    private val flips = HashMap<Eq, Int>()
    private val shown: MutableStateFlow<SoundbarState>
    val state: StateFlow<SoundbarState>

    /** The reports' Start and Stopped, taken in order. */
    private val events = Channel<ReportKind>(Channel.UNLIMITED)

    /** A speaker stopped answering: the keeper searches at once. */
    private val nudges = Channel<Unit>(Channel.CONFLATED)

    /** The put back's turn ([schedule]), while what the night turned on waits for it. */
    private var back: Job? = null

    /** What the device's clock is moved by for the schedule (DevProvider's "sonos hour=23", a check on the TV). */
    @Volatile
    private var shift = 0L

    /** When the speaker last answered (uptime). */
    @Volatile
    private var answeredAt: Long? = null

    /** The shots' soundbar ([standIn]): nothing asked of any speaker. */
    @Volatile
    private var still = false
    private var leftover = true

    /** The switches the night "turned on" in the PC's dry run, which kept the SetEQ: found off, they are no household's. */
    private val dryKept = HashSet<Eq>()

    init {
        val kept = runCatching { store.load() }.getOrNull()?.takeIf { it.optInt("version") == VERSION }
        speaker = kept?.optJSONObject("speaker")?.let { json ->
            val address = json.optString("address")
            val udn = json.optString("udn")
            if (Lan.privateBytes(address) != null && udn.isNotEmpty()) Speaker(address, udn, json.optString("model")) else null
        }
        autos = Eq.entries.associateWith { Auto.of(kept?.optJSONObject(it.key)) }
        val from = SoundbarHours.valid(kept?.optInt("from", SoundbarHours.DEFAULT) ?: SoundbarHours.DEFAULT)
        fun entry(eq: Eq) = kept?.optJSONObject(eq.key)
        fun last(eq: Eq) = entry(eq)?.takeIf { it.has("value") }?.optBoolean("value")
        shown = MutableStateFlow(SoundbarState(
            presence = if (speaker != null) Presence.FOUND else Presence.UNKNOWN,
            // Its rows show from the start; the first look checks (Kodyfin's)
            answers = speaker != null,
            model = speaker?.model.orEmpty(),
            night = last(Eq.NIGHT),
            speech = last(Eq.SPEECH),
            nightAuto = entry(Eq.NIGHT)?.optBoolean("automatic") == true,
            speechAuto = entry(Eq.SPEECH)?.optBoolean("automatic") == true,
            from = from,
            nightNow = SoundbarHours(from, zone()).hold(wall()),
            turnedOn = autos.filterValues { it.auto }.keys,
        ))
        state = shown.asStateFlow()
        scope.launch { for (kind in events) handle(kind) }
    }

    // ----- what the rest of Vesper asks ---------------------------------------------------------------------------------

    /**
     * What a play's reports say (VesperApp.reports: Jellyfin's titles alone, a film or an episode played from its page;
     * never live TV, a trailer, YouTube or a game, as Kodyfin acted only on films and episodes). Called on the player's
     * thread as each report is taken: it only queues.
     */
    fun heard(report: PlayReport) {
        if (report.kind != ReportKind.PROGRESS) events.trySend(report.kind)
    }

    /** Both values read again (Ajustes › Sonido and the player's panel as they open); false when the speaker does not answer. */
    suspend fun refresh(): Boolean {
        if (still) return true
        val known = speaker ?: return false
        return withContext(io) { turn.withLock { readBoth(known) } }
    }

    /** [eq] flipped from a key: the switch moves at once, the speaker follows on the soundbar's own turn. */
    fun flip(eq: Eq) {
        val on = state.value.value(eq) != true
        val flip = begin(eq, on) ?: return
        scope.launch { finish(flip) }
    }

    /** [eq] set [on] by the household: shown at once; true once the speaker took it. */
    suspend fun set(eq: Eq, on: Boolean): Boolean {
        val flip = begin(eq, on) ?: return false
        return withContext(io) { finish(flip) }
    }

    /** A search now, at the household's asking (Ajustes' first row). */
    fun lookNow() {
        if (still || state.value.looking) return
        scope.launch { look() }
    }

    /** Modo noche automático or Mejora de diálogos automática (Ajustes › Sonido). */
    fun setAuto(eq: Eq, on: Boolean) {
        shown.update { it.withAuto(eq, on) }
        Out.i("soundbar: ${eq.type} by the night's hours ${onOff(on)}")
        scope.launch { turn.withLock { save() } }
    }

    /** The hour the night's hours start (22, 23, 0 or 1), until 7:00. */
    fun setFrom(hour: Int) {
        val from = SoundbarHours.valid(hour)
        shown.update { it.copy(from = from, nightNow = SoundbarHours(from, zone()).hold(now())) }
        scope.launch { turn.withLock { save() } }
    }

    /**
     * The soundbar's turn while Vesper is started (MainActivity): what the night turned on before Vesper last ended is put
     * back a minute on (Kodyfin's), the night's hours kept in [SoundbarState.nightNow], and [START_MS] on the speaker kept
     * read again, else a search (unless one answered in the last [SEARCH_AGAIN_MS]); while none answers, another every
     * [SEARCH_AGAIN_MS] once nobody presses a key and nothing plays, and at once when a speaker stops answering.
     */
    suspend fun keep() {
        if (still) return
        withContext(io) { keepOn() }
    }

    /**
     * Vesper leaves the front (MainActivity's onStop: the TV sleeps, another app comes in front, the screensaver starts):
     * what the night turned on goes at once, not a minute on, so Sonos does not keep it for the TV's other apps (the
     * household's choice of 9 December 2026). One the speaker does not take is tried again later, as any put back.
     */
    fun left() {
        if (still) return
        scope.launch {
            turn.withLock {
                if (autos.values.none { it.auto }) return@withLock
                back?.cancel()
                val known = speaker
                for (eq in Eq.entries) {
                    val auto = autos.getValue(eq)
                    if (!auto.auto) continue
                    if (known == null) auto.putBack() else putBack(known, eq)
                }
                if (autos.values.any { it.auto && it.backAt != null }) schedule()
                save()
            }
        }
    }

    private suspend fun keepOn() {
        coroutineScope {
            launch { keepHours() }
            if (leftover) {
                leftover = false
                turn.withLock {
                    if (autos.values.any { it.auto }) {
                        autos.values.forEach { it.stopped(clock()) }
                        schedule()
                    }
                }
            }
            pause(START_MS)
            if (!recently()) look()
            while (true) {
                val answering = state.value.known && state.value.answers
                val nudged = if (answering) {
                    nudges.receive()
                    true
                } else {
                    withTimeoutOrNull(SEARCH_AGAIN_MS) { nudges.receive() } != null
                }
                if (!nudged) quiet()
                look()
            }
        }
    }

    /**
     * DevProvider's "sonos" (spike.md: Sonos, the TV's checks): "look" searches now, "read" reads both values, "hour=23"
     * moves the schedule's clock to that hour (in memory, until "hour=off", which also lets go what a switch turned off
     * at night held). The answer: [status].
     */
    fun call(arg: String): Bundle {
        when {
            arg == "look" -> lookNow()
            arg == "read" -> scope.launch { refresh() }
            arg.startsWith("hour=") -> moveClock(arg.removePrefix("hour=").toIntOrNull())
        }
        return Bundle().apply { putString("sonos", status().toString()) }
    }

    /** What the soundbar knows, as states and counts alone: never the speaker's address, name, model or id. */
    fun status(): JSONObject {
        val now = state.value
        return JSONObject()
            .put("speaker", now.presence.name.lowercase())
            .put("looking", now.looking)
            .put("answers", now.answers)
            .put("night", now.night ?: JSONObject.NULL)
            .put("speech", now.speech ?: JSONObject.NULL)
            .put("night_auto", now.nightAuto)
            .put("speech_auto", now.speechAuto)
            .put("from", now.from)
            .put("night_now", now.nightNow)
            .put("turned_on", JSONArray(now.turnedOn.map { it.type }))
            .put("held", JSONArray(autos.filterValues { it.held > now() }.keys.map { it.type }))
            .put("clock_moved", shift != 0L)
            .put("dryrun", DryRun.on)
    }

    /** The shots' soundbar (shots/SoundbarShots.kt): [standing] as it is, nothing ever asked of a speaker. */
    internal fun standIn(standing: SoundbarState) {
        still = true
        speaker = if (standing.known) Speaker("10.0.0.2", "uuid:RINCON_STANDIN", standing.model) else null
        shown.value = standing
    }

    // ----- the speaker's turn ------------------------------------------------------------------------------------------

    private class Flip(val eq: Eq, val on: Boolean, val before: Boolean?, val speaker: Speaker)

    private fun begin(eq: Eq, on: Boolean): Flip? {
        val known = speaker ?: return null
        val before = state.value.value(eq)
        synchronized(flips) { flips[eq] = (flips[eq] ?: 0) + 1 }
        shown.update { it.with(eq, on).copy(pending = it.pending + eq, refused = null) }
        return Flip(eq, on, before, known)
    }

    private fun done(eq: Eq): Int {
        val left = synchronized(flips) { ((flips[eq] ?: 1) - 1).also { flips[eq] = it } }
        if (left == 0) shown.update { it.copy(pending = it.pending - eq) }
        return left
    }

    private enum class Outcome { SENT, DRY_RUN, FAILED }

    private suspend fun finish(flip: Flip): Boolean {
        val eq = flip.eq
        if (still) {
            done(eq)
            return true
        }
        return turn.withLock {
            // The household's from now on (Kodyfin's touched): turned off at night, the night leaves it off until the morning
            val auto = autos.getValue(eq)
            auto.touched(flip.on, now(), hours())
            shown.update { it.copy(turnedOn = it.turnedOn - eq) }
            val outcome = try {
                if (withContext(io) { client.write(flip.speaker, eq, flip.on) }) Outcome.SENT else Outcome.DRY_RUN
            } catch (e: SonosError) {
                Out.w("soundbar: ${eq.type} not set (${e.message})")
                Outcome.FAILED
            }
            when (outcome) {
                Outcome.SENT -> {
                    Out.i("soundbar: ${eq.type} ${onOff(flip.on)} (the household's switch)")
                    answered()
                }
                Outcome.DRY_RUN -> Out.i("soundbar: SetEQ ${eq.type} ${if (flip.on) 1 else 0} kept by the dry run (the household's switch)")
                Outcome.FAILED -> Unit
            }
            val left = done(eq)
            if (outcome != Outcome.SENT) {
                // The speaker's own value shown again (Kodyfin read it again); with no answer, what the switch showed before
                if (!readBoth(flip.speaker) && left == 0) shown.update { it.with(eq, flip.before) }
                shown.update { it.copy(refused = Refusal(eq, dryRun = outcome == Outcome.DRY_RUN)) }
            }
            save()
            outcome == Outcome.SENT
        }
    }

    /** Both values of [known], shown (but a switch on its way); false when it does not answer, and a search follows. */
    private suspend fun readBoth(known: Speaker, nudge: Boolean = true): Boolean {
        val values = try {
            withContext(io) { Eq.entries.associateWith { client.read(known, it) } }
        } catch (e: SonosError) {
            Out.w("soundbar: the speaker did not answer (${e.message})" + if (nudge) ": a search follows" else "")
            notAnswering(nudge)
            return false
        }
        values.forEach { (eq, on) -> show(eq, on) }
        answered()
        Out.i("soundbar: read: night ${onOff(values.getValue(Eq.NIGHT))}, speech ${onOff(values.getValue(Eq.SPEECH))}")
        return true
    }

    /** The speaker kept read again, else a search; true when a speaker answers. */
    internal suspend fun look(): Boolean {
        if (still) return false
        return turn.withLock {
            val kept = speaker
            if (kept != null && readBoth(kept, nudge = false)) return@withLock true
            shown.update { it.copy(looking = true) }
            try {
                Out.i("soundbar: looking for a speaker on the network")
                val addresses = withContext(io) { runCatching { searcher.search() }.getOrDefault(emptyList()) }
                val search = withContext(io) { client.find(addresses, kept) }
                val found = search.speaker
                if (found == null) {
                    Out.i(if (search.heard == 0) "soundbar: no Sonos player answered the search"
                        else "soundbar: none of ${search.heard} Sonos players reads NightMode (${search.described} described)")
                    shown.update { it.copy(presence = if (kept != null) Presence.FOUND else Presence.NONE, answers = false) }
                    return@withLock false
                }
                speaker = found
                val again = if (kept == null) "" else if (kept.udn == found.udn) ", the one kept" else ", not the one kept"
                Out.i("soundbar: a speaker reads NightMode (${search.heard} Sonos players answered$again)")
                shown.update { it.copy(presence = Presence.FOUND, model = found.model) }
                readBoth(found, nudge = false)
                save()
                true
            } finally {
                shown.update { it.copy(looking = false) }
            }
        }
    }

    private suspend fun handle(kind: ReportKind) {
        if (still) return
        when (kind) {
            ReportKind.START -> started()
            ReportKind.STOPPED -> stopped()
            ReportKind.PROGRESS -> Unit
        }
    }

    /** A play starts: the night's hours turn on what their automatic switches say; by day, what the night turned on goes. */
    private suspend fun started() {
        turn.withLock { startedLocked() }
    }

    private suspend fun startedLocked() {
        back?.cancel()
        val now = now()
        val hours = hours()
        val actions = Eq.entries.mapNotNull { eq -> autos.getValue(eq).started(now, hours, state.value.auto(eq))?.let { eq to it } }
        val known = speaker
        if (actions.isEmpty() || known == null) return
        for ((eq, action) in actions) {
            when (action) {
                Auto.Start.BACK -> putBack(known, eq)
                Auto.Start.READ -> nightStart(known, eq, now, hours)
            }
        }
        // A put back the speaker did not take waits for its retry
        if (autos.values.any { it.auto && it.backAt != null }) schedule()
        save()
    }

    private suspend fun nightStart(known: Speaker, eq: Eq, now: Long, hours: SoundbarHours) {
        val auto = autos.getValue(eq)
        val on = try {
            withContext(io) { client.read(known, eq) }
        } catch (e: SonosError) {
            Out.w("soundbar: ${eq.type} not read as a play starts (${e.message})")
            notAnswering(true)
            return
        }
        answered()
        show(eq, on)
        // Off after the PC's dry run kept the night's SetEQ: the night's own, not the household's
        val seen = on || (auto.auto && eq in dryKept)
        if (!auto.found(seen, now, hours)) {
            if (!seen) Out.i("soundbar: ${eq.type} found off after the night turned it on (Sonos's app): off until 7:00")
            shown.update { it.copy(turnedOn = autos.filterValues { a -> a.auto }.keys) }
            return
        }
        try {
            if (withContext(io) { client.write(known, eq, true) }) {
                show(eq, true)
                dryKept -= eq
                Out.i("soundbar: ${eq.type} on: a play starts in the night's hours")
            } else {
                dryKept += eq
                Out.i("soundbar: SetEQ ${eq.type} 1 kept by the dry run (a play starts in the night's hours)")
            }
            auto.turnedOn()
            shown.update { it.copy(turnedOn = it.turnedOn + eq) }
        } catch (e: SonosError) {
            Out.w("soundbar: ${eq.type} not turned on (${e.message})")
            notAnswering(true)
        }
    }

    /** A play ended: what the night turned on goes [Auto.PUT_BACK_AFTER_MS] later. */
    private suspend fun stopped() {
        turn.withLock {
            val now = clock()
            autos.values.forEach { it.stopped(now) }
            if (autos.values.any { it.auto }) schedule()
        }
    }

    /** The put back's turn: at the earliest [Auto.backAt] what is due goes, again while a retry waits. Called in [turn]. */
    private fun schedule() {
        back?.cancel()
        back = scope.launch {
            while (true) {
                val wait = turn.withLock { autos.values.filter { it.auto }.mapNotNull { it.backAt }.minOrNull()?.minus(clock()) }
                    ?: return@launch
                if (wait > 0) pause(wait)
                turn.withLock {
                    val now = clock()
                    for (eq in Eq.entries) {
                        val auto = autos.getValue(eq)
                        if (!auto.due(now)) continue
                        val known = speaker
                        if (known == null) auto.putBack() else putBack(known, eq)
                    }
                    save()
                }
            }
        }
    }

    /**
     * What the night turned on, off again; tried again later should the speaker not answer. Found off, the household
     * turned it off in Sonos's app meanwhile: in the night's hours it stays off until the morning, as when the next play
     * finds it so (the household's choice of 9 December 2026). Called in [turn].
     */
    private suspend fun putBack(known: Speaker, eq: Eq) {
        val auto = autos.getValue(eq)
        var held = false
        try {
            if (withContext(io) { client.read(known, eq) }) {
                if (withContext(io) { client.write(known, eq, false) }) {
                    show(eq, false)
                    Out.i("soundbar: ${eq.type} off again, as before the night turned it on")
                } else {
                    Out.i("soundbar: SetEQ ${eq.type} 0 kept by the dry run (the put back)")
                }
            } else {
                show(eq, false)
                held = eq !in dryKept && hours().hold(now())
                Out.i(if (held) "soundbar: ${eq.type} found off after the night turned it on (Sonos's app): off until 7:00"
                    else "soundbar: ${eq.type} found off already: nothing to put back")
            }
            answered()
        } catch (e: SonosError) {
            Out.w("soundbar: ${eq.type} not put back (${e.message}): again in ten minutes")
            auto.retry(clock())
            notAnswering(true)
            return
        }
        if (held) auto.touched(false, now(), hours()) else auto.putBack()
        dryKept -= eq
        shown.update { it.copy(turnedOn = it.turnedOn - eq) }
    }

    // ----- helpers -----------------------------------------------------------------------------------------------------

    /** The night's hours kept in [SoundbarState.nightNow]: looked at as they begin or end, and every quarter of an hour. */
    private suspend fun keepHours() {
        while (true) {
            val now = now()
            val hours = hours()
            shown.update { it.copy(nightNow = hours.hold(now)) }
            pause(hours.untilChange(now).coerceIn(1_000L, 15 * 60_000L) + 1_000L)
        }
    }

    private fun moveClock(hour: Int?) {
        if (hour == null || hour !in 0..23) {
            shift = 0L
            scope.launch {
                turn.withLock {
                    autos.values.forEach { it.held = 0L }
                    save()
                }
            }
            Out.i("soundbar: the schedule's clock is the device's again")
        } else {
            val time = Instant.ofEpochMilli(wall()).atZone(zone())
            shift = ((hour - time.hour + 24) % 24) * 3_600_000L
            Out.i("soundbar: the schedule's clock moved to $hour:${String.format(Locale.ROOT, "%02d", time.minute)} (a check)")
        }
        shown.update { it.copy(nightNow = hours().hold(now())) }
    }

    /** [eq] shown as the speaker has it, but while a flip of it is on its way. */
    private fun show(eq: Eq, on: Boolean) {
        val busy = synchronized(flips) { (flips[eq] ?: 0) > 0 }
        if (!busy) shown.update { it.with(eq, on) }
    }

    private fun answered() {
        answeredAt = clock()
        if (!state.value.answers) shown.update { it.copy(answers = true) }
    }

    private fun notAnswering(nudge: Boolean) {
        shown.update { it.copy(answers = false) }
        if (nudge) nudges.trySend(Unit)
    }

    private fun recently(): Boolean = answeredAt?.let { clock() - it < SEARCH_AGAIN_MS } == true

    private fun now(): Long = wall() + shift

    private fun hours() = SoundbarHours(state.value.from, zone())

    /** What is kept: the speaker, each switch's last value, automatic switch and memory, the night's start. Called in [turn]. */
    private fun save() {
        val now = state.value
        val json = JSONObject().put("version", VERSION).put("from", now.from)
        speaker?.let { json.put("speaker", JSONObject().put("address", it.address).put("udn", it.udn).put("model", it.model)) }
        for (eq in Eq.entries) {
            val entry = autos.getValue(eq).json().put("automatic", now.auto(eq))
            now.value(eq)?.let { entry.put("value", it) }
            json.put(eq.key, entry)
        }
        try {
            store.save(json)
        } catch (e: IOException) {
            Out.w("soundbar: not kept (${e.javaClass.simpleName})")
        }
    }

    private fun onOff(on: Boolean) = if (on) "on" else "off"

    companion object {
        /** After Vesper starts, before the first request (Kodyfin's 20 s): Inicio's own requests first. */
        const val START_MS = 20_000L

        /** Between two searches while none answers (Kodyfin's 15 minutes). */
        const val SEARCH_AGAIN_MS = 15 * 60_000L
        private const val VERSION = 1
        private const val FILE = "soundbar.json"

        /**
         * The app's soundbar (VesperApp.soundbar): its requests through [http] (the app's client, so through the Guard),
         * its search on the network Android uses, what it knows in the app's own files.
         */
        fun of(context: Context, http: OkHttpClient): Soundbar {
            val app = context.applicationContext
            return Soundbar(SonosClient(OkHttpLink(OkHttpLink.client(http))), Ssdp { Ssdp.active(app) },
                SoundbarStore.OnDisk(File(app.filesDir, FILE)), CoroutineScope(SupervisorJob() + Dispatchers.IO))
        }
    }
}
