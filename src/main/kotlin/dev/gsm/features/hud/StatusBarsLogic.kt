package dev.gsm.features.hud

import kotlin.math.roundToInt

internal enum class StatusBarKind(val id: String, val label: String, val icon: String, val fill: Int, val overflow: Int?) {
    HEALTH("health", "Health", "❤", 0xFFE8302A.toInt(), 0xFFFFD21F.toInt()),
    MANA("mana", "Mana", "✎", 0xFF2FD6F0.toInt(), 0xFFB04CFF.toInt()),
    DEFENSE("defense", "Defense", "❈", 0xFF5ED65E.toInt(), null),
    EXPERIENCE("experience", "Experience", "✪", 0xFF7FE33F.toInt(), null),
    SPEED("speed", "Speed", "✦", 0xFFE6E6E6.toInt(), null),
    AIR("air", "Air", "❍", 0xFF7CC8FA.toInt(), null),
    VITALITY("vitality", "Vitality", "♨", 0xFFE07B39.toInt(), null),
}

internal enum class VanillaBar(val label: String) {
    HEARTS("Hearts"),
    HUNGER("Hunger"),
    ARMOR("Armor"),
    AIR("Air"),
    EXPERIENCE("Experience"),
}

internal data class StatusBarReading(val fill: Float, val overflowFill: Float, val value: String, val overflow: String?) {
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
        return StatusBarReading(ratio(base, max), ratio(absorption, max), "$base/$max", absorption.takeIf { it > 0 }?.let { "+$it" })
    }

    fun mana(mana: Int, max: Int, overflow: Int): StatusBarReading? {
        if (max <= 0 || mana < 0) return null
        val extra = overflow.coerceAtLeast(0)
        return StatusBarReading(ratio(mana, max), ratio(extra, max), "$mana/$max", extra.takeIf { it > 0 }?.let { "+$it" })
    }

    fun defense(defense: Int): StatusBarReading? {
        if (defense < 0) return null
        return StatusBarReading(defense / (defense + DEFENSE_HALF_POINT), 0f, "$defense", null)
    }

    fun vitality(vitality: Int, max: Int): StatusBarReading? {
        if (max <= 0 || vitality < 0) return null
        return StatusBarReading(ratio(vitality, max), 0f, "$vitality/$max", null)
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

    private fun ratio(value: Int, max: Int): Float = (value.toFloat() / max).coerceIn(0f, 1f)
}
