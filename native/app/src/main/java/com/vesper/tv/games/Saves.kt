package com.vesper.tv.games

import java.io.File
import java.text.Normalizer

/**
 * A game's saves, kept beside the games in Juegos' own folder of Vesper's (Juegos/.vesper/saves/<system>/<game>/),
 * so an uninstall or a new build of Vesper never takes them: the cartridge's own memory ([SRAM], a Pokémon's save,
 * read back at every start, Desde el principio too), the automatic state written as the game is left ([AUTO], and
 * the two before it, so a Desde el principio by mistake loses nothing), and the states Guardar partida writes
 * ([MANUAL], the newest [MANUAL_KEPT]), each with the picture of that moment.
 */
object Saves {
    const val FOLDER = ".vesper"
    const val SRAM = "sram.srm"
    const val AUTO = "auto"
    const val MANUAL = "manual"
    /** The automatic states kept: the newest and the two before it. */
    const val AUTO_KEPT = 3
    const val MANUAL_KEPT = 9
    private const val STATE = ".state"
    private const val PICTURE = ".png"

    /** A game's saves' place under Juegos: its system, then its file's name made plain ("pokemon-edicion-verde-hoja-spain"). */
    fun keyOf(system: String, path: String): String = system + "/" + slug(Names.stem(File(path).name))

    fun slug(text: String): String {
        val plain = Normalizer.normalize(text, Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "")
        return plain.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(80).ifEmpty { "game" }
    }

    fun folder(root: File, key: String): File = File(root, "$FOLDER/saves/$key")

    /** A saved moment: its state, its picture when one was taken, when, and whether Vesper wrote it as the game was left. */
    data class Slot(val state: File, val picture: File?, val at: Long, val auto: Boolean) {
        val name: String get() = state.name.removeSuffix(STATE)
    }

    /** A game's saved moments, the newest first. */
    fun slots(folder: File): List<Slot> = (folder.listFiles() ?: emptyArray())
        .filter { it.isFile && it.name.endsWith(STATE) && (it.name.startsWith(AUTO) || it.name.startsWith(MANUAL)) && it.length() > 0 }
        .map { state ->
            val picture = File(folder, state.name.removeSuffix(STATE) + PICTURE).takeIf { it.isFile }
            Slot(state, picture, state.lastModified(), state.name.startsWith(AUTO))
        }
        .sortedByDescending { it.at }

    /** The state Continuar starts from: the newest automatic one. */
    fun latestAuto(folder: File): Slot? = slots(folder).firstOrNull { it.auto && it.name == AUTO }

    /** When the game was last left (its newest automatic state), or null for a game never played. */
    fun lastPlayed(folder: File): Long? = File(folder, AUTO + STATE).takeIf { it.isFile }?.lastModified()

    fun sram(folder: File): File = File(folder, SRAM)

    /**
     * Writes the automatic state of a game being left, the last two moved along first (auto, auto-1, auto-2):
     * the newest of them is what Continuar loads. [picture] is the moment's PNG, or null when none was taken.
     */
    fun writeAuto(folder: File, state: ByteArray, picture: ByteArray?, now: Long = System.currentTimeMillis()) {
        folder.mkdirs()
        for (index in AUTO_KEPT - 1 downTo 1) {
            val from = if (index == 1) AUTO else "$AUTO-${index - 1}"
            val to = "$AUTO-$index"
            for (ext in listOf(STATE, PICTURE)) {
                val source = File(folder, from + ext)
                val target = File(folder, to + ext)
                if (source.isFile) {
                    target.delete()
                    source.renameTo(target)
                } else if (ext == PICTURE) {
                    target.delete()
                }
            }
        }
        write(File(folder, AUTO + STATE), state, now)
        File(folder, AUTO + PICTURE).delete()
        picture?.let { write(File(folder, AUTO + PICTURE), it, now) }
    }

    /** Guardar partida: a state of its own, the oldest beyond [MANUAL_KEPT] let go. */
    fun writeManual(folder: File, state: ByteArray, picture: ByteArray?, now: Long = System.currentTimeMillis()): Slot {
        folder.mkdirs()
        val name = "$MANUAL-$now"
        val stateFile = File(folder, name + STATE)
        write(stateFile, state, now)
        val pictureFile = picture?.let { File(folder, name + PICTURE).also { file -> write(file, it, now) } }
        slots(folder).filter { !it.auto }.drop(MANUAL_KEPT).forEach { old ->
            old.state.delete()
            old.picture?.delete()
        }
        return Slot(stateFile, pictureFile, now, auto = false)
    }

    /** The cartridge's own memory, written whole or not at all. */
    fun writeSram(folder: File, data: ByteArray) {
        if (data.isEmpty()) return
        folder.mkdirs()
        write(sram(folder), data, System.currentTimeMillis())
    }

    fun readSram(folder: File): ByteArray? = sram(folder).takeIf { it.isFile && it.length() > 0 }?.readBytes()

    /** A file written beside itself first and moved into place, so a stop halfway leaves the last one whole. */
    private fun write(target: File, data: ByteArray, at: Long) {
        val part = File(target.parentFile, target.name + ".part")
        part.writeBytes(data)
        if (!part.renameTo(target)) {
            target.delete()
            if (!part.renameTo(target)) throw java.io.IOException("not written: ${target.name}")
        }
        target.setLastModified(at)
    }
}
