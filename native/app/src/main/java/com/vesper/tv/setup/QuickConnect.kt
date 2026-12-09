package com.vesper.tv.setup

import kotlinx.coroutines.CancellationException

/**
 * Quick Connect's wait on the TV (Jellyfin's own way in for a TV: docs/redesign Asistente): a code from Jellyfin, shown
 * until someone signed in approves it on the phone or the computer (Jellyfin › Ajustes › Quick Connect), asked about every
 * [POLL_MS]; approved, the token. Jellyfin forgets a request [CODE_LIFE_MS] after making it: the code then gives way to
 * another by itself ("luego sale otro solo"), [RENEWALS] times at most (an hour), and then the wait ends ([End.TooLong]).
 * A network that fails a moment is waited out ([FAILURES] in a row end it). Nothing is logged here.
 */
class QuickConnect(
    private val api: JellyfinSignIn,
    private val base: String,
    private val now: () -> Long,
    private val pause: suspend (Long) -> Unit,
) {
    /** What the TV shows meanwhile. */
    sealed interface State {
        /** Asking Jellyfin for a code. */
        data object Asking : State

        /** The code to type on the phone, until [expiresAt] ([now]'s clock); [trouble] while Jellyfin does not answer. */
        data class Waiting(val code: String, val expiresAt: Long, val trouble: Boolean = false) : State
    }

    /** How the wait ended. */
    sealed interface End {
        data class SignedIn(val account: Account) : End

        /** Quick Connect is off on this server: the user name and password instead. */
        data object Off : End

        data class Failed(val trouble: Trouble) : End

        /** No one approved a code for an hour. */
        data object TooLong : End
    }

    suspend fun run(show: (State) -> Unit): End {
        var renewals = 0
        while (true) {
            show(State.Asking)
            val quick = when (val asked = ask { api.initiate(base) }) {
                is Asked.Failed -> return End.Failed(asked.trouble)
                is Asked.Got -> asked.value
            } ?: return End.Off
            val expires = now() + CODE_LIFE_MS
            show(State.Waiting(quick.code, expires))
            var failures = 0
            var gone = false
            while (!gone) {
                pause(POLL_MS)
                if (now() >= expires) break
                val approved = try {
                    api.approved(base, quick.secret)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failed: Exception) {
                    failures++
                    if (failures >= FAILURES) return End.Failed(troubleOf(failed))
                    show(State.Waiting(quick.code, expires, trouble = true))
                    continue
                }
                if (failures > 0) show(State.Waiting(quick.code, expires))
                failures = 0
                when (approved) {
                    null -> gone = true
                    false -> Unit
                    true -> return try {
                        End.SignedIn(api.withQuickConnect(base, quick.secret))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failed: Exception) {
                        End.Failed(troubleOf(failed))
                    }
                }
            }
            renewals++
            if (renewals > RENEWALS) return End.TooLong
        }
    }

    private sealed interface Asked {
        data class Got(val value: QuickCode?) : Asked
        data class Failed(val trouble: Trouble) : Asked
    }

    /** Jellyfin's code, asked again after a moment while the network fails, [FAILURES] times at most. */
    private suspend fun ask(request: suspend () -> QuickCode?): Asked {
        var failures = 0
        while (true) {
            try {
                return Asked.Got(request())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                failures++
                if (failures >= FAILURES) return Asked.Failed(troubleOf(failed))
                pause(POLL_MS)
            }
        }
    }

    private fun troubleOf(failed: Exception): Trouble =
        (failed as? SignInException)?.trouble ?: SignInClient.troubleOf(failed)

    companion object {
        /** How often Jellyfin is asked whether the code was approved: as its own apps ask. */
        const val POLL_MS = 5_000L
        /** Jellyfin's life for a Quick Connect request (QuickConnectManager: ten minutes). */
        const val CODE_LIFE_MS = 10 * 60_000L
        /** New codes after the first before the wait ends: an hour in all. */
        const val RENEWALS = 5
        /** Failed requests in a row that end the wait: half a minute without Jellyfin. */
        const val FAILURES = 6
    }
}
