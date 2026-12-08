package com.vesper.tv.games

import android.content.Context
import com.vesper.tv.VesperApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** Where a game starts: where it was left (its newest automatic state), its beginning, or a saved moment of Partidas. */
sealed interface StartFrom {
    data object Left : StartFrom
    data object Beginning : StartFrom
    data class Moment(val state: File) : StartFrom
}

data class GameStart(val game: Game, val from: StartFrom)

/** Why a game could not start, said in the hero. */
enum class PlayProblem { NO_ACCESS, NO_CORE, CORE_OFFLINE, CORE_BROKEN, NO_FILE, NOT_OFFERED }

class PlayFailure(val problem: PlayProblem) : IOException(problem.name)

/**
 * What a game needs to start in LibretroDroid: its core's file, its own file (a zip's game unpacked first, as the
 * cartridge cores read no zips; an arcade set stays a zip, which is how FinalBurn Neo reads it), its saves' folder,
 * the cartridge's memory (read back at every start, so the game's own saves are never lost) and the state to load
 * once its first frame is drawn (none from its beginning).
 */
class Launch(val game: Game, val system: GameSystem, val core: File, val rom: File, val saves: File, val sram: ByteArray?,
             val state: ByteArray?, val from: StartFrom)

object Play {
    /** The game's file as its core reads it: a zip's one game unpacked into the cache (one game at a time), else itself. */
    fun romFor(file: File, system: GameSystem, cache: File): File {
        if (Names.extension(file.name) != ".zip" || system.key == "arcade") return file
        val member = Scan.zipGame(file) ?: throw PlayFailure(PlayProblem.NO_FILE)
        val target = File(cache, File(member).name)
        ZipFile(file).use { zip ->
            val entry = zip.getEntry(member) ?: throw PlayFailure(PlayProblem.NO_FILE)
            if (target.isFile && target.length() == entry.size) return target
            cache.mkdirs()
            cache.listFiles()?.forEach { it.delete() }
            val part = File(cache, target.name + ".part")
            zip.getInputStream(entry).use { input -> part.outputStream().use { input.copyTo(it, 1 shl 16) } }
            if (!part.renameTo(target)) throw IOException("not unpacked")
        }
        return target
    }

    /** Everything [start] needs, the core fetched first when it is not on the device yet. */
    suspend fun prepare(context: Context, start: GameStart): Launch {
        val game = start.game
        val system = Systems.BY_KEY[game.system]?.takeIf { it.status == Status.PLAYS && it.core != null }
            ?: throw PlayFailure(PlayProblem.NOT_OFFERED)
        if (GamesKeeper.access.value == Access.MISSING) throw PlayFailure(PlayProblem.NO_ACCESS)
        val file = File(game.path)
        if (!withContext(Dispatchers.IO) { file.isFile }) throw PlayFailure(PlayProblem.NO_FILE)
        val core = try {
            Cores.ensure(context.filesDir, VesperApp.of(context).http, system.core!!)
        } catch (failed: CoreFailure) {
            throw PlayFailure(if (failed.why == CoreState.Why.OFFLINE) PlayProblem.CORE_OFFLINE else PlayProblem.CORE_BROKEN)
        }
        return withContext(Dispatchers.IO) {
            val rom = romFor(file, system, File(context.cacheDir, "games/play"))
            val saves = Saves.folder(GamesKeeper.root(), game.saveKey)
            val state = when (val from = start.from) {
                StartFrom.Left -> Saves.latestAuto(saves)?.state?.readBytes()
                StartFrom.Beginning -> null
                is StartFrom.Moment -> from.state.takeIf { it.isFile }?.readBytes()
            }
            Launch(game, system, core, rom, saves, Saves.readSram(saves), state, start.from)
        }
    }
}
