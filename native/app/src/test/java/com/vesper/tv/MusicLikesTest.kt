package com.vesper.tv

import com.vesper.tv.dev.DryRun
import com.vesper.tv.jellyfin.Guard
import com.vesper.tv.music.InnerTube
import com.vesper.tv.music.LikeKeeper
import com.vesper.tv.music.LikeSent
import com.vesper.tv.music.MusicAccount
import com.vesper.tv.music.MusicException
import com.vesper.tv.music.MusicParse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/**
 * Me gusta on a song (music/MusicLikes.kt): what the Guard lets reach YouTube Music (a like and its undoing, by POST on its
 * host alone) and what the PC's dry run keeps back; the call InnerTube makes, read by a stand-in network; the likes next's
 * answers carry; and the presses as the keeper takes them, sent, kept, refused or pressed again on their way. Nothing
 * leaves the computer, and every id, cookie and answer here is invented.
 */
class MusicLikesTest {
    private val like = "/youtubei/v1/like/like"
    private val removeLike = "/youtubei/v1/like/removelike"
    private val music = "music.youtube.com"
    private val account = MusicAccount("SAPISID=inventedSapisid00; __Secure-3PSID=inventedSession00", "inventedVisitor00",
        "inventedSync00||inventedUser00")

    @After
    fun dryRunOff() {
        DryRun.standIn(false)
    }

    // ----- the Guard ----------------------------------------------------------------------------------------------

    @Test
    fun aLikeAndItsUndoingGoByPostToYouTubeMusicAlone() {
        for (path in listOf(like, removeLike)) {
            // As InnerTube sends every call, or with no query at all
            assertNull(path, Guard.verdict("POST", path, music, 443, "prettyPrint=false"))
            assertNull(path, Guard.verdict("POST", path, music, 443, null))
            assertNull(path, Guard.verdict("POST", path, music, 443, ""))
            // Another of YouTube's hosts, a host that only looks like it, another method, another query: refused
            assertNotNull(path, Guard.verdict("POST", path, "www.youtube.com", 443, "prettyPrint=false"))
            assertNotNull(path, Guard.verdict("POST", path, "youtubei.googleapis.com", 443, "prettyPrint=false"))
            assertNotNull(path, Guard.verdict("POST", path, "music.youtube.com.example.org", 443, "prettyPrint=false"))
            assertNotNull(path, Guard.verdict("PUT", path, music, 443, "prettyPrint=false"))
            assertNotNull(path, Guard.verdict("DELETE", path, music, 443, null))
            assertNotNull(path, Guard.verdict("POST", path, music, 443, "prettyPrint=false&key=invented"))
            assertNotNull(path, Guard.verdict("POST", path, music, 443, "alt=json"))
            assertNotNull(path, Guard.verdict("POST", "$path/", music, 443, "prettyPrint=false"))
        }
        // Never a dislike, nor any other of the account's writes
        for (path in listOf("/youtubei/v1/like/dislike", "/youtubei/v1/like", "/youtubei/v1/like/like/more",
                "/youtubei/v1/like/LIKE", "/youtubei/v1/browse/edit_playlist", "/youtubei/v1/playlist/create",
                "/youtubei/v1/subscription/subscribe", "/youtubei/v1/feedback", "/youtubei/v1/account/set_setting")) {
            assertNotNull(path, Guard.verdict("POST", path, music, 443, "prettyPrint=false"))
        }
        // The reads go as before
        assertNull(Guard.verdict("POST", "/youtubei/v1/next", music, 443, "prettyPrint=false"))
    }

    @Test
    fun theDryRunKeepsALikeAndItsUndoingAlone() {
        assertTrue(Guard.youtubeLike("POST", music, like, "prettyPrint=false"))
        assertTrue(Guard.youtubeLike("POST", music, removeLike, null))
        assertFalse(Guard.youtubeLike("POST", music, "/youtubei/v1/next", "prettyPrint=false"))
        assertFalse(Guard.youtubeLike("POST", "www.youtube.com", like, "prettyPrint=false"))
        assertFalse(Guard.youtubeLike("GET", music, like, null))
    }

