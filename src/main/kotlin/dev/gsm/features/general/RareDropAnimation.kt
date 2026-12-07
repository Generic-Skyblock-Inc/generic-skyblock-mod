package dev.gsm.features.general

import dev.gsm.features.general.RareDropParser.Drop
import dev.gsm.features.general.RareDropParser.Tier
import dev.gsm.util.stripFormatting

internal object RareDropAnimation {
    enum class Kind { RNG_DROPS, DUNGEON_DROPS, DYES, TROPHY_FISH }

    data class Effect(
        val kind: Kind,
        val displayName: String,
        val itemIds: List<String>,
        val colorArgb: Int,
        val tierRank: Int,
    )

    data class Priority(val value: Double, val tierRank: Int) : Comparable<Priority> {
        override fun compareTo(other: Priority): Int = compareValuesBy(this, other, Priority::value, Priority::tierRank)
    }

    fun priority(effect: Effect, value: Double?): Priority = Priority(value ?: 0.0, effect.tierRank)

    private const val GOLD_ARGB = 0xFFFFAA00.toInt()
    private const val AQUA_ARGB = 0xFF55FFFF.toInt()

    private val dungeonChestLine = Regex("""^\s{3,}(?!.*:)(?:RARE REWARD!\s+)?(.+)$""")
    private val trophyDiscoveryLine = Regex("""^NEW DISCOVERY:\s+(.+?)\s+DIAMOND$""")
    private val trophyCatchLine = Regex("""^(?:\S+\s+)?TROPHY FISH!\s+You caught\s+(?:an?\s+)?(.+?)\s+DIAMOND\s*[.!]?(?:\s*\(.+\)[.!]?)?$""")

    private val rngItemIds = mapOf(
        "Enchanted Book (Chimera I)" to "ULTIMATE_CHIMERA;1",
        "Fateful Stinger" to "FATEFUL_STINGER",
        "Manti-core" to "MANTI_CORE",
        "Minos Relic" to "MINOS_RELIC",
        "Shimmering Wool" to "SHIMMERING_WOOL",
        "Scythe Blade" to "SCYTHE_BLADE",
        "Shredded Sinew" to "SHARD_OF_THE_SHREDDED",
        "Severed Hand" to "SEVERED_HAND",
        "Warden Heart" to "WARDEN_HEART",
        "Shriveled Wasp" to "SHRIVELED_WASP",
        "Digested Mosquito" to "DIGESTED_MOSQUITO",
        "Ensnared Snail" to "ENSNARED_SNAIL",
        "Primordial Eye" to "PRIMORDIAL_EYE",
        "Overflux Capacitor" to "OVERFLUX_CAPACITOR",
        "End Stone Idol" to "END_STONE_IDOL",
        "Judgement Core" to "JUDGEMENT_CORE",
        "High Class Archfiend Dice" to "HIGH_CLASS_ARCHFIEND_DICE",
        "Prince's Crown Jewel" to "PRINCES_CROWN_JEWEL",
        "Pocket-sized Igloo" to "POCKET_SIZED_IGLOO",
        "Radioactive Vial" to "RADIOACTIVE_VIAL",
        "Tiki Mask" to "TIKI_MASK",
        "Titanoboa Shed" to "TITANOBOA_SHED",
        "Ray of Helios" to "RAY_OF_HELIOS",
    )

    private val dungeonItemIds = mapOf(
        "Recombobulator 3000" to "RECOMBOBULATOR_3000",
        "First Master Star" to "FIRST_MASTER_STAR",
        "Second Master Star" to "SECOND_MASTER_STAR",
        "Spirit Mask" to "SPIRIT_MASK",
        "Third Master Star" to "THIRD_MASTER_STAR",
        "Shadow Fury" to "SHADOW_FURY",
        "Giant's Sword" to "GIANTS_SWORD",
        "Fourth Master Star" to "FOURTH_MASTER_STAR",
        "Necron Dye" to "NECRON_DYE",
        "Dark Claymore" to "DARK_CLAYMORE",
        "Necron's Handle" to "NECRON_HANDLE",
        "Shiny Necron's Handle" to "NECRON_HANDLE",
        "Master Skull - Tier 5" to "MASTER_SKULL_TIER_5",
        "Shadow Warp" to "SHADOW_WARP_SCROLL",
        "Wither Shield" to "WITHER_SHIELD_SCROLL",
        "Implosion" to "IMPLOSION_SCROLL",
        "Fifth Master Star" to "FIFTH_MASTER_STAR",
    )

