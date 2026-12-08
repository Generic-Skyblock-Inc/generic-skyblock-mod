package dev.gsm.features.dungeons.tracker

import dev.gsm.features.dungeons.CroesusOverlay
import dev.gsm.features.dungeons.DungeonFloor
import dev.gsm.ui.skija.UiTheme

internal object RunHistoryPalette {
    const val PROFIT = CroesusOverlay.PROFIT_COLOR
    const val LOSS = CroesusOverlay.LOSS_COLOR
    const val UNCLAIMED = 0xFFE8B454.toInt()

    private const val ENTRANCE = 0xFF8FCB7A.toInt()
    private const val NORMAL_FLOOR = 0xFF5CB8E6.toInt()
    private const val MASTER_FLOOR = 0xFFF26464.toInt()

    private const val TOP_GRADE = 0xFFF5C542.toInt()
    private val grades = mapOf(
        "S+" to TOP_GRADE,
        "S" to 0xFFE3D08C.toInt(),
        "A" to 0xFFB98CF5.toInt(),
        "B" to 0xFF7FD08A.toInt(),
        "C" to 0xFF6FA8F5.toInt(),
        "D" to 0xFFF08A80.toInt(),
    )

    private val chests = mapOf(
        "Wood" to 0xFFB98A5A.toInt(),
        "Gold" to 0xFFF2C14E.toInt(),
        "Diamond" to 0xFF5CE1E6.toInt(),
        "Emerald" to 0xFF55D98A.toInt(),
        "Obsidian" to 0xFF9B7BEA.toInt(),
        "Bedrock" to 0xFFBFC6D1.toInt(),
    )

    fun floor(floor: DungeonFloor): Int = when {
        floor == DungeonFloor.E -> ENTRANCE
        isMaster(floor) -> MASTER_FLOOR
        else -> NORMAL_FLOOR
    }

    fun floorTitle(floor: DungeonFloor): String = when {
        floor == DungeonFloor.E -> "Entrance"
        isMaster(floor) -> "Master Floor ${floor.name.drop(1)}"
        else -> "Floor ${floor.name.drop(1)}"
    }

    fun grade(grade: String): Int = grades[grade] ?: UiTheme.secondary

    fun isTopGrade(grade: String): Boolean = grade == "S+"

    fun chest(type: String): Int = chests[type] ?: UiTheme.secondary

    fun coins(amount: Double, neutral: Int): Int = when {
        amount > 0 -> PROFIT
        amount < 0 -> LOSS
        else -> neutral
    }

    private fun isMaster(floor: DungeonFloor): Boolean = floor.name.startsWith('M')
}
