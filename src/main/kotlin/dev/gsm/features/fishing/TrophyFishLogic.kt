package dev.gsm.features.fishing

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.SortedMapStore
import dev.gsm.util.stripFormatting
import kotlinx.serialization.serializer
import java.nio.file.Path

internal enum class TrophyRarity(val label: String, val color: Int) {
    BRONZE("bronze", 0xFFCD7F32.toInt()),
    SILVER("silver", 0xFFC0C0C0.toInt()),
    GOLD("gold", 0xFFFFAA00.toInt()),
    DIAMOND("diamond", 0xFF55FFFF.toInt()),
}

internal enum class TrophyFishType(
    val displayName: String,
    val bronzeMagmafish: Int,
    val silverMagmafish: Int,
    val goldMagmafish: Int,
    val diamondMagmafish: Int,
) {
    SULPHUR_SKITTER("Sulphur Skitter", 40, 60, 80, 120),
    OBFUSCATED_1("Obfuscated 1", 16, 24, 32, 48),
    STEAMING_HOT_FLOUNDER("Steaming-Hot Flounder", 20, 28, 40, 60),
    OBFUSCATED_2("Obfuscated 2", 40, 60, 80, 120),
    GUSHER("Gusher", 32, 48, 64, 96),
    BLOBFISH("Blobfish", 4, 8, 12, 16),
    SLUGFISH("Slugfish", 40, 60, 80, 120),
    OBFUSCATED_3("Obfuscated 3", 400, 700, 1000, 1300),
    FLYFISH("Flyfish", 32, 48, 64, 96),
    LAVAHORSE("Lavahorse", 12, 16, 20, 24),
    MANA_RAY("Mana Ray", 40, 60, 80, 120),
    VOLCANIC_STONEFISH("Volcanic Stonefish", 20, 28, 40, 60),
    VANILLE("Vanille", 80, 120, 160, 240),
    SKELETON_FISH("Skeleton Fish", 32, 48, 64, 96),
    MOLDFIN("Moldfin", 32, 48, 64, 96),
    SOUL_FISH("Soul Fish", 32, 48, 64, 96),
    KARATE_FISH("Karate Fish", 40, 60, 80, 120),
    GOLDEN_FISH("Golden Fish", 400, 700, 1000, 1300);

    val itemId: String get() = when (this) {
        OBFUSCATED_1 -> "OBFUSCATED_FISH_1"
        OBFUSCATED_2 -> "OBFUSCATED_FISH_2"
        OBFUSCATED_3 -> "OBFUSCATED_FISH_3"
        LAVAHORSE -> "LAVA_HORSE"
        else -> name
    }

    companion object {
        private val byKey = entries.associateBy { key(it.displayName) }

        fun fromName(name: String): TrophyFishType? = byKey[key(stripFormatting(name))]

        private fun key(name: String) = name.lowercase().replace("obfuscated fish", "obfuscated").filter(Char::isLetterOrDigit)
    }
}

internal data class TrophyCatch(val fish: TrophyFishType, val rarity: TrophyRarity)

internal enum class TrophyDiscoveryKind { FISH, FROG }

internal data class TrophyDiscovery(val kind: TrophyDiscoveryKind, val details: String)

internal object TrophyFishLogic {
    const val ODGER_MENU = "Trophy Fish"
    const val SACK_MENU = "Trophy Fish Sack"
    const val DIAMOND_PITY_CAP = 600

    private val catchMessage = Regex(
        """(?:\S+\s+)?TROPHY FISH!\s+You caught\s+(?:an?\s+)?(.+?)\s+(BRONZE|SILVER|GOLD|DIAMOND)\s*[.!]?(?:\s*\(.+\)[.!]?)?""",
    )
    private val discoveryMessage = Regex("""^NEW DISCOVERY:\s+(.+?)$""")
    private val odgerCaught = Regex("""(Bronze|Silver|Gold|Diamond)\s*✔\s*\(([\d,]+)\)""")
    private val odgerMissing = Regex("""(Bronze|Silver|Gold|Diamond)\s*✖""")
    private val sackStored = Regex("""Stored:\s*([\d,]+)/[\d,]+""", RegexOption.IGNORE_CASE)
    private val sackTier = Regex("""(Bronze|Silver|Gold|Diamond):\s*([\d,]+)""", RegexOption.IGNORE_CASE)
    private val trophyFrogPattern = Regex("""Trophy Frog.*?(\d+)""", RegexOption.IGNORE_CASE)

    fun discovery(raw: String, island: dev.gsm.core.skyblock.SkyBlockIsland): TrophyDiscovery? {
        val clean = stripFormatting(raw).trim()
        val match = discoveryMessage.matchEntire(clean) ?: return null
        val details = match.groupValues[1].trim().takeIf(String::isNotEmpty) ?: return null
        val isObf1 = details.contains("Obfuscated-1", ignoreCase = true) || details.contains("Obfuscated 1", ignoreCase = true)
        return when {
            isObf1 -> TrophyDiscovery(TrophyDiscoveryKind.FISH, details)
            island == dev.gsm.core.skyblock.SkyBlockIsland.LOTUS_ATOLL -> TrophyDiscovery(TrophyDiscoveryKind.FROG, details)
            island == dev.gsm.core.skyblock.SkyBlockIsland.CRIMSON_ISLE -> TrophyDiscovery(TrophyDiscoveryKind.FISH, details)
            else -> null
        }
    }

