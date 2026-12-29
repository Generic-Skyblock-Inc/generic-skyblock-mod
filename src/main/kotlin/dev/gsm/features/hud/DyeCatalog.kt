package dev.gsm.features.hud

import dev.gsm.features.combat.SlayerBossLogic.Family
import dev.gsm.features.farming.GardenVisitorsLogic
import dev.gsm.features.foraging.ForagingLogic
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
    ENCHANTING("enchanting"),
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
    val tierNames: List<String> = emptyList(),
) {
    fun tier(name: String): Int? = tierNames.indexOfFirst { it.equals(name, ignoreCase = true) }.takeIf { it >= 0 }?.plus(1)

    fun tierLabel(tier: Int): String? = if (activity == DyeActivity.SLAYER) "T$tier" else tierNames.getOrNull(tier - 1)
}

internal object DyeCatalog {
    private val BOSS_TIERS = listOf(2_500_000.0, 1_000_000.0, 500_000.0, 250_000.0, 100_000.0)
    private val BLOODFIEND_TIERS = listOf(25_000.0, 20_000.0, 15_000.0, 10_000.0, 5_000.0)

    private val SEA_TIERS = listOf(10_000_000.0, 5_000_000.0, 2_500_000.0, 500_000.0, 50_000.0, 25_000.0)
    private val SEA_RARITIES = listOf("Common", "Uncommon", "Rare", "Epic", "Legendary", "Mythic")

