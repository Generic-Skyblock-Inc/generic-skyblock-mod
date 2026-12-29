package dev.gsm.features.hud

import dev.gsm.features.combat.SlayerBossLogic.Family
import dev.gsm.util.JsonFiles
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.expm1
import kotlin.math.ln1p

internal enum class DyeActivity(val label: String) {
    FISHING("fishing"),
    MINING("mining"),
    FARMING("farming"),
    FORAGING("foraging"),
    COMBAT("combat"),
    SLAYER("slayer"),
    DUNGEONS("dungeons"),
    EVENT("event"),
}

internal data class DyeDefinition(
    val id: String,
    val displayName: String,
    val baseDenominator: Double,
    val color: Int,
    val source: String,
    val activity: DyeActivity,
    val usesMagicFind: Boolean = true,
    val tierDenominators: List<Double> = emptyList(),
)

internal object DyeCatalog {
    private val BOSS_TIERS = listOf(2_500_000.0, 1_000_000.0, 500_000.0, 250_000.0, 100_000.0)
    private val BLOODFIEND_TIERS = listOf(25_000.0, 20_000.0, 15_000.0, 10_000.0, 5_000.0)

    val entries: List<DyeDefinition> = listOf(
        DyeDefinition("aquamarine", "Aquamarine Dye", 10_000_000.0, 0xFF7FFFD4.toInt(), "water sea creatures", DyeActivity.FISHING),
        DyeDefinition("iceberg", "Iceberg Dye", 5_000_000.0, 0xFF71A6D2.toInt(), "winter sea creatures", DyeActivity.FISHING),
        DyeDefinition("carmine", "Carmine Dye", 5_000_000.0, 0xFF960018.toInt(), "lava sea creatures", DyeActivity.FISHING),
        DyeDefinition("nadeshiko", "Nadeshiko Dye", 8_000_000.0, 0xFFF6ADC6.toInt(), "trophy fishing", DyeActivity.FISHING, usesMagicFind = false),
        DyeDefinition("bone", "Bone Dye", 3_000_000.0, 0xFFE3DAC9.toInt(), "skeleton mobs", DyeActivity.COMBAT),
        DyeDefinition("celeste", "Celeste Dye", 250_000.0, 0xFFB2FFFF.toInt(), "sven packmaster", DyeActivity.SLAYER, tierDenominators = BOSS_TIERS),
        DyeDefinition("cyclamen", "Cyclamen Dye", 1_000_000.0, 0xFFF56FA1.toInt(), "mushroom cows", DyeActivity.COMBAT),
        DyeDefinition("flame", "Flame Dye", 250_000.0, 0xFFE25822.toInt(), "inferno demonlord", DyeActivity.SLAYER, tierDenominators = BOSS_TIERS),
        DyeDefinition("midnight", "Midnight Dye", 500_000.0, 0xFF191970.toInt(), "spooky mobs", DyeActivity.EVENT),
        DyeDefinition("pearlescent", "Pearlescent Dye", 1_000_000.0, 0xFF115555.toInt(), "endermen and zealots", DyeActivity.COMBAT),
        DyeDefinition("matcha", "Matcha Dye", 250_000.0, 0xFF74A12E.toInt(), "revenant horror", DyeActivity.SLAYER, tierDenominators = BOSS_TIERS),
        DyeDefinition("brick_red", "Brick Red Dye", 250_000.0, 0xFFCB4154.toInt(), "tarantula broodfather", DyeActivity.SLAYER, tierDenominators = BOSS_TIERS),
        DyeDefinition("byzantium", "Byzantium Dye", 250_000.0, 0xFF702963.toInt(), "voidgloom seraph", DyeActivity.SLAYER, tierDenominators = BOSS_TIERS),
        DyeDefinition("sangria", "Sangria Dye", 10_000.0, 0xFF92000A.toInt(), "riftstalker bloodfiend", DyeActivity.SLAYER, tierDenominators = BLOODFIEND_TIERS),
        DyeDefinition("livid", "Livid Dye", 2_500.0, 0xFFCEB7AA.toInt(), "f5 and m5 chests", DyeActivity.DUNGEONS, usesMagicFind = false),
        DyeDefinition("necron", "Necron Dye", 2_500.0, 0xFFE7413C.toInt(), "f7 and m7 chests", DyeActivity.DUNGEONS, usesMagicFind = false),
        DyeDefinition("secret", "Secret Dye", 10_000_000.0, 0xFF7D7D7D.toInt(), "dungeon secrets", DyeActivity.DUNGEONS, usesMagicFind = false),
        DyeDefinition("emerald", "Emerald Dye", 8_000_000.0, 0xFF50C878.toInt(), "mining emerald ore", DyeActivity.MINING, usesMagicFind = false),
        DyeDefinition("fossil", "Fossil Dye", 100_000.0, 0xFF866F12.toInt(), "fossil excavator", DyeActivity.MINING, usesMagicFind = false),
        DyeDefinition("frostbitten", "Frostbitten Dye", 250_000.0, 0xFF09D8EB.toInt(), "glacite corpses", DyeActivity.MINING, usesMagicFind = false),
        DyeDefinition("copper", "Copper Dye", 50_000.0, 0xFFB87333.toInt(), "garden visitors", DyeActivity.FARMING, usesMagicFind = false),
        DyeDefinition("dung", "Dung Dye", 200_000.0, 0xFF4F2A2A.toInt(), "garden pests", DyeActivity.FARMING),
        DyeDefinition("wild_strawberry", "Wild Strawberry Dye", 150_000_000.0, 0xFFFF43A4.toInt(), "breaking crops", DyeActivity.FARMING, usesMagicFind = false),
        DyeDefinition("mango", "Mango Dye", 10_000_000.0, 0xFFF4BB44.toInt(), "foraging logs", DyeActivity.FORAGING, usesMagicFind = false),
        DyeDefinition("holly", "Holly Dye", 200_000.0, 0xFF3C6746.toInt(), "winter gifts", DyeActivity.EVENT, usesMagicFind = false),
        DyeDefinition("chocolate", "Chocolate Dye", 1_000_000.0, 0xFF7B3F00.toInt(), "hoppity eggs", DyeActivity.EVENT, usesMagicFind = false),
        DyeDefinition("nyanza", "Nyanza Dye", 250_000.0, 0xFFE9FFDB.toInt(), "commissions", DyeActivity.MINING, usesMagicFind = false),
        DyeDefinition("oasis", "Oasis Dye", 1_000_000.0, 0xFF3BB9FF.toInt(), "oasis fishing", DyeActivity.FISHING),
        DyeDefinition("periwinkle", "Periwinkle Dye", 1_000_000.0, 0xFFCCCCFF.toInt(), "runic mobs", DyeActivity.COMBAT),
    )

