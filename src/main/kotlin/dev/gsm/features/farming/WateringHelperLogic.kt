package dev.gsm.features.farming

import dev.gsm.ui.hud.HudText

internal object WateringHelperLogic {
    data class Run(val text: String, val rgb: Int?)
    data class WaterLevel(val filled: Int, val total: Int)

    const val WATERING_CAN_KEY = "water_level"
    private const val BAR = '|'
    private val emptyColors = setOf(0xAAAAAA, 0x555555)

    fun level(runs: List<Run>): WaterLevel? {
        val text = runs.joinToString("") { it.text }
        if (text.isEmpty() || text.any { it != BAR }) return null
        val filled = runs.filter { it.rgb !in emptyColors }.sumOf { it.text.length }
        return WaterLevel(filled, text.length)
    }

    fun label(level: WaterLevel): String = "water ${level.filled}/${level.total}"

    fun color(level: WaterLevel): Int {
        val fraction = level.filled.toDouble() / level.total
        return when {
            fraction < LOW -> HudText.RED
            fraction < HIGH -> HudText.YELLOW
            else -> HudText.AQUA
        }
    }

    private const val LOW = 0.34
    private const val HIGH = 0.67
}
