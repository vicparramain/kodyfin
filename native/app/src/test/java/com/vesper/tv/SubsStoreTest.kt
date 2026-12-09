package com.vesper.tv

import com.vesper.tv.dev.Config
import com.vesper.tv.dev.ConfigStore
import com.vesper.tv.subs.KeptSubtitle
import com.vesper.tv.subs.SubsSession
import com.vesper.tv.subs.SubsStore
import com.vesper.tv.subs.SubtitleResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64

/**
 * What Buscar subtítulos keeps on the device (subs/SubsStore.kt): the files downloaded, by title, the newest first and a
 * bounded few; the account's token and a refused account; and the household's OpenSubtitles credentials in the config,
 * which the first-run wizard's sign-in keeps. Invented files, ids, key, account and token.
 */
class SubsStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val srt = "1\n00:00:01,000 --> 00:00:02,000\nUna línea inventada.\n"
    private val film = "0f1e2d3c4b5a49788796a5b4c3d2e1f0"
    private val copy = "1a2b3c4d5e6f47089a1b2c3d4e5f6a7b"
    private fun result(id: Long, language: String = "es") = SubtitleResult(id, language, "Invented.Release.$id", 100L * id,
        hearingImpaired = id % 2 == 0L)

    @Test
    fun aFileKeptComesBackForItsTitleAndAnyCopyItIsPutOn() {
        val store = SubsStore(File(folder.root, "opensubtitles"))
        assertNull(store.file(1001L))
        assertEquals(emptyList<KeptSubtitle>(), store.keptFor(film))
        val file = store.keep(film, result(1001L), srt, now = 1_000L)
        assertEquals(srt, file.readText())
        assertEquals(file, store.file(1001L))
        val kept = store.keptFor(film).single()
        assertEquals(result(1001L).copy(downloads = 0L), kept.result())
        assertEquals(listOf(film), kept.items)
        assertEquals(1_000L, kept.usedMs)
        assertEquals(kept, store.kept(1001L))
        // Put on another copy of the title: no download, both remember it
        assertEquals(file, store.use(copy, result(1001L), now = 2_000L))
        assertEquals(listOf(copy, film), store.keptFor(film).single().items)
        assertEquals(1001L, store.keptFor(copy).single().fileId)
        assertNull(store.use(copy, result(1002L), now = 3_000L))
        // The newest first; a file gone from the folder is no longer offered
        store.keep(film, result(1002L, "en"), srt, now = 4_000L)
        assertEquals(listOf(1002L, 1001L), store.keptFor(film).map { it.fileId })
        assertTrue(File(folder.root, "opensubtitles/1002.srt").delete())
        assertEquals(listOf(1001L), store.keptFor(film).map { it.fileId })
        assertNull(store.kept(1002L))
        // Nothing half written stays beside them
        assertEquals(setOf("1001.srt", "kept.json"), File(folder.root, "opensubtitles").list()!!.toSet())
    }

    @Test
    fun theOldestFilesGoBeyondTheBound() {
        val root = File(folder.root, "opensubtitles")
        val store = SubsStore(root, keep = 2)
        store.keep(film, result(1L), srt, now = 1L)
        store.keep(film, result(2L), srt, now = 2L)
        store.use(film, result(1L), now = 3L)
        store.keep(copy, result(3L), srt, now = 4L)
        // 2 was the least lately used: it goes, with its file
        assertNull(store.file(2L))
        assertEquals(listOf(1L), store.keptFor(film).map { it.fileId })
        assertEquals(listOf(3L), store.keptFor(copy).map { it.fileId })
        assertEquals(setOf("1.srt", "3.srt", "kept.json"), root.list()!!.toSet())
        // A title remembers a few titles at most
        val many = SubsStore(File(folder.root, "many"))
        (1..12).forEach { many.use("item$it", result(9L), now = it.toLong()) }
        assertEquals(emptyList<KeptSubtitle>(), many.keptFor("item1"))
        many.keep("item0", result(9L), srt, now = 0L)
        (1..12).forEach { many.use("item$it", result(9L), now = it.toLong()) }
        assertEquals(8, many.kept(9L)!!.items.size)
        assertEquals("item12", many.kept(9L)!!.items.first())
        assertEquals(emptyList<KeptSubtitle>(), many.keptFor("item0"))
    }

    @Test
    fun aBrokenIndexIsAnEmptyOne() {
        val root = File(folder.root, "opensubtitles").apply { mkdirs() }
        File(root, "kept.json").writeText("{not json")
        File(root, "5.srt").writeText(srt)
        val store = SubsStore(root)
        assertEquals(emptyList<KeptSubtitle>(), store.keptFor(film))
        assertNull(store.kept(5L))
        // The file is there: a pick of it needs no download, and the index starts again from it
        assertNotNull(store.use(film, result(5L), now = 1L))
        assertEquals(listOf(5L), store.keptFor(film).map { it.fileId })
    }

    private fun jwt(payload: String): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        return encoder.encodeToString("""{"alg":"HS256"}""".toByteArray()) + "." +
            encoder.encodeToString(payload.toByteArray()) + ".c2lnbmF0dXJl"
    }

    @Test
    fun theTokenServesUntilShortlyBeforeItsEnd() {
        var now = 1_000_000L
        val session = SubsSession(File(folder.root, "opensubtitles/session.json")) { now }
        val whose = SubsSession.whose("a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5", "invented-user", "invented password")
        assertNull(session.valid(whose))
        session.keep(SubsSession.Token("an.invented.token", "vip-api.opensubtitles.com", now + 3_600_000L, whose))
        assertEquals("an.invented.token", session.valid(whose)?.token)
        assertEquals("vip-api.opensubtitles.com", session.valid(whose)?.host)
        // Another key or account starts again
        assertNull(session.valid(SubsSession.whose("a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5", "another-user", "invented password")))
        // Ten minutes before its end it is renewed
        now += 3_600_000L - 10 * 60_000L
        assertNull(session.valid(whose))
        now = 1_000_000L
        assertNotNull(session.valid(whose))
        session.drop()
        assertNull(session.valid(whose))
        // A refused account is not tried again, and its token goes
        session.keep(SubsSession.Token("an.invented.token", "api.opensubtitles.com", now + 3_600_000L, whose))
        assertFalse(session.refused(whose))
        session.refuse(whose)
        assertTrue(session.refused(whose))
        assertNull(session.valid(whose))
        assertFalse(session.refused(SubsSession.whose("a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5", "invented-user", "a new password")))
        // The file holds a hash of the credentials, never them
        val text = File(folder.root, "opensubtitles/session.json").readText()
        assertFalse(text.contains("invented-user") || text.contains("invented password") || text.contains("a0b1c2d3e4f5a6b7"))
        assertEquals(64, whose.length)
        assertNotEquals(whose, SubsSession.whose("a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5", null, null))
    }

    @Test
    fun aTokensEndIsItsOwnADayAtMost() {
        val now = 1_765_000_000_000L
        assertEquals(1_765_003_600_000L, SubsSession.until(jwt("""{"exp":1765003600,"sub":"x"}"""), now))
        assertEquals(now + 24 * 3_600_000L, SubsSession.until(jwt("""{"exp":1865000000}"""), now))
        assertEquals(now + 12 * 3_600_000L, SubsSession.until(jwt("""{"sub":"x"}"""), now))
        assertEquals(now + 12 * 3_600_000L, SubsSession.until("an.invented.token", now))
        assertEquals(now + 12 * 3_600_000L, SubsSession.until("opaque", now))
    }

    private val config = Config(
        server = "https://media.example.net/jellyfin",
        token = "a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5",
        deviceId = "fedcba9876543210fedcba9876543210",
        client = "Vesper",
        device = "Salón",
        version = "0.1.0",
        openSubtitlesKey = "c4d5e6f7a8b9c0d1e2f3a4b5c6d7e8f9",
        openSubtitlesUser = "invented-user",
        openSubtitlesPassword = " invented password ",
    )

    @Test
    fun theCredentialsReadBackAndTheWizardsSignInKeepsThem() {
        assertEquals(config, Config.parse(config.toJson()))
        assertFalse(config.toString().contains("c4d5e6f7a8b9c0d1") || config.toString().contains("invented"))
        // The computer's JSON (tools/tvspike.py config) names them so; empty ones are none
        val fromComputer = Config.parse("""{"server":"https://media.example.net","token":"t","deviceId":"d",
            "opensubtitles":" c4d5e6f7a8b9c0d1e2f3a4b5c6d7e8f9 ","opensubtitlesUser":"invented-user","opensubtitlesPassword":"p w"}""")!!
        assertEquals("c4d5e6f7a8b9c0d1e2f3a4b5c6d7e8f9", fromComputer.openSubtitlesKey)
        assertEquals("invented-user", fromComputer.openSubtitlesUser)
        assertEquals("p w", fromComputer.openSubtitlesPassword)
        val none = Config.parse("""{"server":"https://media.example.net","token":"t","deviceId":"d","opensubtitles":"",
            "opensubtitlesUser":" ","opensubtitlesPassword":""}""")!!
        assertNull(none.openSubtitlesKey)
        assertNull(none.openSubtitlesUser)
        assertNull(none.openSubtitlesPassword)
        // The wizard's sign-in writes a config of its own, which names none: the device's stay
        val file = File(folder.root, "dev-config.json")
        assertTrue(ConfigStore.save(file, config))
        val signedIn = config.copy(token = "fedcba9876543210fedcba9876543210", openSubtitlesKey = null, openSubtitlesUser = null,
            openSubtitlesPassword = null)
        assertTrue(ConfigStore.save(file, signedIn))
        assertEquals(config.copy(token = "fedcba9876543210fedcba9876543210"), Config.parse(file.readText()))
        // The computer's config naming them replaces them whole
        val other = config.copy(openSubtitlesKey = "99999999999999999999999999999999", openSubtitlesUser = null,
            openSubtitlesPassword = null)
        assertTrue(ConfigStore.save(file, other))
        assertEquals(other, Config.parse(file.readText()))
    }
}
