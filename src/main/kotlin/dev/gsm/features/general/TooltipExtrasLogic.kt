package dev.gsm.features.general

import dev.gsm.util.formatShortDuration
import net.minecraft.ChatFormatting
import net.minecraft.nbt.CompoundTag
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.floor

internal object StackingEnchantProgress {
    data class EnchantDef(val id: String, val label: String, val counterKey: String, val unit: String, val thresholds: IntArray)
    data class Progress(val label: String, val nextLevel: Int, val current: Long, val target: Long, val unit: String) {
        fun format(): String {
            val numbers = NumberFormat.getIntegerInstance(Locale.US)
            return "${label.lowercase(Locale.ROOT)} ${romanLevel(nextLevel)}: ${numbers.format(current)}/${numbers.format(target)} $unit"
        }
    }

    private val defs = listOf(
        EnchantDef("expertise", "Expertise", "expertise_kills", "kills", intArrayOf(0, 50, 100, 250, 500, 1_000, 2_500, 5_500, 10_000, 15_000)),
        EnchantDef("compact", "Compact", "compact_blocks", "blocks", intArrayOf(0, 100, 500, 1_500, 5_000, 15_000, 50_000, 150_000, 500_000, 1_000_000)),
        EnchantDef("cultivating", "Cultivating", "farmed_cultivating", "crops", intArrayOf(0, 1_000, 5_000, 25_000, 100_000, 250_000, 1_000_000, 2_500_000, 10_000_000, 25_000_000)),
        EnchantDef("champion", "Champion", "champion_combat_xp", "combat xp", intArrayOf(0, 50_000, 100_000, 250_000, 500_000, 1_000_000, 1_500_000, 2_000_000, 2_500_000, 3_000_000)),
        EnchantDef("hecatomb", "Hecatomb", "hecatomb_s_runs", "s runs", intArrayOf(0, 2, 5, 10, 20, 30, 40, 60, 80, 100)),
        EnchantDef("absorb", "Absorb", "absorb_logs_chopped", "logs", intArrayOf(0, 1_000, 5_000, 25_000, 100_000, 250_000, 1_000_000, 2_500_000, 10_000_000, 25_000_000)),
        EnchantDef("toxophilite", "Toxophilite", "toxophilite_combat_xp", "combat xp", intArrayOf(0, 50_000, 100_000, 250_000, 500_000, 1_000_000, 1_500_000, 2_000_000, 2_500_000, 3_000_000)),
    ).associateBy { it.id }

    private val roman = arrayOf("", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X")

    fun romanLevel(level: Int): String = roman.getOrNull(level) ?: level.toString()

    fun read(custom: CompoundTag): List<Progress> {
        val enchants = custom.getCompound("enchantments").orElse(null) ?: return emptyList()
        return buildList {
            for (name in enchants.keySet()) {
                val def = defs[name.lowercase(Locale.ROOT)] ?: continue
                val level = enchants.getInt(name).orElse(0)
                if (level !in 1 until def.thresholds.size) continue
                val current = readCounter(custom, def.counterKey)
                add(Progress(def.label, level + 1, current, def.thresholds[level].toLong(), def.unit))
            }
        }
    }

    private fun readCounter(custom: CompoundTag, key: String): Long {
        val tag = custom.get(key) ?: return 0L
        val asLong = tag.asLong().orElse(null)
        if (asLong != null) return asLong.coerceAtLeast(0L)
        val asDouble = tag.asDouble().orElse(null)
        if (asDouble != null && asDouble.isFinite()) return floor(asDouble).toLong().coerceAtLeast(0L)
        return 0L
    }
}

internal object EvolvingItemProgress {
    data class Spec(val counterKey: String, val maxSeconds: Long)
    data class Progress(val heldSeconds: Long, val maxSeconds: Long) {
        val remainingSeconds: Long get() = (maxSeconds - heldSeconds).coerceAtLeast(0L)
        val percent: Double get() = (100.0 * heldSeconds / maxSeconds).coerceIn(0.0, 100.0)