    val slayerDyes: Map<Family, String> = mapOf(
        Family.REVENANT to "matcha", Family.TARANTULA to "brick_red", Family.SVEN to "celeste",
        Family.VOIDGLOOM to "byzantium", Family.INFERNO to "flame", Family.BLOODFIEND to "sangria",
    )

    val byId: Map<String, DyeDefinition> = entries.associateBy(DyeDefinition::id)

    private val byName: Map<String, DyeDefinition> = entries.associateBy { it.displayName.lowercase() }

    fun find(query: String): DyeDefinition? {
        val clean = query.trim().lowercase()
        if (clean.isEmpty()) return null
        return byId[clean]
            ?: byName[clean]
            ?: byName["$clean dye"]
            ?: entries.firstOrNull { it.id.contains(clean) || it.displayName.lowercase().contains(clean) }
    }

    fun effectiveDenominator(
        dye: DyeDefinition,
        magicFind: Double,
        vincent2x: Boolean = false,
        overbloom: Boolean = false,
        tier: Int? = null,
    ): Double {
        val mfFactor = if (dye.usesMagicFind) 1.0 + (magicFind.coerceAtLeast(0.0) / 100.0) else 1.0
        val vincentFactor = if (vincent2x) 2.0 else 1.0
        val overbloomFactor = if (overbloom) 1.5 else 1.0
        val denominator = tier?.let { dye.tierDenominators.getOrNull(it - 1) } ?: dye.baseDenominator
        return (denominator / (mfFactor * vincentFactor * overbloomFactor)).coerceAtLeast(1.0)
    }

    fun cumulativeChance(rolls: Long, effectiveDenominator: Double): Double {
        if (rolls <= 0L || effectiveDenominator <= 0.0) return 0.0
        if (effectiveDenominator <= 1.0) return 1.0
        return (-expm1(rolls.toDouble() * ln1p(-1.0 / effectiveDenominator))).coerceIn(0.0, 1.0)
    }

    fun chance(progress: DyeProgress, denominator: (Int?) -> Double): Double {
        val untiered = progress.rolls - progress.tierRolls.values.sum()
        val groups = progress.tierRolls.map { (tier, rolls) -> cumulativeChance(rolls, denominator(tier)) }
        return groups.fold(cumulativeChance(untiered, denominator(null))) { total, chance -> total + chance - total * chance }
    }

    fun formatDenominator(denom: Double): String = when {
        denom >= 1_000_000.0 -> "${"%.2f".format(java.util.Locale.US, denom / 1_000_000.0)}M"
        denom >= 1_000.0 -> "${"%.1f".format(java.util.Locale.US, denom / 1_000.0)}K"
        else -> "${denom.toLong()}"
    }
}

