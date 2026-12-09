package com.vesper.tv.setup

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * Quick Connect's wait against a fake Jellyfin (no request leaves the computer): approved, off, forgotten and renewed,
 * a network that fails a moment, and the hour's end. The clock moves only as the wait pauses.
 */
class QuickConnectTest {
    private val account = Account("0123456789abcdef0123456789abcdef", "Alba", "4f1c2d3e4a5b4c6d8e9f0a1b2c3d4e5f")

    /** A Jellyfin that gives codes in turn and answers each poll by [answer] (its poll's number from 1, the code's secret). */
    private inner class FakeJellyfin(
        private val codes: () -> QuickCode?,
        private val answer: (poll: Int, secret: String) -> Boolean?,
    ) : JellyfinSignIn {
        var initiated = 0
        var polls = 0
        var redeemed: String? = null

        override suspend fun find(candidates: List<String>): Pair<String, PublicInfo> = error("not asked here")
        override suspend fun initiate(base: String): QuickCode? {
            initiated++
            return codes()
        }

        override suspend fun approved(base: String, secret: String): Boolean? {
            polls++
            return answer(polls, secret)
        }

        override suspend fun withQuickConnect(base: String, secret: String): Account {
            redeemed = secret
            return account
        }

        override suspend fun withPassword(base: String, user: String, password: String): Account? = error("not asked here")
    }

    private var clock = 0L
    private val shown = mutableListOf<QuickConnect.State>()

    private fun run(jellyfin: JellyfinSignIn): QuickConnect.End = runBlocking {
        QuickConnect(jellyfin, "https://media.example.net", now = { clock }, pause = { clock += it }).run { shown += it }
    }

    private fun counted(): () -> QuickCode {
        var made = 0
        return {
            made++
            QuickCode("secret$made", "10000$made")
        }
    }

    @Test
    fun theCodeShowsUntilItIsApprovedAndThenSignsIn() {
        val jellyfin = FakeJellyfin(counted()) { poll, _ -> poll >= 3 }
        val end = run(jellyfin)
        assertEquals(QuickConnect.End.SignedIn(account), end)
        assertEquals("secret1", jellyfin.redeemed)
        assertEquals(3, jellyfin.polls)
        assertEquals(listOf(QuickConnect.State.Asking, QuickConnect.State.Waiting("100001", QuickConnect.CODE_LIFE_MS)), shown)
        assertEquals(3 * QuickConnect.POLL_MS, clock)
    }

    @Test
    fun quickConnectOffIsTheWayToThePassword() {
        val jellyfin = FakeJellyfin({ null }) { _, _ -> error("never polled") }
        assertEquals(QuickConnect.End.Off, run(jellyfin))
        assertEquals(0, jellyfin.polls)
    }

    @Test
    fun aCodeJellyfinForgotGivesWayToAnother() {
        // The first code's request is gone at its second poll (404); the next one is approved
        val jellyfin = FakeJellyfin(counted()) { poll, secret -> if (secret == "secret1") (if (poll == 2) null else false) else true }
        val end = run(jellyfin)
        assertEquals(QuickConnect.End.SignedIn(account), end)
        assertEquals(2, jellyfin.initiated)
        assertEquals("secret2", jellyfin.redeemed)
        val codes = shown.filterIsInstance<QuickConnect.State.Waiting>().map { it.code }.distinct()
        assertEquals(listOf("100001", "100002"), codes)
    }

    @Test
    fun aCodeNobodyApprovesIsRenewedForAnHourAndThenTheWaitEnds() {
        val jellyfin = FakeJellyfin(counted()) { _, _ -> false }
        assertEquals(QuickConnect.End.TooLong, run(jellyfin))
        assertEquals(1 + QuickConnect.RENEWALS, jellyfin.initiated)
        // Each code lives its ten minutes, polled every five seconds
        assertEquals((1 + QuickConnect.RENEWALS) * QuickConnect.CODE_LIFE_MS, clock)
        assertTrue(clock <= 60 * 60_000L)
    }

    @Test
    fun aNetworkThatFailsAMomentIsWaitedOut() {
        val jellyfin = FakeJellyfin(counted()) { poll, _ ->
            when (poll) {
                1, 2 -> throw IOException("no route for a moment")
                3 -> false
                else -> true
            }
        }
        assertEquals(QuickConnect.End.SignedIn(account), run(jellyfin))
        val waits = shown.filterIsInstance<QuickConnect.State.Waiting>().map { it.trouble }
        // Fine, then the trouble said while it lasts, then fine again
        assertEquals(listOf(false, true, true, false), waits)
    }

    @Test
    fun halfAMinuteWithoutJellyfinEndsTheWait() {
        val jellyfin = FakeJellyfin(counted()) { _, _ -> throw SignInException(Trouble.OFFLINE) }
        assertEquals(QuickConnect.End.Failed(Trouble.OFFLINE), run(jellyfin))
        assertEquals(QuickConnect.FAILURES, jellyfin.polls)
    }

    @Test
    fun aCodeThatCannotBeAskedForEndsTheWait() {
        var asked = 0
        val jellyfin = FakeJellyfin({
            asked++
            throw SignInException(Trouble.NOT_FOUND)
        }) { _, _ -> error("never polled") }
        assertEquals(QuickConnect.End.Failed(Trouble.NOT_FOUND), run(jellyfin))
        assertEquals(QuickConnect.FAILURES, asked)
    }

    @Test
    fun aRefusedTokenEndsTheWaitWithItsTrouble() {
        val jellyfin = object : JellyfinSignIn by FakeJellyfin(counted(), { _, _ -> true }) {
            override suspend fun withQuickConnect(base: String, secret: String): Account = throw SignInException(Trouble.SERVER)
        }
        assertEquals(QuickConnect.End.Failed(Trouble.SERVER), run(jellyfin))
    }
}