        fun format(): String {
            val heldHours = String.format(Locale.US, "%.1f", heldSeconds / 3600.0)
            val maxHours = String.format(Locale.US, "%.1f", maxSeconds / 3600.0)
            val suffix = if (remainingSeconds > 0L) "${formatShortDuration(remainingSeconds)} left" else "max"
            return "age: ${heldHours}h / ${maxHours}h ($suffix)"
        }
    }

    private const val DEFAULT_MAX_SECONDS = 300L * 3600L
    private const val TRAINING_WEIGHTS_MAX_SECONDS = 5500L * 60L

    private val specs = mapOf(
        "DARK_CACAO_TRUFFLE" to Spec("seconds_held", DEFAULT_MAX_SECONDS),
        "MOBY_DUCK" to Spec("seconds_held", DEFAULT_MAX_SECONDS),
        "ROSEWATER_FLASK" to Spec("seconds_held", DEFAULT_MAX_SECONDS),
        "NOT_VERY_MOLDY_BREAD" to Spec("seconds_held", DEFAULT_MAX_SECONDS),
        "DISCRITE" to Spec("rift_discrite_seconds", DEFAULT_MAX_SECONDS),
        "NEW_BOTTLE_OF_JYRRE" to Spec("bottle_of_jyrre_seconds", DEFAULT_MAX_SECONDS),
        "TRAINING_WEIGHTS" to Spec("trainingWeightsHeldTime", TRAINING_WEIGHTS_MAX_SECONDS),
    )

    fun read(id: String, custom: CompoundTag): Progress? {
        val spec = specs[id] ?: return null
        val held = custom.get(spec.counterKey)?.asLong()?.orElse(0L)?.coerceAtLeast(0L) ?: 0L
        return Progress(held, spec.maxSeconds)
    }
}

internal object ExoticArmor {
    enum class Type(val label: String, val color: ChatFormatting) {
        CRYSTAL("crystal", ChatFormatting.AQUA),
        FAIRY("fairy", ChatFormatting.LIGHT_PURPLE),
        OG_FAIRY("og fairy", ChatFormatting.DARK_PURPLE),
        SPOOK("spook", ChatFormatting.RED),
        GLITCHED("glitched", ChatFormatting.BLUE),
        EXOTIC("exotic", ChatFormatting.GOLD),
    }

    private const val WITHER_GLITCHED_AFTER_MS = 1_605_830_400_000L

