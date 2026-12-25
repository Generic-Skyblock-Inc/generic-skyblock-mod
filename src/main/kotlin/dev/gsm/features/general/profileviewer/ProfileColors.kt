package dev.gsm.features.general.profileviewer

import dev.gsm.core.skyblock.SkyBlockRarity
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ColorUtil
import java.util.Locale

internal object ProfileColors {
    const val MAXED_GOLD = 0xFFE6B84C.toInt()
    const val COIN_GOLD = 0xFFF2C14E.toInt()
    const val ACTIVE_GREEN = 0xFF5DD39E.toInt()
    const val MITHRIL = 0xFF4FD1C5.toInt()
    const val GEMSTONE = 0xFFEA7BD2.toInt()
    const val GLACITE = 0xFF7CC6FE.toInt()
    const val CRIMSON = 0xFFE86A58.toInt()

    private val rarities = mapOf(
        SkyBlockRarity.COMMON to 0xFFD8DCE3.toInt(),
        SkyBlockRarity.UNCOMMON to 0xFF55E06A.toInt(),
        SkyBlockRarity.RARE to 0xFF5B8CFF.toInt(),
        SkyBlockRarity.EPIC to 0xFFB668F7.toInt(),
        SkyBlockRarity.LEGENDARY to 0xFFF5B335.toInt(),
        SkyBlockRarity.MYTHIC to 0xFFF472D0.toInt(),
        SkyBlockRarity.DIVINE to 0xFF5CE1E6.toInt(),
        SkyBlockRarity.SPECIAL to 0xFFF26464.toInt(),
        SkyBlockRarity.VERY_SPECIAL to 0xFFF26464.toInt(),
        SkyBlockRarity.ULTIMATE to 0xFFEF5350.toInt(),
        SkyBlockRarity.ADMIN to 0xFFE53935.toInt(),
    )

    fun rarity(name: String?): Int? = name?.trim()?.uppercase(Locale.ROOT)
        ?.let { SkyBlockRarity.ofLabel(it) ?: SkyBlockRarity.ofName(it) }
        ?.let(rarities::get)

    fun rarityOrDefault(name: String?): Int = rarity(name) ?: UiTheme.secondary

    fun slotFill(rarity: String?, hovered: Boolean): Int {
        val base = rarity(rarity) ?: return if (hovered) UiTheme.hover else UiTheme.input
        return ColorUtil.withAlpha(base, if (hovered) 0x3A else 0x22)
    }

    fun slotBorder(rarity: String?, hovered: Boolean): Int {
        val base = rarity(rarity) ?: return if (hovered) UiTheme.edge else UiTheme.outline
        return ColorUtil.withAlpha(base, if (hovered) 0xDD else 0x7A)
    }

    fun skyBlockLevel(level: Double): Int = when {
        level >= 440 -> 0xFFC93B3B.toInt()
        level >= 400 -> 0xFFF26464.toInt()
        level >= 360 -> 0xFFF5B335.toInt()
        level >= 320 -> 0xFFB668F7.toInt()
        level >= 280 -> 0xFFF472D0.toInt()
        level >= 240 -> 0xFF5B8CFF.toInt()
        level >= 200 -> 0xFF3FB8C7.toInt()
        level >= 160 -> 0xFF5CE1E6.toInt()
        level >= 120 -> 0xFF39A96B.toInt()
        level >= 80 -> 0xFF55E06A.toInt()
        level >= 40 -> 0xFFECEDEF.toInt()
        else -> 0xFF9EA4B0.toInt()
    }

    fun skill(skill: Skill): Int = when (skill) {
        Skill.FARMING -> 0xFF70C95A.toInt()
        Skill.MINING -> 0xFF58B9D6.toInt()
        Skill.COMBAT -> 0xFFE86363.toInt()
        Skill.FORAGING -> 0xFF47B881.toInt()
        Skill.FISHING -> 0xFF4F9CF9.toInt()
        Skill.ENCHANTING -> 0xFF9F7AEA.toInt()
        Skill.ALCHEMY -> 0xFFE86DA8.toInt()
        Skill.TAMING -> 0xFFEFA94A.toInt()
        Skill.CARPENTRY -> 0xFFD4A373.toInt()
        Skill.HUNTING -> 0xFF3BC4A6.toInt()
        Skill.RUNECRAFTING -> 0xFFC978F2.toInt()
        Skill.SOCIAL -> 0xFFF08A5D.toInt()
    }

    fun slayer(slayer: Slayer): Int = when (slayer) {
        Slayer.ZOMBIE -> 0xFF63C76A.toInt()
        Slayer.SPIDER -> 0xFFE05A5A.toInt()
        Slayer.WOLF -> 0xFFE8B454.toInt()
        Slayer.ENDERMAN -> 0xFFA86BF5.toInt()
        Slayer.BLAZE -> 0xFFF28B44.toInt()
        Slayer.VAMPIRE -> 0xFFE65C8A.toInt()
    }

    fun dungeonClass(dungeonClass: DungeonClass): Int = when (dungeonClass) {
        DungeonClass.HEALER -> 0xFFF285B8.toInt()
        DungeonClass.MAGE -> 0xFF56CCF2.toInt()
        DungeonClass.BERSERK -> 0xFFEB5757.toInt()
        DungeonClass.ARCHER -> 0xFFF2994A.toInt()
        DungeonClass.TANK -> 0xFF6FCF97.toInt()
    }

    fun networthCategory(label: String): Int = when (label.lowercase(Locale.ROOT)) {
        "purse" -> 0xFFF2C14E.toInt()
        "bank" -> 0xFFE89E3C.toInt()
        "armor" -> 0xFF5B8CFF.toInt()
        "equipment" -> 0xFF9F7AEA.toInt()
        "inventory" -> 0xFF58B9D6.toInt()
        "wardrobe" -> 0xFF63C76A.toInt()
        "ender chest" -> 0xFFB668F7.toInt()
        "backpacks" -> 0xFF47B881.toInt()
        "accessories" -> 0xFFF472D0.toInt()
        "pets" -> 0xFF5CE1E6.toInt()
        "sacks" -> 0xFFD4A373.toInt()
        "vault" -> 0xFF9EA4B0.toInt()
        "personal bank" -> 0xFFD6A94A.toInt()
        "equipment sets" -> 0xFF8291F2.toInt()
        "bags" -> 0xFFEFA94A.toInt()
        "museum" -> 0xFFE86D6D.toInt()
        "essence" -> 0xFF4FD1C5.toInt()
        "hunting box" -> 0xFFA3C95B.toInt()
        "forge" -> 0xFFE0784A.toInt()
        else -> UiTheme.accent
    }

    fun gameMode(mode: String?): Int = when (mode?.lowercase(Locale.ROOT)) {
        "ironman" -> 0xFFC5CDD8.toInt()
        "island", "stranded" -> 0xFF55E06A.toInt()
        "bingo" -> 0xFF5CE1E6.toInt()
        else -> UiTheme.secondary
    }
}
