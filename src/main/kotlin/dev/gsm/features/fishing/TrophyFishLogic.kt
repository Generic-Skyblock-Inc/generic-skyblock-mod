package dev.gsm.features.fishing

import dev.gsm.util.JsonFiles
import dev.gsm.util.stripFormatting
import java.nio.file.Path

internal enum class TrophyRarity(val label: String, val color: Int) {
    BRONZE("bronze", 0xFFCD7F32.toInt()),
    SILVER("silver", 0xFFC0C0C0.toInt()),
    GOLD("gold", 0xFFFFAA00.toInt()),
    DIAMOND("diamond", 0xFF55FFFF.toInt()),
}

internal enum class TrophyFishType(val displayName: String) {
    SULPHUR_SKITTER("Sulphur Skitter"),
    OBFUSCATED_1("Obfuscated 1"),
    STEAMING_HOT_FLOUNDER("Steaming-Hot Flounder"),
    OBFUSCATED_2("Obfuscated 2"),
    GUSHER("Gusher"),
    BLOBFISH("Blobfish"),
    SLUGFISH("Slugfish"),
    OBFUSCATED_3("Obfuscated 3"),
    FLYFISH("Flyfish"),
    LAVAHORSE("Lavahorse"),
    MANA_RAY("Mana Ray"),
    VOLCANIC_STONEFISH("Volcanic Stonefish"),
    VANILLE("Vanille"),
    SKELETON_FISH("Skeleton Fish"),
    MOLDFIN("Moldfin"),
    SOUL_FISH("Soul Fish"),
    KARATE_FISH("Karate Fish"),
    GOLDEN_FISH("Golden Fish");

    companion object {
        private val byKey = entries.associateBy { key(it.displayName) }

        fun fromName(name: String): TrophyFishType? = byKey[key(stripFormatting(name))]

        private fun key(name: String) = name.lowercase().replace("obfuscated fish", "obfuscated").filter(Char::isLetterOrDigit)
    }
}

internal data class TrophyCatch(val fish: TrophyFishType, val rarity: TrophyRarity)

internal object TrophyFishLogic {
    const val ODGER_MENU = "Trophy Fish"

    private val catchMessage = Regex(
        """(?:\S+\s+)?TROPHY FISH!\s+You caught\s+(?:an?\s+)?(.+?)\s+(BRONZE|SILVER|GOLD|DIAMOND)\s*[.!]?(?:\s*\(.+\)[.!]?)?""",
    )
    private val odgerCaught = Regex("""(Bronze|Silver|Gold|Diamond)\s*✔\s*\(([\d,]+)\)""")
    private val odgerMissing = Regex("""(Bronze|Silver|Gold|Diamond)\s*✖""")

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
                caught.groupValues[2].replace(",", "").toIntOrNull()?.let { rarity(caught.groupValues[1]) to it }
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

internal class TrophyFishStore(private val path: Path) {
    fun load(): Map<String, Map<String, Map<String, Int>>> = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString<Map<String, Map<String, Map<String, Int>>>>(content)
    }.orEmpty()

    fun save(profiles: Map<String, Map<String, Map<String, Int>>>) {
        JsonFiles.writeAtomic(path, "gsm-trophy-fish-",
            JsonFiles.prettyJson.encodeToString<Map<String, Map<String, Map<String, Int>>>>(profiles.toSortedMap()))
    }
}