    fun magmafishValue(fish: TrophyFishType, rarity: TrophyRarity): Int = when (rarity) {
        TrophyRarity.BRONZE -> fish.bronzeMagmafish
        TrophyRarity.SILVER -> fish.silverMagmafish
        TrophyRarity.GOLD -> fish.goldMagmafish
        TrophyRarity.DIAMOND -> fish.diamondMagmafish
    }

    fun parseSackSlot(name: String, lore: List<String>): Map<TrophyRarity, Int>? {
        val fish = TrophyFishType.fromName(name) ?: return null
        val result = mutableMapOf<TrophyRarity, Int>()
        for (line in lore) {
            val clean = stripFormatting(line).trim()
            val tierMatch = sackTier.find(clean)
            if (tierMatch != null) {
                val r = rarity(tierMatch.groupValues[1])
                val amount = SkyBlockNumbers.parseGroupedInt(tierMatch.groupValues[2]) ?: continue
                result[r] = amount
            } else {
                val stored = sackStored.find(clean)?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedInt)
                if (stored != null && result.isEmpty()) result[TrophyRarity.BRONZE] = stored
            }
        }
        return result.takeIf { it.isNotEmpty() }?.mapValues { (_, count) -> count.coerceAtLeast(0) }
    }

    fun isTrophyFrogMessage(raw: String): Boolean = trophyFrogPattern.containsMatchIn(stripFormatting(raw))

    fun catch(raw: String): TrophyCatch? {
        val match = catchMessage.matchEntire(stripFormatting(raw).trim()) ?: return null
        val fish = TrophyFishType.fromName(match.groupValues[1]) ?: return null
        return TrophyCatch(fish, TrophyRarity.valueOf(match.groupValues[2]))
    }

    private val itemIds = TrophyFishType.entries.associateBy { fish ->
        when (fish) {
            TrophyFishType.OBFUSCATED_1 -> "OBFUSCATED_FISH_1"
            TrophyFishType.OBFUSCATED_2 -> "OBFUSCATED_FISH_2"
            TrophyFishType.OBFUSCATED_3 -> "OBFUSCATED_FISH_3"
            TrophyFishType.LAVAHORSE -> "LAVA_HORSE"
            else -> fish.name
        }
    }

    fun item(id: String): Pair<TrophyFishType, TrophyRarity>? {
        val rarity = TrophyRarity.entries.firstOrNull { id.endsWith("_${it.name}") } ?: return null
        val fish = itemIds[id.removeSuffix("_${rarity.name}")] ?: return null
        return fish to rarity
    }

    fun odgerCounts(name: String, lore: List<String>): Pair<TrophyFishType, Map<TrophyRarity, Int>>? {
        val fish = TrophyFishType.fromName(name) ?: return null
        val counts = lore.mapNotNull { line ->
            val text = stripFormatting(line).trim()
            val caught = odgerCaught.matchEntire(text)
            if (caught != null) {
                SkyBlockNumbers.parseGroupedInt(caught.groupValues[2])?.let { rarity(caught.groupValues[1]) to it }
            } else {
                odgerMissing.matchEntire(text)?.let { rarity(it.groupValues[1]) to 0 }
            }
        }.toMap()
        return if (counts.isEmpty()) null else fish to counts
    }

    fun ordinal(value: Int): String {
        val suffix = when {
            value % 100 in 11..13 -> "th"
            value % 10 == 1 -> "st"
            value % 10 == 2 -> "nd"
            value % 10 == 3 -> "rd"
            else -> "th"
        }
        return "$value$suffix"
    }

    private fun rarity(name: String) = TrophyRarity.valueOf(name.uppercase())
}

internal class TrophyFishCounts {
    private val counts = mutableMapOf<TrophyFishType, MutableMap<TrophyRarity, Int>>()

    fun count(fish: TrophyFishType, rarity: TrophyRarity): Int = counts[fish]?.get(rarity) ?: 0

    fun total(fish: TrophyFishType): Int = counts[fish]?.values?.sum() ?: 0

    fun diamondPity(fish: TrophyFishType): Int? =
        if (count(fish, TrophyRarity.DIAMOND) > 0) null else total(fish).coerceAtMost(TrophyFishLogic.DIAMOND_PITY_CAP)

    fun record(catch: TrophyCatch): Int {
        val byRarity = counts.getOrPut(catch.fish) { mutableMapOf() }
        val next = (byRarity[catch.rarity] ?: 0) + 1
        byRarity[catch.rarity] = next
        return next
    }

    fun sync(fish: TrophyFishType, synced: Map<TrophyRarity, Int>): Boolean {
        val byRarity = counts.getOrPut(fish) { mutableMapOf() }
        val changed = synced.any { (rarity, amount) -> (byRarity[rarity] ?: 0) != amount }
        byRarity.putAll(synced)
        return changed
    }

    fun encode(): Map<String, Map<String, Int>> =
        counts.filterValues { it.isNotEmpty() }.entries.associate { (fish, byRarity) ->
            fish.name to byRarity.entries.associate { (rarity, amount) -> rarity.name to amount }
        }

    fun replace(encoded: Map<String, Map<String, Int>>) {
        counts.clear()
        for ((fishName, byRarity) in encoded) {
            val fish = TrophyFishType.entries.firstOrNull { it.name == fishName } ?: continue
            counts[fish] = byRarity.mapNotNull { (rarityName, amount) ->
                TrophyRarity.entries.firstOrNull { it.name == rarityName }?.let { it to amount.coerceAtLeast(0) }
            }.toMap(mutableMapOf())
        }
    }

    fun clear() = counts.clear()
}

internal class TrophyFishStore(path: Path) :
    SortedMapStore<Map<String, Map<String, Int>>>(path, "gsm-trophy-fish-", serializer(), Map<*, *>::isEmpty)