internal object DyeDropParser {
    private val rareDyeDrop = Regex(
        """^(?:[⛃\uE025]\s*)?(?:RARE|VERY RARE|CRAZY RARE|INSANE|PRAY TO RNGESUS) DROP!\s*(?:\()?([A-Za-z ]+?\s+Dye)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val wowDyeDrop = Regex(
        """^(?:SUPER WOW|WOW)!\s+(?:\[[^\]]+]\s+)?(\w{1,16})\s+(?:found|lootshared)\s+(?:an?\s+)?([A-Za-z ]+?\s+Dye)(?:\s+#[\d,]+)?!""",
        RegexOption.IGNORE_CASE,
    )
    private val tabMagicFind = Regex("""Magic Find:\s*(?:✯\s*)?(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
    private val commissionComplete = Regex("""Commission Complete!$""", RegexOption.IGNORE_CASE)
    private val visitorOffer = Regex("""^OFFER ACCEPTED with """, RegexOption.IGNORE_CASE)
    private val slayerComplete = Regex("""^SLAYER QUEST COMPLETE!$""", RegexOption.IGNORE_CASE)
    private val corpseLooted = Regex("""^(?:LAPIS|UMBER|TUNGSTEN|VANGUARD) CORPSE LOOT!$""", RegexOption.IGNORE_CASE)
    private val winterGift = Regex("""^(?:SWEET|COMMON|UNCOMMON|RARE|SANTA TIER)!\s+.*Gift""", RegexOption.IGNORE_CASE)
    private val hoppityEgg = Regex("""^HOPPITY'S HUNT You found """, RegexOption.IGNORE_CASE)

    fun droppedDye(raw: String, playerName: String? = null): DyeDefinition? {
        val clean = stripFormatting(raw).trim()
        if (clean.isEmpty() || ':' in clean) return null
        wowDyeDrop.find(clean)?.let { match ->
            val who = match.groupValues[1]
            if (!who.equals("You", ignoreCase = true) && playerName != null && !who.equals(playerName, ignoreCase = true)) {
                return null
            }
            return DyeCatalog.find(match.groupValues[2].trim())
        }
        val match = rareDyeDrop.find(clean) ?: return null
        return DyeCatalog.find(match.groupValues[1].trim())
    }

    fun tabMagicFind(lines: List<String>): Double? = lines.firstNotNullOfOrNull { line ->
        tabMagicFind.find(stripFormatting(line))?.groupValues?.get(1)?.toDoubleOrNull()
    }

    fun chatRollDyes(raw: String): List<String> {
        val clean = stripFormatting(raw).trim()
        if (clean.isEmpty() || ':' in clean) return emptyList()
        return when {
            commissionComplete.containsMatchIn(clean) -> listOf("nyanza")
            visitorOffer.containsMatchIn(clean) -> listOf("copper")
            corpseLooted.containsMatchIn(clean) -> listOf("frostbitten")
            winterGift.containsMatchIn(clean) -> listOf("holly")
            hoppityEgg.containsMatchIn(clean) -> listOf("chocolate")
            slayerComplete.containsMatchIn(clean) -> DyeCatalog.slayerDyes.values.toList()
            else -> emptyList()
        }
    }
}

@Serializable
internal data class DyeProgress(val rolls: Long = 0L, val drops: Int = 0, val tierRolls: Map<Int, Long> = emptyMap())

@Serializable
internal data class DyeState(
    val pinnedId: String = "aquamarine",
    val progress: Map<String, DyeProgress> = emptyMap(),
)

internal class DyeStore(private val path: Path) {
    var state: DyeState = DyeState()
        private set

    fun load() {
        if (!Files.isRegularFile(path)) return
        runCatching {
            state = JsonFiles.prettyJson.decodeFromString(DyeState.serializer(), Files.readString(path))
        }
    }

    fun save() {
        runCatching {
            Files.createDirectories(path.parent)
            JsonFiles.writeAtomic(path, "dyes-", JsonFiles.prettyJson.encodeToString(DyeState.serializer(), state))
        }
    }

    fun progress(id: String): DyeProgress = state.progress[id] ?: DyeProgress()

    fun addRolls(id: String, delta: Long, tier: Int? = null) {
        val dye = DyeCatalog.byId[id] ?: return
        if (delta <= 0L) return
        val current = progress(id)
        val tierRolls = if (tier == null || tier !in 1..dye.tierDenominators.size) current.tierRolls
        else current.tierRolls + (tier to (current.tierRolls[tier] ?: 0L) + delta)
        val updated = state.progress + (id to current.copy(rolls = current.rolls + delta, tierRolls = tierRolls))
        state = state.copy(progress = updated)
    }

    fun recordDrop(id: String) {
        if (id !in DyeCatalog.byId) return
        val current = progress(id)
        val updated = state.progress + (id to DyeProgress(drops = current.drops + 1))
        state = state.copy(progress = updated)
    }

    fun pin(id: String) {
        if (id !in DyeCatalog.byId) return
        state = state.copy(pinnedId = id)
    }

    fun reset(id: String?) {
        state = if (id == null) state.copy(progress = emptyMap())
        else state.copy(progress = state.progress - id)
    }
}
