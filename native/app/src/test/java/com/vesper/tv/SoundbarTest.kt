package com.vesper.tv

import com.vesper.tv.player.PlayReport
import com.vesper.tv.player.ReportKind
import com.vesper.tv.sonos.Auto
import com.vesper.tv.sonos.Eq
import com.vesper.tv.sonos.Heard
import com.vesper.tv.sonos.Presence
import com.vesper.tv.sonos.Refusal
import com.vesper.tv.sonos.SonosClient
import com.vesper.tv.sonos.SonosLink
import com.vesper.tv.sonos.Soundbar
import com.vesper.tv.sonos.SoundbarStore
import com.vesper.tv.sonos.SsdpSearch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The soundbar's turn (sonos/Soundbar.kt) against an invented home network (SonosTest's FakeNetwork): the search and the
 * speaker kept, the household's flips and what the speaker does not take, the dry run, and the night's hours as plays
 * start and end. Each runs at once on the test's thread (an unconfined dispatcher), the minute's wait recorded, not waited.
 */
class SoundbarTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private var wallNow = at(9, 23, 30)
    private var uptime = 5_000_000L
    private val pauses = mutableListOf<Long>()
    /** When set, a wait lasts until it completes. */
    private var gate: CompletableDeferred<Unit>? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val network = FakeNetwork()
    private val store = SoundbarStore.InMemory()
    /** What a search hears. */
    private var heardBySearch = listOf("10.0.0.21", "10.0.0.22")

    private fun at(day: Int, hour: Int, minute: Int = 0) =
        LocalDateTime.of(2026, 12, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun soundbar(link: SonosLink = network) = Soundbar(SonosClient(link), SsdpSearch { heardBySearch }, store, scope,
        Dispatchers.Unconfined, wall = { wallNow }, zone = { zone }, clock = { uptime },
        pause = { ms ->
            pauses += ms
            gate?.await()
            uptime += ms
        }, quiet = {})

    private fun arc(night: Int = 0, speech: Int = 0) =
        FakeNetwork.Player(SonosFixtures.description(model = "Sonos Arc", udn = "uuid:RINCON_ARC"), night = night, speech = speech)

    private fun withPlayers(night: Int = 0, speech: Int = 0): FakeNetwork.Player {
        network.add("10.0.0.21", FakeNetwork.Player(SonosFixtures.description(model = "Sonos One", udn = "uuid:RINCON_ONE"),
            soundbar = false))
        return arc(night, speech).also { network.add("10.0.0.22", it) }
    }

    private fun report(kind: ReportKind) = PlayReport(kind, UUID(0, 7), null, "session-7", 0L)

    @After
    fun end() {
        scope.cancel()
        com.vesper.tv.dev.DryRun.standIn(false)
    }

    @Test
    fun aSearchFindsTheSoundbarAndKeepsIt() {
        withPlayers(night = 1)
        val bar = soundbar()
        assertEquals(Presence.UNKNOWN, bar.state.value.presence)
        assertFalse(bar.state.value.answers)
        assertTrue(runBlocking { bar.look() })
        val shown = bar.state.value
        assertEquals(Presence.FOUND, shown.presence)
        assertTrue(shown.answers)
        assertFalse(shown.looking)
        assertEquals("Sonos Arc", shown.model)
        assertEquals(true, shown.night)
        assertEquals(false, shown.speech)
        // The next start knows it, its rows and its last values at once, and reads it again with no search
        val again = soundbar()
        assertEquals(Presence.FOUND, again.state.value.presence)
        assertTrue(again.state.value.answers)
        assertEquals("Sonos Arc", again.state.value.model)
        assertEquals(true, again.state.value.night)
        network.heard.clear()
        assertTrue(runBlocking { again.look() })
        assertEquals(listOf("GetEQ NightMode", "GetEQ DialogLevel"), network.heard)
    }

    @Test
    fun noneFoundAndOneThatMovedIsFoundAgain() {
        val bar = soundbar()
        heardBySearch = emptyList()
        assertFalse(runBlocking { bar.look() })
        assertEquals(Presence.NONE, bar.state.value.presence)
        // Found; then it stops answering where it was, and answers at another address (the router gave it another)
        val arc = withPlayers()
        heardBySearch = listOf("10.0.0.21", "10.0.0.22")
        assertTrue(runBlocking { bar.look() })
        network.players.remove("10.0.0.22")
        assertFalse(runBlocking { bar.refresh() })
        assertFalse(bar.state.value.answers)
        // Still known: its rows never vanish under the focus
        assertEquals(Presence.FOUND, bar.state.value.presence)
        network.add("10.0.0.40", arc)
        heardBySearch = listOf("10.0.0.21", "10.0.0.40")
        assertTrue(runBlocking { bar.look() })
        assertTrue(bar.state.value.answers)
        assertEquals("10.0.0.40", store.json!!.getJSONObject("speaker").getString("address"))
        // None answering at all: still known, not answering
        network.players.remove("10.0.0.40")
        assertFalse(runBlocking { bar.look() })
        assertEquals(Presence.FOUND, bar.state.value.presence)
        assertFalse(bar.state.value.answers)
    }

    @Test
    fun aFlipShowsAtOnceAndTheSpeakerFollows() {
        val arc = withPlayers()
        val bar = soundbar()
        runBlocking { bar.look() }
        network.heard.clear()
        assertTrue(runBlocking { bar.set(Eq.NIGHT, true) })
        assertEquals(1, arc.night)
        assertEquals(true, bar.state.value.night)
        assertEquals(emptySet<Eq>(), bar.state.value.pending)
        assertNull(bar.state.value.refused)
        bar.flip(Eq.SPEECH)
        assertEquals(1, arc.speech)
        assertEquals(true, bar.state.value.speech)
        bar.flip(Eq.SPEECH)
        assertEquals(0, arc.speech)
        assertEquals(listOf("SetEQ NightMode 1", "SetEQ DialogLevel 1", "SetEQ DialogLevel 0"), network.heard)
        // Kept for the next start
        assertEquals(true, soundbar().state.value.night)
        // No speaker known: nothing to flip
        val none = Soundbar(SonosClient(network), SsdpSearch { emptyList() }, SoundbarStore.InMemory(), scope, Dispatchers.Unconfined,
            wall = { wallNow }, zone = { zone }, clock = { uptime }, pause = {}, quiet = {})
        assertFalse(runBlocking { none.set(Eq.NIGHT, true) })
        assertNull(none.state.value.night)
    }

    @Test
    fun aFlipTheSpeakerDoesNotTakeShowsItsOwnValueAgain() {
        val arc = withPlayers()
        val bar = soundbar()
        runBlocking { bar.look() }
        arc.takesWrites = false
        assertFalse(runBlocking { bar.set(Eq.NIGHT, true) })
        assertEquals(false, bar.state.value.night)
        assertEquals(Refusal(Eq.NIGHT, dryRun = false), bar.state.value.refused)
        assertTrue(bar.state.value.answers)
        // The next flip clears it
        arc.takesWrites = true
        assertTrue(runBlocking { bar.set(Eq.SPEECH, true) })
        assertNull(bar.state.value.refused)
        // No answer at all: what the switch showed before, and the speaker marked as not answering
        arc.answers = false
        assertFalse(runBlocking { bar.set(Eq.SPEECH, false) })
        assertEquals(true, bar.state.value.speech)
        assertEquals(Refusal(Eq.SPEECH, dryRun = false), bar.state.value.refused)
        assertFalse(bar.state.value.answers)
    }

    @Test
    fun theDryRunKeepsTheSetEqAndShowsTheSpeakersOwnValue() {
        val arc = withPlayers(speech = 1)
        val bar = soundbar()
        runBlocking { bar.look() }
        network.dryRun = true
        network.heard.clear()
        assertFalse(runBlocking { bar.set(Eq.NIGHT, true) })
        assertEquals(0, arc.night)
        assertEquals(false, bar.state.value.night)
        assertEquals(Refusal(Eq.NIGHT, dryRun = true), bar.state.value.refused)
        assertEquals(listOf("SetEQ NightMode 1", "GetEQ NightMode", "GetEQ DialogLevel"), network.heard)
    }

    @Test
    fun aPlayInTheNightsHoursTurnsNightModeOnAndItGoesAMinuteAfterItEnds() {
        val arc = withPlayers()
        val bar = soundbar()
        runBlocking { bar.look() }
        bar.setAuto(Eq.NIGHT, true)
        bar.heard(report(ReportKind.START))
        assertEquals(1, arc.night)
        assertEquals(true, bar.state.value.night)
        assertEquals(setOf(Eq.NIGHT), bar.state.value.turnedOn)
        // Mejora de diálogos' own automatic switch is off: left alone
        assertEquals(0, arc.speech)
        // Progress is no start
        network.heard.clear()
        bar.heard(report(ReportKind.PROGRESS))
        assertEquals(listOf<String>(), network.heard)
        // The end: a minute later, put back as it was
        bar.heard(report(ReportKind.STOPPED))
        assertEquals(listOf(Auto.PUT_BACK_AFTER_MS), pauses)
        assertEquals(0, arc.night)
        assertEquals(false, bar.state.value.night)
        assertEquals(emptySet<Eq>(), bar.state.value.turnedOn)
        assertEquals(listOf("GetEQ NightMode", "SetEQ NightMode 0"), network.heard)
        // By day nothing at all
        wallNow = at(10, 16)
        network.heard.clear()
        bar.heard(report(ReportKind.START))
        bar.heard(report(ReportKind.STOPPED))
        assertEquals(listOf<String>(), network.heard)
    }

    @Test
    fun theNextPlayWithinTheMinuteKeepsIt() {
        val arc = withPlayers()
        val bar = soundbar()
        runBlocking { bar.look() }
        bar.setAuto(Eq.NIGHT, true)
        bar.heard(report(ReportKind.START))
        gate = CompletableDeferred()
        bar.heard(report(ReportKind.STOPPED))
        assertEquals(1, arc.night)
        // The next episode starts while the minute runs: found on, still Vesper's
        wallNow = at(9, 23, 55)
        bar.heard(report(ReportKind.START))
        gate!!.complete(Unit)
        assertEquals(1, arc.night)
        assertEquals(setOf(Eq.NIGHT), bar.state.value.turnedOn)
        // Its end puts it back
        gate = null
        bar.heard(report(ReportKind.STOPPED))
        assertEquals(0, arc.night)
    }

    @Test
    fun foundOnItIsTheHouseholdsAndStaysOn() {
        val arc = withPlayers(night = 1)
        val bar = soundbar()
        runBlocking { bar.look() }
        bar.setAuto(Eq.NIGHT, true)
        network.heard.clear()
        bar.heard(report(ReportKind.START))
        bar.heard(report(ReportKind.STOPPED))
        assertEquals(listOf("GetEQ NightMode"), network.heard)
        assertEquals(1, arc.night)
        assertEquals(emptySet<Eq>(), bar.state.value.turnedOn)
    }

    @Test
    fun turnedOffInSonossAppItStaysOffUntilTheMorning() {
        val arc = withPlayers()
        val bar = soundbar()
        runBlocking { bar.look() }
        bar.setAuto(Eq.NIGHT, true)
        bar.heard(report(ReportKind.START))
        assertEquals(1, arc.night)
        // The household turns it off in Sonos's app; the next episode starts
        arc.night = 0
        wallNow = at(10, 0, 20)
        network.heard.clear()
        bar.heard(report(ReportKind.START))
        assertEquals(listOf("GetEQ NightMode"), network.heard)
        assertEquals(0, arc.night)
        assertEquals("[\"NightMode\"]", bar.status().getJSONArray("held").toString())
        // Later that night nothing; the next night as before
        wallNow = at(10, 2)
        bar.heard(report(ReportKind.START))
        assertEquals(0, arc.night)
        wallNow = at(10, 23, 10)
        bar.heard(report(ReportKind.START))
        assertEquals(1, arc.night)
    }

    @Test
    fun turnedOffInSonossAppItStaysOffUntilTheMorningWhenThePutBackFindsItSo() {
        val arc = withPlayers()
        val bar = soundbar()
        runBlocking { bar.look() }
        bar.setAuto(Eq.NIGHT, true)
        bar.heard(report(ReportKind.START))
        assertEquals(1, arc.night)
        // The household turns it off in Sonos's app; the play ends, and the put back a minute on finds it off
        arc.night = 0
        bar.heard(report(ReportKind.STOPPED))
        assertEquals(emptySet<Eq>(), bar.state.value.turnedOn)
        assertEquals("[\"NightMode\"]", bar.status().getJSONArray("held").toString())
        // The next episode that night leaves it off; the next night as before
        wallNow = at(10, 1)
        network.heard.clear()
        bar.heard(report(ReportKind.START))
        assertEquals(listOf<String>(), network.heard)
        assertEquals(0, arc.night)
        bar.heard(report(ReportKind.STOPPED))
        wallNow = at(10, 23, 10)
        bar.heard(report(ReportKind.START))
        assertEquals(1, arc.night)
    }

    @Test
    fun whatTheNightTurnedOnGoesAtOnceAsVesperLeavesTheFront() {
        val arc = withPlayers()
        val bar = soundbar()
        runBlocking { bar.look() }
        bar.setAuto(Eq.NIGHT, true)
        bar.heard(report(ReportKind.START))
        assertEquals(1, arc.night)
        // The play ends as the TV sleeps or another app comes in front: no minute's wait
        gate = CompletableDeferred()
        bar.heard(report(ReportKind.STOPPED))
        network.heard.clear()
        bar.left()
        assertEquals(listOf("GetEQ NightMode", "SetEQ NightMode 0"), network.heard)
        assertEquals(0, arc.night)
        assertEquals(emptySet<Eq>(), bar.state.value.turnedOn)
        // The minute's turn finds nothing left to do, and leaving again asks nothing
        gate!!.complete(Unit)
        bar.left()
        assertEquals(listOf("GetEQ NightMode", "SetEQ NightMode 0"), network.heard)
        // Nothing held: the next play that night turns it on again
        gate = null
        bar.heard(report(ReportKind.START))
        assertEquals(1, arc.night)
    }

    @Test
    fun whatTheDryRunKeptIsNoHouseholdsSwitch() {
        val arc = withPlayers()
        val bar = soundbar()
        runBlocking { bar.look() }
        network.dryRun = true
        bar.setAuto(Eq.NIGHT, true)
        bar.heard(report(ReportKind.START))
        assertEquals(0, arc.night)
        assertEquals(setOf(Eq.NIGHT), bar.state.value.turnedOn)
        // The next episode within the minute finds it off: the dry run's, still the night's
        gate = CompletableDeferred()
        bar.heard(report(ReportKind.STOPPED))
        network.heard.clear()
        bar.heard(report(ReportKind.START))
        assertEquals(listOf("GetEQ NightMode"), network.heard)
        assertEquals(setOf(Eq.NIGHT), bar.state.value.turnedOn)
        gate!!.complete(Unit)
        // Its end: the put back finds it off and holds nothing
        gate = null
        bar.heard(report(ReportKind.STOPPED))
        assertEquals(emptySet<Eq>(), bar.state.value.turnedOn)
        assertEquals("[]", bar.status().getJSONArray("held").toString())
        network.heard.clear()
        bar.heard(report(ReportKind.START))
        assertEquals(listOf("GetEQ NightMode", "SetEQ NightMode 1"), network.heard)
    }

    @Test
    fun theHouseholdsSwitchAtNightHoldsTheNightOff() {
        val arc = withPlayers()
        val bar = soundbar()
        runBlocking { bar.look() }
        bar.setAuto(Eq.NIGHT, true)
        bar.heard(report(ReportKind.START))
        assertEquals(1, arc.night)
        // Turned off in the player's panel: theirs, never put back, not turned on again that night
        wallNow = at(9, 23, 40)
        assertTrue(runBlocking { bar.set(Eq.NIGHT, false) })
        assertEquals(emptySet<Eq>(), bar.state.value.turnedOn)
        network.heard.clear()
        bar.heard(report(ReportKind.STOPPED))
        wallNow = at(9, 23, 50)
        bar.heard(report(ReportKind.START))
        assertEquals(listOf<String>(), network.heard)
        assertEquals(0, arc.night)
    }

    @Test
    fun mejoraDeDialogosByTheNightsHoursToo() {
        val arc = withPlayers()
        val bar = soundbar()
        runBlocking { bar.look() }
        bar.setAuto(Eq.SPEECH, true)
        bar.setFrom(22)
        wallNow = at(9, 22, 15)
        assertTrue(bar.state.value.nightNow)
        assertTrue(bar.state.value.scheduled(Eq.SPEECH))
        assertFalse(bar.state.value.scheduled(Eq.NIGHT))
        bar.heard(report(ReportKind.START))
        assertEquals(1, arc.speech)
        assertEquals(0, arc.night)
        bar.heard(report(ReportKind.STOPPED))
        assertEquals(0, arc.speech)
        // What Ajustes set is kept
        val kept = store.json!!
        assertEquals(22, kept.getInt("from"))
        assertTrue(kept.getJSONObject("speech").getBoolean("automatic"))
        assertFalse(kept.getJSONObject("night").getBoolean("automatic"))
    }

    @Test
    fun byDayWhatTheNightLeftOnGoesAsAPlayStarts() {
        val arc = withPlayers(night = 1)
        // Vesper ended while the night had it on (the kept memory says so)
        store.json = JSONObject().put("version", 1).put("from", 23)
            .put("speaker", JSONObject().put("address", "10.0.0.22").put("udn", "uuid:RINCON_ARC").put("model", "Sonos Arc"))
            .put("night", JSONObject().put("auto", true).put("held", 0).put("automatic", true).put("value", true))
        val bar = soundbar()
        assertEquals(setOf(Eq.NIGHT), bar.state.value.turnedOn)
        wallNow = at(10, 11)
        bar.heard(report(ReportKind.START))
        assertEquals(0, arc.night)
        assertEquals(emptySet<Eq>(), bar.state.value.turnedOn)
        assertFalse(store.json!!.getJSONObject("night").getBoolean("auto"))
    }

    @Test
    fun aPutBackTheSpeakerDoesNotTakeIsTriedAgainLater() {
        val arc = withPlayers()
        val bar = soundbar()
        runBlocking { bar.look() }
        bar.setAuto(Eq.NIGHT, true)
        bar.heard(report(ReportKind.START))
        arc.answers = false
        // The minute, then ten more; it answers again by then
        val minute = CompletableDeferred<Unit>()
        gate = minute
        bar.heard(report(ReportKind.STOPPED))
        val tenMore = CompletableDeferred<Unit>()
        gate = tenMore
        minute.complete(Unit)
        assertEquals(1, arc.night)
        arc.answers = true
        tenMore.complete(Unit)
        assertEquals(listOf(Auto.PUT_BACK_AFTER_MS, Auto.RETRY_MS), pauses)
        assertEquals(0, arc.night)
    }

    @Test
    fun aReadMeanwhileLeavesASwitchOnItsWayAlone() {
        val arc = withPlayers()
        val slow = SlowNetwork(network)
        val bar = soundbar(slow)
        runBlocking { bar.look() }
        // A read takes its time; meanwhile the household turns Modo noche on
        slow.hold = CountDownLatch(1)
        val reading = thread { runBlocking { bar.refresh() } }
        assertTrue(slow.asked.await(5, TimeUnit.SECONDS))
        bar.flip(Eq.NIGHT)
        assertEquals(true, bar.state.value.night)
        slow.hold!!.countDown()
        reading.join(5_000)
        // The read's "off" never showed over the flip, and the flip reached the speaker after it
        assertEquals(true, bar.state.value.night)
        assertEquals(1, arc.night)
        assertEquals(emptySet<Eq>(), bar.state.value.pending)
    }

    @Test
    fun theStatusSaysStatesAndCountsAlone() {
        withPlayers()
        val bar = soundbar()
        runBlocking { bar.look() }
        val status = bar.status().toString()
        for (secret in listOf("10.0.0", "RINCON", "Arc", "Salón")) assertFalse(secret, status.contains(secret))
        assertEquals("found", bar.status().getString("speaker"))
        assertEquals(false, bar.status().getBoolean("night"))
    }

    /** The invented network, with a GetEQ that waits for [hold] once armed ([asked] tells it is waiting). */
    private class SlowNetwork(private val inner: FakeNetwork) : SonosLink {
        @Volatile
        var hold: CountDownLatch? = null
        val asked = CountDownLatch(1)

        override fun get(address: String, path: String): Heard = inner.get(address, path)

        override fun post(address: String, action: String, body: String): Heard {
            if (action == "GetEQ") hold?.let { latch ->
                asked.countDown()
                latch.await(5, TimeUnit.SECONDS)
            }
            return inner.post(address, action, body)
        }
    }
}