    private val trophyItemIds = mapOf(
        "Blobfish" to "BLOBFISH_DIAMOND",
        "Flyfish" to "FLYFISH_DIAMOND",
        "Golden Fish" to "GOLDEN_FISH_DIAMOND",
        "Gusher" to "GUSHER_DIAMOND",
        "Karate Fish" to "KARATE_FISH_DIAMOND",
        "Lava Horse" to "LAVA_HORSE_DIAMOND",
        "Mana Ray" to "MANA_RAY_DIAMOND",
        "Moldfin" to "MOLDFIN_DIAMOND",
        "Skeleton Fish" to "SKELETON_FISH_DIAMOND",
        "Slugfish" to "SLUGFISH_DIAMOND",
        "Soul Fish" to "SOUL_FISH_DIAMOND",
        "Steaming Hot Flounder" to "STEAMING_HOT_FLOUNDER_DIAMOND",
        "Sulphur Skitter" to "SULPHUR_SKITTER_DIAMOND",
        "Vanille" to "VANILLE_DIAMOND",
        "Volcanic Stonefish" to "VOLCANIC_STONEFISH_DIAMOND",
        "Obfuscated-1" to "OBFUSCATED_FISH_1_DIAMOND",
        "Obfuscated-2" to "OBFUSCATED_FISH_2_DIAMOND",
        "Obfuscated-3" to "OBFUSCATED_FISH_3_DIAMOND",
        "Obfuscated 1" to "OBFUSCATED_FISH_1_DIAMOND",
        "Obfuscated 2" to "OBFUSCATED_FISH_2_DIAMOND",
        "Obfuscated 3" to "OBFUSCATED_FISH_3_DIAMOND",
        "Common Frog" to "COMMON_FROG_DIAMOND",
        "Exploding Frog" to "EXPLODING_FROG_DIAMOND",
        "Leap Frog" to "LEAP_FROG_DIAMOND",
        "Wetlands Frog" to "WETLANDS_FROG_DIAMOND",
        "Reality Hopper" to "REALITY_HOPPER_DIAMOND",
        "Blessed Frog" to "BLESSED_FROG_DIAMOND",
        "Bullfrog" to "BULLFROG_DIAMOND",
        "Sea Frog" to "SEA_FROG_DIAMOND",
        "Cave Frog" to "CAVE_FROG_DIAMOND",
        "Highlands Frog" to "HIGHLANDS_FROG_DIAMOND",
        "Tree Frog" to "TREE_FROG_DIAMOND",
        "Puddle Jumper" to "PUDDLE_JUMPER_DIAMOND",
    )

    fun classifyDrop(drop: Drop, repoIds: List<String>): Effect {
        val kind = when (drop.tier) {
            Tier.DYE, Tier.LOOTSHARED_DYE -> Kind.DYES
            Tier.RARE_REWARD -> Kind.DUNGEON_DROPS
            else -> Kind.RNG_DROPS
        }
        val preferred = when (kind) {
            Kind.DUNGEON_DROPS -> dungeonItemIds[drop.item]
            Kind.RNG_DROPS -> rngItemIds[drop.item]
            else -> null
        }
        val ids = (listOfNotNull(preferred) + RareDropParser.marketIds(drop, repoIds)).distinct()
        return Effect(kind, drop.displayItem, ids, drop.itemArgb, drop.tier.rank)
    }

    fun parseExtra(rawLine: String): Effect? {
        val line = stripFormatting(rawLine)
        val trimmed = line.trim()
        val discovery = trophyDiscoveryLine.matchEntire(trimmed) ?: trophyCatchLine.matchEntire(trimmed)
        if (discovery != null) {
            val name = discovery.groupValues[1].trim()
            val id = trophyItemIds[name] ?: return null
            return Effect(Kind.TROPHY_FISH, "$name Diamond", listOf(id), AQUA_ARGB, Tier.OUTSTANDING_CATCH.rank)
        }
        val dungeon = dungeonChestLine.matchEntire(line) ?: return null
        val item = dungeon.groupValues[1].trim()
        val id = dungeonItemIds[item] ?: return null
        return Effect(Kind.DUNGEON_DROPS, item, listOf(id), GOLD_ARGB, Tier.RARE_REWARD.rank)
    }
}
