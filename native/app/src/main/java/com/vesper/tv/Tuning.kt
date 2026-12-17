package com.vesper.tv

/**
 * The spike's switches: parts of a screen left out, from the intent's "off" extra (comma-separated),
 * so the bench can tell what a frame costs. Inicio reads "hero", "scrims", "heroinfo", "atmosphere",
 * "pictures" and the like. Set before the screen is composed (MainActivity.take) and read while it composes.
 *
 * Off, these bring back what a frame cost before 14 December 2026, to measure each saving on the TV: "bare" the
 * window's own ground, "groundless" Inicio's ground under its artwork, "sheen" the glass's sheen drawn live,
 * "pagefade" a page's fade through a full-screen buffer, "dimfilter" a sheet's dim as a layer of its own, "stillglass"
 * Ajustes' glass drawn live in every frame, "dotlayer" Inicio's dots drawn in the node they lie in; and before 17
 * December, "sheetlayer" Ajustes' sheet and the dialogs' cards drawn live as they grow, "iniciolayer" Inicio drawn whole
 * in every frame of a page's fade over it, "docklayer" the dock's tiles faded through a buffer each in every frame,
 * "aheadpage" Ajustes composed only as it opens, not while the focus rests on its button. And to leave a piece
 * out, to measure what it costs: Ajustes' "artunder" (the artwork under the sheet), "sheetglass" (the sheet's glass),
 * "railfade" (the rail's fading ends and their layer) and "pane" (the pane's rows). The dev provider's "tuning" sets
 * them while Vesper runs: a screen takes them as it is next composed (Ajustes each time it opens), with no restart of
 * the one on show.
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
