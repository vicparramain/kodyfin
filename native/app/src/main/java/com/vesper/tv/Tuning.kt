package com.vesper.tv

/**
 * The spike's switches: parts of a screen left out, from the intent's "off" extra (comma-separated),
 * so the bench can tell what a frame costs. Inicio reads "glow", "border", "scrims", "hero" and
 * "pictures". Set before the screen is composed (MainActivity.take) and read while it composes.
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
