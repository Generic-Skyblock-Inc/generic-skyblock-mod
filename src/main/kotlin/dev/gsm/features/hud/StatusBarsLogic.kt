package dev.gsm.features.hud

import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatInteger
import kotlin.math.roundToInt

internal enum class StatusBarKind(val id: String, val label: String, val fill: Int, val overflow: Int?, val symbol: String? = null) {
    HEALTH("health", "Health", 0xFFD8433D.toInt(), 0xFFE0A526.toInt(), "❤"),
    MANA("mana", "Mana", 0xFF2C93D6.toInt(), 0xFF8B5CE0.toInt(), "✎"),
    DEFENSE("defense", "Defense", 0xFF3FA34D.toInt(), null, "❈"),
    EXPERIENCE("experience", "Experience", 0xFF7DA82B.toInt(), null),
    SPEED("speed", "Speed", 0xFF8E99A6.toInt(), null, "✦"),
    AIR("air", "Air", 0xFF3FA9A9.toInt(), null, "air"),
    VITALITY("vitality", "Vitality", 0xFFD0702F.toInt(), null, "♨"),
}

internal enum class VanillaBar(val label: String) {
    HEARTS("Hearts"),
    HUNGER("Hunger"),
    ARMOR("Armor"),
    AIR("Air"),
    EXPERIENCE("Experience"),
}

internal enum class TextStat(val label: String) {
    HEALTH("Health"),
    DEFENSE("Defense"),
    MANA("Mana"),
    VITALITY("Vitality"),
}

internal data class StatusBarReading(
    val fill: Float, val overflowFill: Float, val value: String, val overflow: String?, val shortValue: String = value,
) {
    init {
        require(fill in 0f..1f && overflowFill in 0f..1f) { "Bar fill out of range" }
    }
}

internal object StatusBarsLogic {
    private const val SPEED_CAP = 400
    private const val RAISED_SPEED_CAP = 500
    private const val DEFENSE_HALF_POINT = 100f
    private const val SPRINT_MULTIPLIER = 1.3f

    fun health(health: Int, max: Int): StatusBarReading? {
        if (max <= 0 || health < 0) return null
        val base = minOf(health, max)
        val absorption = health - base
        return StatusBarReading(ratio(base, max), ratio(absorption, max), amount(base, max), bonus(absorption), formatInteger(base))
    }

    fun mana(mana: Int, max: Int, overflow: Int): StatusBarReading? {
        if (max <= 0 || mana < 0) return null
        val extra = overflow.coerceAtLeast(0)
        return StatusBarReading(ratio(mana, max), ratio(extra, max), amount(mana, max), bonus(extra), formatInteger(mana))
    }

    fun defense(defense: Int): StatusBarReading? {
        if (defense < 0) return null
        return StatusBarReading(defense / (defense + DEFENSE_HALF_POINT), 0f, formatInteger(defense), null)
    }

    fun vitality(vitality: Int, max: Int): StatusBarReading? {
        if (max <= 0 || vitality < 0) return null
        return StatusBarReading(ratio(vitality, max), 0f, amount(vitality, max), null, formatInteger(vitality))
    }

    fun effectiveHealth(health: Int, defense: Int): Long? {
        if (health < 0 || defense < 0) return null
        return health.toLong() * (DEFENSE_HALF_POINT.toLong() + defense) / DEFENSE_HALF_POINT.toLong()
    }

    fun experience(level: Int, progress: Float): StatusBarReading =
        StatusBarReading(progress.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 0f, 0f, "${level.coerceAtLeast(0)}", null)

    fun speed(movementSpeed: Float, sprinting: Boolean): StatusBarReading? {
        if (!movementSpeed.isFinite() || movementSpeed < 0f) return null
        val walking = if (sprinting) movementSpeed / SPRINT_MULTIPLIER else movementSpeed
        val speed = (walking * 1000).roundToInt()
        val cap = if (speed > SPEED_CAP) RAISED_SPEED_CAP else SPEED_CAP
        return StatusBarReading(ratio(speed, cap), 0f, "$speed", null)
    }

    fun air(air: Int, max: Int): StatusBarReading? {
        if (max <= 0) return null
        val clamped = air.coerceIn(0, max)
        return StatusBarReading(ratio(clamped, max), 0f, "${clamped * 100 / max}%", null)
    }

    fun valueSpans(
        reading: StatusBarReading, symbol: String?, color: Int, overflowColor: Int?, width: Int, measure: (String) -> Int,
    ): List<HudSpan> {
        fun spans(value: String, bonus: String?) = listOfNotNull(
            HudSpan(value, if (symbol == null) color else HudText.VALUE),
            bonus?.let { HudSpan(" $it", overflowColor ?: HudText.VALUE) },
            symbol?.let { HudSpan(" $it", color) },
        )
        val choices = listOf(spans(reading.value, reading.overflow), spans(reading.shortValue, reading.overflow), spans(reading.shortValue, null))
        return choices.firstOrNull { choice -> choice.sumOf { measure(it.text) } <= width } ?: choices.last()
    }

    private fun amount(current: Int, max: Int): String = "${formatInteger(current)}/${formatInteger(max)}"

    private fun bonus(extra: Int): String? = extra.takeIf { it > 0 }?.let { "+${formatInteger(it)}" }

    private fun ratio(value: Int, max: Int): Float = (value.toFloat() / max).coerceIn(0f, 1f)
}
