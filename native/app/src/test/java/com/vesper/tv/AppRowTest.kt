package com.vesper.tv

import com.vesper.tv.apps.AppRow
import com.vesper.tv.apps.AppRowState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Aplicaciones' row on the computer: the household's order kept, as Kodyfin's (kodyfin.apps). */
class AppRowTest {
    private val netflix = "com.netflix.ninja"
    private val youtube = "com.google.android.youtube.tv"
    private val alpha = "org.example.alpha"
    private val zeta = "org.example.zeta"
    private val beta = "org.example.beta"
    private val store = AppRow.PLAY_STORE
    private val settings = "com.android.tv.settings"
    private val installed = mapOf(zeta to "Zeta", alpha to "Alpha", youtube to "YouTube", netflix to "Netflix",
        store to "Google Play Store", settings to "Ajustes")

    @Test
    fun firstLookPutsTheBigOnesFirstThenByNameAndTheStoreLast() {
        val row = AppRow.reconcile(AppRowState(), installed)
        assertEquals(listOf(netflix, youtube, alpha, zeta, store), row.order)
        assertTrue(row.seeded)
        assertTrue(settings !in row.order)
    }

    @Test
    fun aNewInstallJoinsBeforeTheStoreAndNothingMoves() {
        val first = AppRow.reconcile(AppRowState(), installed)
        val moved = AppRow.move(first, zeta, 0)
        val after = AppRow.reconcile(moved, installed + (beta to "Beta"))
        assertEquals(listOf(zeta, netflix, youtube, alpha, beta, store), after.order)
        assertEquals(listOf(beta), after.new)
    }

    @Test
    fun withJoinOffANewInstallWaitsForAnadirApp() {
        val first = AppRow.reconcile(AppRowState(), installed).copy(join = false)
        val after = AppRow.reconcile(first, installed + (beta to "Beta"))
        assertTrue(beta !in after.order)
        assertEquals(listOf(beta), AppRow.addable(after, installed + (beta to "Beta")))
        val added = AppRow.add(after, beta, (installed + (beta to "Beta")).keys)
        assertEquals(listOf(netflix, youtube, alpha, zeta, beta, store), added.order)
    }

    @Test
    fun aRemovedAppStaysOffUntilAddedAgainAndTheStoreNeverLeaves() {
        val first = AppRow.reconcile(AppRowState(), installed)
        val removed = AppRow.remove(first, alpha)
        assertEquals(listOf(alpha), removed.removed)
        assertTrue(alpha !in AppRow.reconcile(removed, installed).order)
        assertEquals(first.order, AppRow.remove(first, store).order)
        val back = AppRow.add(removed, alpha, installed.keys)
        assertEquals(listOf(netflix, youtube, zeta, alpha, store), back.order)
        assertTrue(back.removed.isEmpty())
    }

    @Test
    fun anUninstalledAppLeavesAndOpeningClearsNew() {
        val first = AppRow.reconcile(AppRowState(), installed)
        val joined = AppRow.reconcile(first, installed + (beta to "Beta"))
        val opened = AppRow.opened(joined, beta)
        assertTrue(opened.new.isEmpty())
        assertEquals(beta, opened.last)
        val gone = AppRow.reconcile(opened, installed)
        assertTrue(beta !in gone.order)
        assertEquals("", gone.last)
    }

    @Test
    fun moveKeepsWithinTheRow() {
        val first = AppRow.reconcile(AppRowState(), installed)
        assertEquals(listOf(netflix, youtube, zeta, store, alpha), AppRow.move(first, alpha, 99).order)
        assertEquals(listOf(alpha, netflix, youtube, zeta, store), AppRow.move(first, alpha, -3).order)
    }

    @Test
    fun kodyfinsFileIsTakenOverWhole() {
        val text = """{"version":1,"order":["$youtube","$zeta","$store","$netflix"],"removed":["$alpha"],"new":[],
            "known":["$youtube","$zeta","$store","$netflix","$alpha"],"last":"$zeta","last_at":1.0,"apps":{},
            "companion":true,"source":"companion","seeded":1.0,"checked":2.0}"""
        val adopted = AppRow.fromKodyfin(text, at = 42L)!!
        assertEquals(42L, adopted.adopted)
        val row = AppRow.reconcile(adopted, installed)
        assertEquals(listOf(youtube, zeta, store, netflix), row.order)
        assertEquals(listOf(alpha), row.removed)
        assertEquals(zeta, row.last)
        assertNull(AppRow.fromKodyfin("""{"version":2,"order":["$netflix"]}""", 1L))
        assertNull(AppRow.fromKodyfin("not json", 1L))
    }

    @Test
    fun theRecordReadsBackAsWritten() {
        val row = AppRow.reconcile(AppRowState(), installed).copy(join = false, adopted = 7L)
        assertEquals(row, AppRow.decode(AppRow.encode(row)))
    }
}
