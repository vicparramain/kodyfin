package com.kodyfin.home.kodi

/**
 * Kodyfin's look as its colour theme names it (Kodi's Skin.CurrentColourTheme or
 * lookandfeel.skincolors): a mirror of kodyfin.palette's modes, accents and theme names, so the
 * overlay over Google TV's home draws Kodyfin's start-up picture in the household's own colours.
 * Pure, so tests check it against kodyfin.palette's table.
 */
data class KodyfinLook(val mode: String, val accent: String, val ground: Int, val text: Int, val accentColour: Int) {
    companion object {
        const val THEME_LABEL = "Skin.CurrentColourTheme"
        private val MODES = listOf("dark", "black", "light")
        private val SUFFIX = mapOf("black" to " on black", "light" to " on white")

        // kodyfin.palette: the page's ground and text in each mode, and each accent in each mode
        private val GROUND = mapOf("dark" to 0xFF0A0B0E, "black" to 0xFF000000, "light" to 0xFFEDEFF3)
        private val TEXT = mapOf("dark" to 0xFFF4F5F7, "black" to 0xFFF4F5F7, "light" to 0xFF111318)
        private val ACCENTS = linkedMapOf(
            "mint" to listOf("5EE6B8", "5EE6B8", "0B9772"),
            "blue" to listOf("6CB6FF", "6CB6FF", "3F89CF"),
            "lavender" to listOf("B49CFF", "B49CFF", "8E75D4"),
            "amber" to listOf("FFC15C", "FFC15C", "B17A04"),
            "coral" to listOf("FF8A70", "FF8A70", "D4634B"),
            "pink" to listOf("FF8AC8", "FF8AC8", "CE5E9B"),
            "lime" to listOf("B6E35A", "B6E35A", "6D9100"),
            "neutral" to listOf("D8DCE3", "D8DCE3", "3B4049"),
        )

        val DEFAULT = of(null)

        /** palette.parse_theme: "Lavender" is dark, "Lavender on black" black, "on white" light; anything else the default. */
        fun of(theme: String?): KodyfinLook {
            var name = (theme ?: "").trim()
            if (name.lowercase().endsWith(".xml")) name = name.dropLast(4)
            val lowered = name.lowercase()
            var mode = "dark"
            var accent = "mint"
            val suffixed = SUFFIX.entries.firstOrNull { (_, suffix) ->
                lowered.endsWith(suffix) && lowered.dropLast(suffix.length) in ACCENTS
            }
            if (suffixed != null) {
                mode = suffixed.key
                accent = lowered.dropLast(suffixed.value.length)
            } else if (lowered in ACCENTS) {
                accent = lowered
            }
            val colour = ACCENTS.getValue(accent)[MODES.indexOf(mode)].toLong(16) or 0xFF000000
            return KodyfinLook(mode, accent, GROUND.getValue(mode).toInt(), TEXT.getValue(mode).toInt(), colour.toInt())
        }
    }
}