    val entries: List<DyeDefinition> = listOf(
        DyeDefinition("aquamarine", "Aquamarine Dye", 10_000_000.0, 0xFF7FFFD4.toInt(), "aquatic sea creatures", DyeActivity.FISHING,
            tierDenominators = SEA_TIERS, tierNames = SEA_RARITIES,
        ),
        DyeDefinition("iceberg", "Iceberg Dye", 2_500_000.0, 0xFF71A6D2.toInt(), "winter sea creatures", DyeActivity.FISHING,
            tierDenominators = listOf(2_500_000.0, 1_000_000.0, 500_000.0, 100_000.0, 25_000.0, 10_000.0),
            tierNames = listOf("Frozen Steve", "Frosty", "Grinch", "Nutcracker", "Yeti", "Reindrake"),
        ),
        DyeDefinition("carmine", "Carmine Dye", 10_000_000.0, 0xFF960018.toInt(), "magmatic sea creatures", DyeActivity.FISHING,
            tierDenominators = SEA_TIERS, tierNames = SEA_RARITIES,
        ),
        DyeDefinition("nadeshiko", "Nadeshiko Dye", 10_000.0, 0xFFF6ADC6.toInt(), "superpairs at the experimentation table", DyeActivity.ENCHANTING, usesMagicFind = false,
            tierDenominators = listOf(10_000.0, 20_000.0, 30_000.0), tierNames = listOf("Metaphysical", "Transcendent", "Supreme"),
        ),
        DyeDefinition("bone", "Bone Dye", 3_000_000.0, 0xFFE3DAC9.toInt(), "most skeleton mobs", DyeActivity.COMBAT),
        DyeDefinition("celeste", "Celeste Dye", 250_000.0, 0xFFB2FFFF.toInt(), "sven packmaster", DyeActivity.SLAYER, tierDenominators = BOSS_TIERS),
        DyeDefinition("cyclamen", "Cyclamen Dye", 5_000_000.0, 0xFFF56FA1.toInt(), "common crimson isle mobs", DyeActivity.COMBAT),
        DyeDefinition("flame", "Flame Dye", 250_000.0, 0xFFE25822.toInt(), "inferno demonlord", DyeActivity.SLAYER, tierDenominators = BOSS_TIERS),
        DyeDefinition("midnight", "Midnight Dye", 100_000.0, 0xFF191970.toInt(), "spooky mobs like wraiths", DyeActivity.EVENT),
        DyeDefinition("pearlescent", "Pearlescent Dye", 5_000_000.0, 0xFF115555.toInt(), "endermen and zealots", DyeActivity.COMBAT),
        DyeDefinition("matcha", "Matcha Dye", 250_000.0, 0xFF74A12E.toInt(), "revenant horror", DyeActivity.SLAYER, tierDenominators = BOSS_TIERS),
        DyeDefinition("brick_red", "Brick Red Dye", 250_000.0, 0xFFCB4154.toInt(), "tarantula broodfather", DyeActivity.SLAYER, tierDenominators = BOSS_TIERS),
        DyeDefinition("byzantium", "Byzantium Dye", 250_000.0, 0xFF702963.toInt(), "voidgloom seraph", DyeActivity.SLAYER, tierDenominators = BOSS_TIERS),
        DyeDefinition("sangria", "Sangria Dye", 10_000.0, 0xFF92000A.toInt(), "riftstalker bloodfiend", DyeActivity.SLAYER, tierDenominators = BLOODFIEND_TIERS),
        DyeDefinition("livid", "Livid Dye", 5_000.0, 0xFFCEB7AA.toInt(), "m5 bedrock chests", DyeActivity.DUNGEONS, usesMagicFind = false),
        DyeDefinition("necron", "Necron Dye", 2_500.0, 0xFFE7413C.toInt(), "m7 bedrock chests", DyeActivity.DUNGEONS, usesMagicFind = false),
        DyeDefinition("secret", "Secret Dye", 1_000_000.0, 0xFF7D7D7D.toInt(), "dungeon secrets", DyeActivity.DUNGEONS, usesMagicFind = false),
        DyeDefinition("emerald", "Emerald Dye", 500_000.0, 0xFF50C878.toInt(), "common critters", DyeActivity.FORAGING, usesMagicFind = false),
        DyeDefinition("fossil", "Fossil Dye", 250_000.0, 0xFF866F12.toInt(), "excavating suspicious scrap", DyeActivity.MINING, usesMagicFind = false),
        DyeDefinition("frostbitten", "Frostbitten Dye", 250_000.0, 0xFF09D8EB.toInt(), "frozen corpses", DyeActivity.MINING, usesMagicFind = false,
            tierDenominators = listOf(250_000.0, 25_000.0, 25_000.0, 10_000.0),
            tierNames = listOf("Lapis", "Umber", "Tungsten", "Vanguard"),
        ),
        DyeDefinition("copper", "Brass Dye", 100_000.0, 0xFFB87333.toInt(), "garden visitors", DyeActivity.FARMING, usesMagicFind = false,
            tierDenominators = listOf(100_000.0, 50_000.0, 25_000.0, 5_000.0, 500.0),
            tierNames = listOf("Uncommon", "Rare", "Legendary", "Mythic", "Special"),
        ),
        DyeDefinition("dung", "Dung Dye", 250_000.0, 0xFF4F2A2A.toInt(), "most garden pests", DyeActivity.FARMING, usesMagicFind = false),
        DyeDefinition("wild_strawberry", "Wild Strawberry Dye", 150_000_000.0, 0xFFFF43A4.toInt(), "mature crops and vincent", DyeActivity.FARMING, usesMagicFind = false,
            tierDenominators = listOf(150_000_000.0, 2_500.0), tierNames = listOf("Crops", "Vincent"),
        ),
        DyeDefinition("mango", "Mango Dye", 1_000_000.0, 0xFFF4BB44.toInt(), "tree gifts", DyeActivity.FORAGING, usesMagicFind = false,
            tierDenominators = listOf(1_000_000.0, 500_000.0, 100_000.0), tierNames = listOf("Fig", "Mangrove", "Helix"),
        ),
        DyeDefinition("holly", "Holly Dye", 8_000.0, 0xFF3C6746.toInt(), "red gifts", DyeActivity.EVENT, usesMagicFind = false),
        DyeDefinition("nyanza", "Nyanza Dye", 100_000.0, 0xFFE9FFDB.toInt(), "commissions", DyeActivity.MINING, usesMagicFind = false),
        DyeDefinition("periwinkle", "Periwinkle Dye", 400_000.0, 0xFFCCCCFF.toInt(), "runic mobs below level 50", DyeActivity.COMBAT),
    )

    val slayerDyes: Map<Family, String> = mapOf(
        Family.REVENANT to "matcha", Family.TARANTULA to "brick_red", Family.SVEN to "celeste",
        Family.VOIDGLOOM to "byzantium", Family.INFERNO to "flame", Family.BLOODFIEND to "sangria",
    )

    val byId: Map<String, DyeDefinition> = entries.associateBy(DyeDefinition::id)

    private val byName = entries.associateBy { it.displayName.lowercase() } + ("copper dye" to byId.getValue("copper"))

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
        val overbloomFactor = when {
            !overbloom -> 1.0
            dye.activity == DyeActivity.SLAYER || dye.id == "dung" -> 1.5
            dye.id == "wild_strawberry" && tier != dye.tier("Vincent") -> 1.5
            else -> 1.0
        }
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
    private const val COMMISSION_COMPLETE = " Commission Complete! Visit the King to claim your rewards!"
    private val slayerComplete = Regex("""^SLAYER QUEST COMPLETE!$""", RegexOption.IGNORE_CASE)
    private val corpseLooted = Regex("""(?:LAPIS|UMBER|TUNGSTEN|VANGUARD) CORPSE LOOT!""")

