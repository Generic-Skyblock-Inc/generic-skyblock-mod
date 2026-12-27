package dev.gsm.features.farming

import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.util.stripFormatting

internal object RancherPresetsLogic {
    const val MIN_SPEED = 1
    const val MAX_SPEED = 1000
    const val MAX_PRESETS = 12
    const val MAX_LABEL_LENGTH = 20
    const val BUTTON_HEIGHT = 20
    const val BUTTON_GAP = 2
    const val BUTTON_PADDING = 12
    const val MIN_BUTTON_WIDTH = 72
    const val SIGN_OFFSET_X = 60
    const val SIGN_TOP_Y = 60
    const val SCREEN_MARGIN = 6
    const val DONE_BUTTON_WIDTH = 200
    const val DONE_BUTTON_OFFSET_Y = 144
    const val DONE_BUTTON_GAP = 4

    private const val MIN_CARETS = 6
    private val entryPattern = Regex("""^(.+?)\s*:?\s*(\d+)$""")
    private val defaultCrops = listOf(Crop.WHEAT, Crop.MELON, Crop.MUSHROOM, Crop.CANE, Crop.CACTUS)

    data class Preset(val name: String, val speed: Int) {
        val label: String get() = "$name $speed"
    }

    data class ButtonPlacement(val preset: Preset, val x: Int, val y: Int, val width: Int, val height: Int)

    val defaultPresets: String = defaultCrops.joinToString(", ") { crop ->
        "${crop.displayName} ${FarmingSpeed.optimal(crop, emptyMap())}"
    }

    fun isRancherSign(lines: List<String>): Boolean {
        if (lines.size < 4) return false
        val marker = stripFormatting(lines[1]).trim()
        if (marker.length < MIN_CARETS || !marker.all { it == '^' }) return false
        val line2 = stripFormatting(lines[2]).trim()
        val line3 = stripFormatting(lines[3]).trim()
        return line2.equals("Set your desired", ignoreCase = true) &&
            (line3.equals("speed cap!", ignoreCase = true) || line3.equals("speed cap", ignoreCase = true))
    }

    fun parsePresets(raw: String): List<Preset> {
        val seen = HashSet<String>()
        return buildList {
            for (part in raw.split(',', ';', '\n')) {
                val match = entryPattern.matchEntire(part.trim()) ?: continue
                val name = stripFormatting(match.groupValues[1]).filterNot(Char::isISOControl).trim().take(MAX_LABEL_LENGTH).trim()
                if (name.isEmpty()) continue
                val speed = match.groupValues[2].toIntOrNull()?.takeIf { it in MIN_SPEED..MAX_SPEED } ?: continue
                if (!seen.add(name.lowercase())) continue
                add(Preset(name, speed))
                if (size >= MAX_PRESETS) break
            }
        }
    }

    fun layout(
        presets: List<Preset>,
        screenWidth: Int,
        screenHeight: Int,
        measureWidth: (String) -> Int,
    ): List<ButtonPlacement> {
        if (presets.isEmpty() || screenWidth <= 0 || screenHeight <= 0) return emptyList()
        val desiredX = screenWidth / 2 + SIGN_OFFSET_X
        val maxWidth = (screenWidth - SCREEN_MARGIN - desiredX).coerceAtLeast(0)
        if (maxWidth < 24) return emptyList()
        val widest = presets.maxOf { measureWidth(it.label) } + BUTTON_PADDING
        val width = widest.coerceIn(minOf(MIN_BUTTON_WIDTH, maxWidth), maxWidth)
        val doneRight = screenWidth / 2 + DONE_BUTTON_WIDTH / 2
        val doneTop = screenHeight / 4 + DONE_BUTTON_OFFSET_Y
        val bottomLimit = if (desiredX < doneRight) minOf(screenHeight - SCREEN_MARGIN, doneTop - DONE_BUTTON_GAP)
        else screenHeight - SCREEN_MARGIN
        val step = BUTTON_HEIGHT + BUTTON_GAP
        val availableHeight = bottomLimit - SIGN_TOP_Y
        if (availableHeight < BUTTON_HEIGHT) return emptyList()
        val capacity = (availableHeight + BUTTON_GAP) / step
        return presets.take(capacity).mapIndexed { index, preset ->
            ButtonPlacement(preset, desiredX, SIGN_TOP_Y + index * step, width, BUTTON_HEIGHT)
        }
    }
}
