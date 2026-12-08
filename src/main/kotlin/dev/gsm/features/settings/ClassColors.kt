package dev.gsm.features.settings

import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.DungeonClass

@GsmFeature
internal object ClassColors : Feature(
    "dungeon_class_colors", "Class Colors", "colors for each dungeon class", Category.SETTINGS,
    setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true, toggleable = false,
) {
    private val archer = color("archer_color", "Archer", DungeonClass.ARCHER.defaultColor, alpha = false)
    private val berserk = color("berserk_color", "Berserk", DungeonClass.BERSERK.defaultColor, alpha = false)
    private val mage = color("mage_color", "Mage", DungeonClass.MAGE.defaultColor, alpha = false)
    private val healer = color("healer_color", "Healer", DungeonClass.HEALER.defaultColor, alpha = false)
    private val tank = color("tank_color", "Tank", DungeonClass.TANK.defaultColor, alpha = false)

    val revision: Long get() = configRevision.value

    fun colorOf(dungeonClass: DungeonClass): Int = when (dungeonClass) {
        DungeonClass.ARCHER -> archer.value
        DungeonClass.BERSERK -> berserk.value
        DungeonClass.MAGE -> mage.value
        DungeonClass.HEALER -> healer.value
        DungeonClass.TANK -> tank.value
    } and 0x00FFFFFF
}