    private val seymourIds = setOf("VELVET_TOP_HAT", "CASHMERE_JACKET", "SATIN_TROUSERS", "OXFORD_SHOES")
    private val crystalHexes = setOf(
        "1F0030", "46085E", "54146E", "5D1C78", "63237D", "6A2C82", "7E4196", "8E51A6",
        "9C64B3", "A875BD", "B88BC9", "C6A3D4", "D9C1E3", "E5D1ED", "EFE1F5", "FCF3FF",
    )
    private val fairyHexes = setOf(
        "330066", "4C0099", "660033", "660066", "6600CC", "7F00FF", "99004C", "990099",
        "9933FF", "B266FF", "CC0066", "CC00CC", "CC99FF", "E5CCFF", "FF007F", "FF00FF",
        "FF3399", "FF33FF", "FF66B2", "FF66FF", "FF99CC", "FF99FF", "FFCCE5", "FFCCFF",
    )
    private val ogFairyHexes = setOf(
        "FF99FF", "FFCCFF", "E5CCFF", "CC99FF", "CC00CC", "FF00FF", "FF33FF", "FF66FF",
        "B266FF", "9933FF", "7F00FF", "660066", "6600CC", "4C0099", "330066", "990099",
        "660033", "99004C", "CC0066", "FFCCE5", "FF99CC", "FF66B2",
    )
    private val spookHexes = setOf(
        "000000", "070008", "0E000F", "150017", "1B001F", "220027", "29002E", "300036",
        "37003E", "3E0046", "45004D", "4C0055", "52005D", "590065", "60006C", "670074",
        "6E007C", "750084", "7C008B", "830093", "89009B", "9000A3", "9700AA", "993399", "9E00B2",
    )
    private val miscGlitched = mapOf("FFDC51" to "SHARK_SCALE", "F7DA33" to "FROZEN_BLAZE", "606060" to "BAT_PERSON")
    private val witherChestplate = mapOf(
        "E7413C" to "POWER_WITHER_CHESTPLATE",
        "45413C" to "TANK_WITHER_CHESTPLATE",
        "4A14B7" to "SPEED_WITHER_CHESTPLATE",
        "1793C4" to "WISE_WITHER_CHESTPLATE",
        "000000" to "WITHER_CHESTPLATE",
    )
    private val witherLeggings = mapOf(
        "E75C3C" to "POWER_WITHER_LEGGINGS",
        "65605A" to "TANK_WITHER_LEGGINGS",
        "5D2FB9" to "SPEED_WITHER_LEGGINGS",
        "17A8C4" to "WISE_WITHER_LEGGINGS",
        "000000" to "WITHER_LEGGINGS",
    )
    private val witherBoots = mapOf(
        "E76E3C" to "POWER_WITHER_BOOTS",
        "88837E" to "TANK_WITHER_BOOTS",
        "8969C8" to "SPEED_WITHER_BOOTS",
        "1CD4E4" to "WISE_WITHER_BOOTS",
        "000000" to "WITHER_BOOTS",
    )
    private val glitchedHexes = miscGlitched.keys + witherChestplate.keys + witherLeggings.keys + witherBoots.keys
    private val ranchers = setOf("CC5500", "000000")
    private val reaper = setOf("1B1B1B", "FF0000")
    private val adaptiveChest = setOf("3ABE78", "82E3D8", "BFBCB2", "D579FF", "FF4242", "FFC234")
    private val adaptive = setOf("169F57", "2AB5A5", "6E00A0", "BB0000", "BFBCB2", "FFF7E6")

    fun classify(
        id: String,
        rgb: Int,
        expectedHex: String?,
        hasDyeItem: Boolean,
        obtainedMs: Long? = null,
    ): Type? {
        if (expectedHex == null || hasDyeItem) return null
        val hex = String.format(Locale.ROOT, "%06X", rgb and 0xFFFFFF)
        if (hex.equals(expectedHex, ignoreCase = true) || isException(id, hex)) return null
        return when {
            hex in crystalHexes -> Type.CRYSTAL
            hex in fairyHexes -> Type.FAIRY
            hex in ogFairyHexes -> Type.OG_FAIRY
            hex in spookHexes && id.startsWith("FAIRY_") -> Type.SPOOK
            hex in glitchedHexes && isGlitched(id, hex, obtainedMs) -> Type.GLITCHED
            else -> Type.EXOTIC
        }
    }

    private fun isException(id: String, hex: String): Boolean = when {
        id.startsWith("LEATHER") || id == "GHOST_BOOTS" || id in seymourIds -> true
        id.startsWith("RANCHER") -> hex in ranchers
        "ADAPTIVE_CHESTPLATE" in id -> hex in adaptiveChest
        "ADAPTIVE" in id -> hex in adaptive
        "REAPER" in id -> hex in reaper
        "FAIRY" in id -> hex in fairyHexes
        "CRYSTAL" in id -> hex in crystalHexes
        "SPOOK" in id -> hex in spookHexes
        else -> false
    }

    private fun isGlitched(id: String, hex: String, obtainedMs: Long?): Boolean {
        if ("WITHER" in id) {
            if (hex == "000000" && obtainedMs != null && obtainedMs < WITHER_GLITCHED_AFTER_MS) return false
            val table = when {
                "CHESTPLATE" in id -> witherChestplate
                "LEGGINGS" in id -> witherLeggings
                "BOOTS" in id -> witherBoots
                else -> return false
            }
            return hex in table && id in table.values && table[hex] != id
        }
        val prefix = miscGlitched[hex] ?: return false
        return id.startsWith(prefix)
    }
}
