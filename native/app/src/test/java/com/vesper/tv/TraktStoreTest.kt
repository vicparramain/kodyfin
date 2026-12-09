package com.vesper.tv

import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.tmdb.TmdbRef
import com.vesper.tv.trakt.TraktAccount
import com.vesper.tv.trakt.TraktFiles
import com.vesper.tv.trakt.TraktIds
import com.vesper.tv.trakt.TraktOutbox
import com.vesper.tv.trakt.TraktRef
import com.vesper.tv.trakt.TraktState
import com.vesper.tv.trakt.TraktTitle
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

/** What Vesper keeps of Trakt on the device: the account, the sync's record, the outbox, the switch and the titles. Invented values. */
class TraktStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val now = 1_796_000_000L
    private val day = 86_400L

    private fun folder() = File(temp.root, TraktFiles.FOLDER)

    private fun answer(token: String, refresh: String, created: Long) = JSONObject().put("access_token", token)
        .put("refresh_token", refresh).put("expires_in", 7 * day).put("created_at", created).put("scope", "public")

    @Test
    fun anAccountKeepsItsTokenAndSaysWhenToRenewIt() {
        val settings = JSONObject().put("user", JSONObject().put("username", "noa-vidal").put("name", " Noa Vidal ")
            .put("ids", JSONObject().put("slug", "noa-vidal")))
        val account = TraktAccount.connected(answer("acc3ss", "r3fr3sh", now), settings, now)
        assertEquals("Noa Vidal", account.name)
        assertEquals("noa-vidal", account.owner)
        assertEquals(now + 7 * day, account.expiresAt)
        assertEquals(now, account.connectedAt)
        // Renewed when less than two days are left
        assertFalse(account.refreshDue(now))
        assertFalse(account.refreshDue(now + 5 * day))
        assertTrue(account.refreshDue(now + 5 * day + 1))
        assertEquals(account, TraktAccount.read(account.json()))
        // Never printed: no token, no name
        assertFalse(listOf("acc3ss", "r3fr3sh", "Noa", "noa-vidal").any { account.toString().contains(it) })
        // A renewal: the new token for the same connection
        val renewed = account.refreshed(answer("n3w", "r3fr3sh2", now + 6 * day), now + 6 * day)
        assertEquals("n3w", renewed.accessToken)
        assertEquals("r3fr3sh2", renewed.refreshToken)
        assertEquals(now + 13 * day, renewed.expiresAt)
        assertEquals(account.session, renewed.session)
        assertEquals(account.connectedAt, renewed.connectedAt)
        // Without a name, the username; without a username, the slug; without settings, the session owns the record
        val slugOnly = TraktAccount.connected(answer("a", "r", now), JSONObject().put("user", JSONObject()
            .put("ids", JSONObject().put("slug", "slug-inventado"))), now)
        assertEquals("slug-inventado", slugOnly.name)
        val unnamed = TraktAccount.connected(answer("a", "r", now), null, now)
        assertEquals("", unnamed.name)
        assertEquals(unnamed.session, unnamed.owner)
        assertNull(TraktAccount.read(JSONObject().put("refresh_token", "r")))
        assertNull(TraktAccount.read(null))
    }

    private val film = TraktRef.Movie(TraktTitle("Película inventada", 2001, TraktIds(tmdb = "910001")))

    @Test
    fun theRecordIsTheConnectedAccountsAlone() {
        val folder = folder()
        val account = TraktAccount("acc3ss", "r3f", now, now + 7 * day, username = "noa-vidal")
        TraktFiles.write(folder, TraktFiles.ACCOUNT, account.json().toString())
        val state = TraktState(folder)
        assertFalse(state.bind(null))
        assertTrue(state.bind(account))
        state.ledger.add(film.keys(), now - 3600, now)
        state.since = now - day
        state.rated["movie:tmdb:910001"] = 7
        state.waiting += TraktState.Waiting(film, now - 100, now - 5000)
        state.waiting += TraktState.Waiting(film, now - 31 * day, now - 31 * day)
        state.save(now)
        val again = TraktState(folder)
        assertTrue(again.bind(account))
        assertTrue(again.ledger.covers(film.keys(), now - 60, 0))
        assertEquals(now - day, again.since)
        assertEquals(7, again.rated["movie:tmdb:910001"])
        // A play that waited a month for Trakt went
        assertEquals(listOf(TraktState.Waiting(film, now - 100, now - 5000)), again.waiting)
        // Another account starts from nothing, and writes nothing while the file is the first one's
        assertTrue(again.bind(account.copy(username = "otra-cuenta")))
        assertNull(again.since)
        assertTrue(again.rated.isEmpty() && again.waiting.isEmpty() && again.ledger.size == 0)
        again.since = 1L
        again.save(now)
        assertEquals(now - day, TraktFiles.readObject(folder, TraktFiles.STATE)!!.optLong("since"))
        // Back to the first: its record again
        assertTrue(again.bind(account))
        assertEquals(now - day, again.since)
        // Desconectar: the folder goes, and work begun before writes nothing after
        TraktFiles.forgetAll(folder)
        state.save(now)
        assertFalse(folder.exists())
    }

    @Test
    fun theOutboxKeepsItsJobsInOrder() {
        val folder = folder()
        val item = UUID.fromString("0a1b2c3d-4e5f-4a6b-8c7d-9e8f7a6b5c4d")
        assertFalse(TraktOutbox.pending(folder))
        TraktOutbox.rate(folder, TraktOutbox.Rating(item, false, 7, now))
        // Taken back in the same second: still after it
        TraktOutbox.rate(folder, TraktOutbox.Rating(item, false, null, now))
        TraktOutbox.seen(folder, TraktOutbox.Seen(Kind.SERIES, 920001, "Serie inventada", 2020, now + 1))
        TraktOutbox.seen(folder, TraktOutbox.Seen(Kind.MOVIE, 910001, "", null, now + 2))
        File(folder, "${TraktFiles.OUTBOX}/0000000000001-roto.json").writeText("{")
        assertTrue(TraktOutbox.pending(folder))
        val ratings = TraktOutbox.ratings(folder)
        assertEquals(listOf(null, TraktOutbox.Rating(item, false, 7, now), TraktOutbox.Rating(item, false, null, now)),
            ratings.map { it.second })
        assertEquals(listOf(TraktOutbox.Seen(Kind.SERIES, 920001, "Serie inventada", 2020, now + 1),
            TraktOutbox.Seen(Kind.MOVIE, 910001, "", null, now + 2)), TraktOutbox.seen(folder).map { it.second })
        (ratings.map { it.first } + TraktOutbox.seen(folder).map { it.first }).forEach { it.delete() }
        assertFalse(TraktOutbox.pending(folder))
    }

    @Test
    fun theSyncIsOffUntilTurnedOnAndTheTitlesComeBackAsKept() {
        val folder = folder()
        assertFalse(TraktFiles.syncOn(folder))
        TraktFiles.setSync(folder, true)
        assertTrue(TraktFiles.syncOn(folder))
        TraktFiles.setSync(folder, false)
        assertFalse(TraktFiles.syncOn(folder))
        val titles = setOf(TmdbRef(Kind.MOVIE, 910001), TmdbRef(Kind.SERIES, 920001), TmdbRef(Kind.SERIES, 920002))
        val text = TraktFiles.titlesText(titles)
        assertEquals(titles, TraktFiles.readTitles(text))
        assertEquals(emptySet<TmdbRef>(), TraktFiles.readTitles(null))
        assertEquals(emptySet<TmdbRef>(), TraktFiles.readTitles("{"))
        assertEquals(setOf(TmdbRef(Kind.MOVIE, 1)), TraktFiles.readTitles("""{"titles":[["Movie","1"],["Show","2"],["Movie","0"],["Movie"]]}"""))
        // Whole or not at all, in its own folder
        TraktFiles.write(folder, TraktFiles.TITLES, text)
        assertEquals(text, TraktFiles.read(folder, TraktFiles.TITLES))
        assertEquals(listOf(TraktFiles.SYNC, TraktFiles.TITLES).sorted(), folder.list()!!.sorted())
    }
}
