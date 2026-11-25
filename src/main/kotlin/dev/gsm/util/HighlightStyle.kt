package dev.gsm.util

internal enum class HighlightStyle(val label: String) {
    BOX("Box"),
    GLOW("Glow"),
    BOX_AND_GLOW("Box and glow");

    fun drawsBox(canGlow: Boolean): Boolean = this != GLOW || !canGlow

    fun glowColor(color: Int, canGlow: Boolean): Int? = color.takeIf { this != BOX && canGlow }

    companion object {
        val labels = entries.map(HighlightStyle::label)

        fun fromLabel(label: String): HighlightStyle = entries.first { it.label == label }
    }
}
