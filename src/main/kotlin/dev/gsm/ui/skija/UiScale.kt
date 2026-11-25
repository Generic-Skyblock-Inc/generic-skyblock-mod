package dev.gsm.ui.skija

object UiScale {
    private const val REFERENCE_WIDTH = 1920f
    private const val REFERENCE_HEIGHT = 1080f
    private const val REFERENCE_SCALE = 1f

    fun forWindow(pixelWidth: Int, pixelHeight: Int): Float =
        (minOf(pixelWidth / REFERENCE_WIDTH, pixelHeight / REFERENCE_HEIGHT) * REFERENCE_SCALE).coerceAtLeast(1f)
}