    private val aquatic = listOf(
        setOf("Atoll Croaker", "Bogged", "Frog Man", "Frozen Steve", "Jumpin' Jack", "Sea Walker", "Squid", "Trash Gobbler"),
        setOf(
            "Bloated Mithril Grubber", "Large Mithril Grubber", "Medium Mithril Grubber", "Mithril Grubber", "Small Mithril Grubber",
            "Brineling", "Dumpster Diver", "Frosty", "Haggard", "Inkling", "Lotus Guardian", "Nurse Shark", "Oasis Rabbit",
            "Oasis Sheep", "Rider of the Deep", "Scarecrow", "Sea Archer", "Sea Witch", "Wetwing",
        ),
        setOf(
            "Agarimoo", "Banshee", "Blue Shark", "Carrot King", "Catfish", "gorF", "GorF", "Grinch", "Nightmare", "Poisoned Water Worm",
            "Sea Leech", "Snapping Turtle", "Sprawl", "Tadgang", "Torrid", "Water Worm",
        ),
        setOf("Bayou Sludge", "Drowned Captain", "Ent", "Manta Ray", "Nutcracker", "Outpost Protector", "Tiger Shark", "Werewolf"),
        setOf(
            "The Loch Emperor", "Abyssal Miner", "Alligator", "Blue Ringed Octopus", "Great White Shark", "Hub Guardian",
            "Phantom Fisher", "Puddle Jumper", "Silkbreeze", "Yeti",
        ),
        setOf("Frog Prince", "Giant Isopod", "Grim Reaper", "Nessie", "Reindrake", "Titanoboa", "Water Hydra", "Wiki Tiki"),
    )
    private val magmatic = listOf(
        setOf("Fried Chicken"),
        setOf("Magma Slug", "Moogma", "Volcanic Snail"),
        setOf("Fire Eel", "Fireproof Witch", "Flaming Worm", "Lava Flame", "Lava Leech", "Pyroclastic Worm", "Stridersurfer"),
        setOf("Lava Blaze", "Lava Pigman", "Magma Pillar", "Taurus"),
        setOf("Fiery Scuttler", "Thunder"),
        setOf("Lord Jawbus", "Plhlegblast", "Ragnarok"),
    )

    fun fishingRolls(creature: String): List<Pair<String, Int>> = buildList {
        val water = aquatic.indexOfFirst { creature in it }
        if (water >= 0) add("aquamarine" to water + 1)
        val lava = magmatic.indexOfFirst { creature in it }
        if (lava >= 0) add("carmine" to lava + 1)
        DyeCatalog.byId.getValue("iceberg").tier(creature)?.let { add("iceberg" to it) }
    }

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
            clean.endsWith(COMMISSION_COMPLETE) -> listOf("nyanza")
            clean == "EXCAVATION COMPLETE" -> listOf("fossil")
            clean.startsWith("OFFER ACCEPTED with ") -> {
                val visitor = GardenVisitorsLogic.accepted(clean) ?: return emptyList()
                if (visitor.rarity == null) return emptyList()
                if (visitor.name == "Vincent") listOf("copper", "wild_strawberry") else listOf("copper")
            }
            corpseLooted.matches(clean) -> listOf("frostbitten")
            ForagingLogic.felledTree(clean) != null -> listOf("mango")
            slayerComplete.containsMatchIn(clean) -> DyeCatalog.slayerDyes.values.toList()
            else -> emptyList()
        }
    }

    fun chatTier(id: String, raw: String): Int? {
        val clean = stripFormatting(raw).trim()
        val name = when (id) {
            "copper" -> clean.substringAfterLast('(').removeSuffix(")")
            "wild_strawberry" -> "Vincent"
            "frostbitten" -> clean.substringBefore(' ')
            "mango" -> ForagingLogic.felledTree(clean) ?: return null
            else -> return null
        }
        return DyeCatalog.byId.getValue(id).tier(name)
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
            val saved = JsonFiles.prettyJson.decodeFromString(DyeState.serializer(), Files.readString(path))
            state = if (saved.pinnedId in DyeCatalog.byId) saved else saved.copy(pinnedId = DyeState().pinnedId)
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
