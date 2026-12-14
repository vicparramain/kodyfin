package com.vesper.tv

/**
 * The spike's switches: parts of a screen left out, from the intent's "off" extra (comma-separated),
 * so the bench can tell what a frame costs. Inicio reads "hero", "scrims", "heroinfo", "atmosphere",
 * "pictures" and the like. Set before the screen is composed (MainActivity.take) and read while it composes.
 *
 * Off, these bring back what a frame cost before 14 December 2026, to measure each saving on the TV: "bare" the
 * window's own ground, "groundless" Inicio's ground under its artwork, "sheen" the glass's sheen drawn live,
 * "pagefade" a page's fade through a full-screen buffer, "dimfilter" a sheet's dim as a layer of its own.
 */
object Tuning {
    @Volatile
    var off: Set<String> = emptySet()
        private set

    fun take(extra: String?) {
        off = extra?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
    }

    fun on(part: String): Boolean = part !in off
}