    /** InnerTube behind the Guard; the network stand-in answers [code] with [answer] and keeps what reached it. */
    private class Net(val code: Int = 200, val answer: String = """{"responseContext":{}}""") {
        val heard: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        val client: OkHttpClient = OkHttpClient.Builder()
            .addInterceptor(Guard())
            .addInterceptor { chain ->
                val request = chain.request()
                heard += request
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("Answer")
                    .body(answer.toResponseBody("application/json".toMediaType())).build()
            }
            .build()
    }

    private fun bodyOf(request: Request): JSONObject = JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())

    // ----- InnerTube's call -----------------------------------------------------------------------------------------

    @Test
    fun aLikeGoesAsYouTubeMusicsWebAppSendsItSignedIn() {
        val net = Net()
        val tube = InnerTube(net.client) { account }
        assertEquals(LikeSent.SENT, runBlocking { tube.like("vidLike0001", true) })
        val sent = net.heard.single()
        assertEquals("POST", sent.method)
        assertEquals("https://music.youtube.com/youtubei/v1/like/like?prettyPrint=false", sent.url.toString())
        val body = bodyOf(sent)
        assertEquals("vidLike0001", body.getJSONObject("target").getString("videoId"))
        assertEquals(setOf("target", "context"), body.keys().asSequence().toSet())
        val context = body.getJSONObject("context")
        assertEquals("WEB_REMIX", context.getJSONObject("client").getString("clientName"))
        assertEquals("inventedSync00", context.getJSONObject("user").getString("onBehalfOfUser"))
        // The session's cookies and their hash, as every signed-in call
        assertEquals(account.cookie, sent.header("Cookie"))
        assertTrue(sent.header("Authorization")!!.startsWith("SAPISIDHASH "))
        assertEquals("0", sent.header("X-Goog-AuthUser"))
        assertEquals(InnerTube.ORIGIN, sent.header("Origin"))
        // Taken back
        net.heard.clear()
        assertEquals(LikeSent.SENT, runBlocking { tube.like("vidLike0001", false) })
        assertEquals(removeLike, net.heard.single().url.encodedPath)
        assertEquals("vidLike0001", bodyOf(net.heard.single()).getJSONObject("target").getString("videoId"))
    }

    @Test
    fun theDryRunsEmptyAnswerIsKeptNotAFailure() {
        val net = Net()
        val tube = InnerTube(net.client) { account }
        DryRun.standIn(true)
        assertEquals(LikeSent.KEPT, runBlocking { tube.like("vidLike0002", true) })
        assertEquals(LikeSent.KEPT, runBlocking { tube.like("vidLike0002", false) })
        assertEquals(listOf<Request>(), net.heard)
        // The reads go
        runBlocking { tube.next("vidLike0002", null) }
        assertEquals(listOf("/youtubei/v1/next"), net.heard.map { it.url.encodedPath })
    }

    @Test
    fun aRefusalThrowsAndSignedOutNothingIsSent() {
        val refused = Net(code = 401, answer = """{"error":{"code":401}}""")
        val why = runCatching { runBlocking { InnerTube(refused.client) { account }.like("vidLike0003", true) } }.exceptionOrNull()
        assertEquals(401, (why as MusicException).code)
        assertTrue(why.signedOut)
        val failing = Net(code = 500, answer = "")
        val down = runCatching { runBlocking { InnerTube(failing.client) { account }.like("vidLike0003", true) } }.exceptionOrNull()
        assertEquals(500, (down as MusicException).code)
        assertFalse(down.signedOut)
        // A success with no words is still a success: the like went
        assertEquals(LikeSent.SENT, runBlocking { InnerTube(Net(answer = "").client) { account }.like("vidLike0003", true) })
        val none = Net()
        val out = runCatching { runBlocking { InnerTube(none.client) { null }.like("vidLike0003", true) } }.exceptionOrNull()
        assertTrue((out as MusicException).signedOut)
        assertEquals(listOf<Request>(), none.heard)
    }

    // ----- next's likes -----------------------------------------------------------------------------------------

    private fun runs(text: String) = JSONObject().put("runs", JSONArray().put(JSONObject().put("text", text)))

    private fun likeButton(status: String, videoId: String? = null) = JSONObject().put("likeButtonRenderer", JSONObject()
        .put("likeStatus", status).put("likesAllowed", true)
        .apply { videoId?.let { put("target", JSONObject().put("videoId", it)) } })

    private fun menu(vararg buttons: JSONObject) = JSONObject().put("menuRenderer", JSONObject()
        .put("items", JSONArray().put(JSONObject().put("menuNavigationItemRenderer", JSONObject().put("text", runs("Iniciar radio")))))
        .put("topLevelButtons", JSONArray().apply { buttons.forEach { put(it) } }))

    /** A queue's song as next gives it, its like in its menu's buttons where [status] says one. */
    private fun panelSong(id: String, status: String?) = JSONObject().put("playlistPanelVideoRenderer", JSONObject()
        .put("videoId", id).put("title", runs("Canción $id")).put("lengthText", runs("3:20"))
        .put("navigationEndpoint", JSONObject().put("watchEndpoint", JSONObject().put("videoId", id)))
        .apply { status?.let { put("menu", menu(likeButton(it, id))) } })

    private fun nextAnswer(current: String, overlay: JSONObject, vararg songs: JSONObject) = JSONObject()
        .put("currentVideoEndpoint", JSONObject().put("watchEndpoint", JSONObject().put("videoId", current)))
        .put("contents", JSONObject().put("singleColumnMusicWatchNextResultsRenderer", JSONObject().put("tabbedRenderer",
            JSONObject().put("watchNextTabbedResultsRenderer", JSONObject().put("tabs", JSONArray().put(JSONObject().put("tabRenderer",
                JSONObject().put("content", JSONObject().put("musicQueueRenderer", JSONObject().put("content", JSONObject()
                    .put("playlistPanelRenderer", JSONObject().put("playlistId", "RDAMVM$current")
                        .put("contents", JSONArray().apply { songs.forEach { put(it) } }))))))))))))
        .put("playerOverlays", JSONObject().put("playerOverlayRenderer", JSONObject().put("actions", JSONArray().put(overlay))))

    @Test
    fun nextSaysTheLikeOfItsSongAndOfEachOneQueued() {
        // The player's own says the song it answers about; its queue's menu says it otherwise, and the player's wins
        val answer = nextAnswer("vidLike0001", likeButton("LIKE", "vidLike0001"),
            panelSong("vidLike0001", "INDIFFERENT"), panelSong("vidLike0002", "LIKE"), panelSong("vidLike0003", "INDIFFERENT"),
            panelSong("vidLike0004", "DISLIKE"), panelSong("vidLike0005", null))
        val likes = mapOf("vidLike0001" to true, "vidLike0002" to true, "vidLike0003" to false, "vidLike0004" to false)
        assertEquals(likes, MusicParse.likes(answer))
        val queue = MusicParse.queue(answer)
        assertEquals(likes, queue.likes)
        assertEquals(5, queue.songs.size)
        // A player's button that names no song is the answer's own
        assertEquals(mapOf("vidLike0006" to false),
            MusicParse.likes(nextAnswer("vidLike0006", likeButton("INDIFFERENT"))))
        // A queue's button that names none is its song's
        val unnamed = JSONObject().put("playlistPanelVideoRenderer", JSONObject().put("videoId", "vidLike0007")
            .put("title", runs("Sin nombre")).put("menu", menu(likeButton("LIKE"))))
        assertEquals(mapOf("vidLike0008" to false, "vidLike0007" to true),
            MusicParse.likes(nextAnswer("vidLike0008", likeButton("INDIFFERENT", "vidLike0008"), unnamed)))
    }

    @Test
    fun aListsRowsSayTheirsAndNothingElseIsASongsLike() {
        val row = JSONObject().put("musicResponsiveListItemRenderer", JSONObject()
            .put("playlistItemData", JSONObject().put("videoId", "vidLike0009"))
            .put("menu", menu(likeButton("LIKE"))))
        // A list's own like (its target a playlist) and a status Vesper does not know say nothing
        val header = JSONObject().put("likeButtonRenderer", JSONObject().put("likeStatus", "LIKE")
            .put("target", JSONObject().put("playlistId", "PLinventedLikes")))
        val odd = JSONObject().put("playlistItemData", JSONObject().put("videoId", "vidLike0010"))
            .put("menu", menu(likeButton("SOMETIMES")))
        val answer = JSONObject().put("header", header).put("contents", JSONArray().put(row).put(odd))
        assertEquals(mapOf("vidLike0009" to true), MusicParse.likes(answer))
        assertEquals(emptyMap<String, Boolean>(), MusicParse.likes(JSONObject().put("header", header)))
        // An answer with no like at all (signed out, or YouTube Music moved it)
        assertEquals(emptyMap<String, Boolean>(), MusicParse.queue(nextAnswer("vidLike0011", JSONObject(),
            panelSong("vidLike0011", null))).likes)
    }

    // ----- the keeper ---------------------------------------------------------------------------------------------

    /** YouTube Music's stand-in: each press waits for the test's answer, in order. */
    private class Account {
        val asked = mutableListOf<Pair<String, Boolean>>()
        private val answers = ArrayDeque<CompletableDeferred<LikeSent>>()
        val waiting: Int get() = answers.size

        suspend fun send(id: String, liked: Boolean): LikeSent {
            asked += id to liked
            val answer = CompletableDeferred<LikeSent>()
            answers.addLast(answer)
            return answer.await()
        }

        fun answer(sent: LikeSent) = answers.removeFirst().complete(sent)
        fun refuse(code: Int) = answers.removeFirst().completeExceptionally(MusicException(code, signedOut = code == 401))
    }

    private fun keeper(account: Account) = LikeKeeper(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), account::send)

    @Test
    fun aPressShowsAtOnceAndGoesOnce() {
        val youTube = Account()
        val likes = keeper(youTube)
        likes.learn(mapOf("vidLike0002" to false))
        assertFalse(likes.liked("vidLike0002"))
        likes.toggle("vidLike0002")
        // On show before YouTube Music answers
        assertTrue(likes.liked("vidLike0002"))
        assertEquals(listOf("vidLike0002" to true), youTube.asked)
        youTube.answer(LikeSent.SENT)
        assertTrue(likes.liked("vidLike0002"))
        assertEquals(0, youTube.waiting)
        likes.toggle("vidLike0002")
        assertFalse(likes.liked("vidLike0002"))
        youTube.answer(LikeSent.SENT)
        assertFalse(likes.liked("vidLike0002"))
        assertEquals(listOf("vidLike0002" to true, "vidLike0002" to false), youTube.asked)
        assertEquals(0, likes.refusals)
        // A song nothing said yet shows unliked, and its first press likes it
        assertFalse(likes.known("vidLike0003"))
        assertFalse(likes.liked("vidLike0003"))
        likes.toggle("vidLike0003")
        assertEquals("vidLike0003" to true, youTube.asked.last())
    }

    @Test
    fun pressedAgainOnItsWayTheLastPressGoesLast() {
        val youTube = Account()
        val likes = keeper(youTube)
        likes.toggle("vidLike0004")
        likes.toggle("vidLike0004")
        // One call on its way; the second press waits for it
        assertEquals(listOf("vidLike0004" to true), youTube.asked)
        assertFalse(likes.liked("vidLike0004"))
        youTube.answer(LikeSent.SENT)
        assertEquals(listOf("vidLike0004" to true, "vidLike0004" to false), youTube.asked)
        youTube.answer(LikeSent.SENT)
        assertFalse(likes.liked("vidLike0004"))
        // Three presses on one call's way: the account already holds what the third left, so nothing more goes
        likes.toggle("vidLike0004")
        likes.toggle("vidLike0004")
        likes.toggle("vidLike0004")
        youTube.answer(LikeSent.SENT)
        assertEquals(3, youTube.asked.size)
        assertEquals(0, youTube.waiting)
        assertTrue(likes.liked("vidLike0004"))
    }

    @Test
    fun aRefusalPutsTheLikeBackAndIsSaid() {
        val youTube = Account()
        val likes = keeper(youTube)
        likes.learn(mapOf("vidLike0005" to true))
        likes.toggle("vidLike0005")
        assertFalse(likes.liked("vidLike0005"))
        youTube.refuse(401)
        assertTrue(likes.liked("vidLike0005"))
        assertEquals(1, likes.refusals)
        // Nothing said it before: back to unliked
        likes.toggle("vidLike0006")
        youTube.refuse(0)
        assertFalse(likes.liked("vidLike0006"))
        assertEquals(2, likes.refusals)
        // Refused with a press on its way: the account's, and nothing more is sent
        likes.learn(mapOf("vidLike0007" to false))
        likes.toggle("vidLike0007")
        likes.toggle("vidLike0007")
        likes.toggle("vidLike0007")
        youTube.refuse(500)
        assertFalse(likes.liked("vidLike0007"))
        assertEquals(0, youTube.waiting)
        assertEquals(3, likes.refusals)
    }

    @Test
    fun theDryRunsKeptPressStaysAsPressedAndIsNoRefusal() {
        val youTube = Account()
        val likes = keeper(youTube)
        likes.toggle("vidLike0008")
        youTube.answer(LikeSent.KEPT)
        assertTrue(likes.liked("vidLike0008"))
        likes.toggle("vidLike0008")
        youTube.answer(LikeSent.KEPT)
        assertFalse(likes.liked("vidLike0008"))
        assertEquals(0, likes.refusals)
    }

    @Test
    fun anAnswerNeverUndoesAPress() {
        val youTube = Account()
        val likes = keeper(youTube)
        likes.learn(mapOf("vidLike0009" to false, "vidLike0010" to false))
        likes.toggle("vidLike0009")
        youTube.answer(LikeSent.SENT)
        // An answer asked before the press still says the song as it was
        likes.learn(mapOf("vidLike0009" to false, "vidLike0010" to true))
        assertTrue(likes.liked("vidLike0009"))
        assertTrue(likes.liked("vidLike0010"))
        // While the press is on its way too
        likes.toggle("vidLike0010")
        likes.learn(mapOf("vidLike0010" to true))
        assertFalse(likes.liked("vidLike0010"))
        youTube.answer(LikeSent.SENT)
        assertFalse(likes.liked("vidLike0010"))
    }

    @Test
    fun anotherAccountForgetsEverySongAndAPressOnItsWayLeavesNothing() {
        val youTube = Account()
        val likes = keeper(youTube)
        likes.learn(mapOf("vidLike0011" to true))
        likes.toggle("vidLike0012")
        likes.forget()
        assertFalse(likes.known("vidLike0011"))
        youTube.answer(LikeSent.SENT)
        assertFalse(likes.known("vidLike0012"))
        assertFalse(likes.liked("vidLike0012"))
        // A long radio keeps its last songs alone
        likes.learn((0..LikeKeeper.KEEP).associate { "vidKeep${it.toString().padStart(4, '0')}" to true })
        assertFalse(likes.known("vidKeep0000"))
        assertTrue(likes.liked("vidKeep${LikeKeeper.KEEP.toString().padStart(4, '0')}"))
    }
}
