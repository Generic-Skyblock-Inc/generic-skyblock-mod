package dev.gsm.features.rift

import dev.gsm.util.JsonFiles
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import java.nio.file.Path
import kotlin.math.floor

internal enum class DragonType(val label: String) {
    PROTECTOR("Protector"), OLD("Old"), UNSTABLE("Unstable"), YOUNG("Young"), STRONG("Strong"), WISE("Wise"), SUPERIOR("Superior");

    val fragmentId: String get() = "${name}_FRAGMENT"

    companion object {
        fun of(name: String): DragonType? = entries.firstOrNull { it.label.equals(name.trim(), ignoreCase = true) }
    }
}

internal object DragonChat {
    sealed interface Event {
        data class Spawned(val type: DragonType) : Event
        data object EyePlaced : Event
        data object EyeRecovered : Event
        data class Down(val type: DragonType) : Event
        data class TopDamage(val damage: Double) : Event
        data class OwnResult(val damage: Double, val position: Int) : Event
    }

    private val spawned = Regex("""☬ The (\w+) Dragon has spawned!""")
    private val eyePlaced = Regex("""☬ You placed a Summoning Eye!(?: Brace yourselves!)? \(\d/8\)""")
    private const val EYE_RECOVERED = "You recovered a Summoning Eye!"
    private val down = Regex("""(\w+) DRAGON DOWN!""")
    private val topDamager = Regex("""1st Damager - (?:\[[^\]]+] )?\w{1,16} - ([\d,.]+)""")
    private val ownResult = Regex("""Your Damage: ([\d,.]+) (?:\(NEW RECORD!\) )?\(Position #(\d+)\)""")

    fun parse(raw: String): Event? {
        val line = stripFormatting(raw).trim()
        spawned.matchEntire(line)?.let { match -> return DragonType.of(match.groupValues[1])?.let(Event::Spawned) }
        if (eyePlaced.matches(line)) return Event.EyePlaced
        if (line == EYE_RECOVERED) return Event.EyeRecovered
        down.matchEntire(line)?.let { match -> return DragonType.of(match.groupValues[1])?.let(Event::Down) }
        topDamager.matchEntire(line)?.let { match -> return number(match.groupValues[1])?.let(Event::TopDamage) }
        ownResult.matchEntire(line)?.let { match ->
            val damage = number(match.groupValues[1]) ?: return null
            return Event.OwnResult(damage, match.groupValues[2].toInt())
        }
        return null
    }

    private fun number(text: String): Double? = SkyBlockNumbers.parseGroupedDouble(text)
}

internal object DragonWeight {
    fun placementWeight(place: Int?): Int = when (place) {
        null -> 10
        1 -> 200
        2 -> 175
        3 -> 150
        4 -> 125
        5 -> 110
        6, 7, 8 -> 100
        9, 10 -> 90
        11, 12 -> 80
        else -> 70
    }

    fun weight(eyes: Int, place: Int?, topDamage: Double, ownDamage: Double): Double {
        val effectivePlace = if (ownDamage <= 0.0) null else place
        val share = ownDamage / (topDamage.takeIf { it > 0.0 } ?: 1.0)
        return placementWeight(effectivePlace) + 100 * (eyes + share)
    }

    data class FillerLoot(val fragments: Int, val enchantedPearls: Int, val pearls: Int)

    fun fillerLoot(weightLeft: Double, place: Int): FillerLoot {
        var left = weightLeft.coerceAtLeast(0.0)
        val fragments = floor(left / FRAGMENT_WEIGHT).toInt()
        left -= fragments * FRAGMENT_WEIGHT
        val enchanted = floor(left / ENCHANTED_PEARL_WEIGHT).toInt()
        left -= enchanted * ENCHANTED_PEARL_WEIGHT
        val pearls = floor(left / PEARL_WEIGHT).toInt()
        return FillerLoot(fragments, enchanted + standardEnchantedPearls(place), pearls + standardPearls(place))
    }

    private fun standardPearls(place: Int) = when (place) {
        1 -> 30
        2 -> 25
        3 -> 22
        4 -> 20
        5 -> 18
        in 6..12 -> 15
        in 13..18 -> 12
        in 19..25 -> 10
        else -> 5
    }

    private fun standardEnchantedPearls(place: Int) = when (place) {
        1 -> 7
        2 -> 6
        3 -> 5
        4 -> 4
        5 -> 3
        in 6..12 -> 2
        in 13..18 -> 1
        else -> 0
    }

    private const val FRAGMENT_WEIGHT = 22
    private const val ENCHANTED_PEARL_WEIGHT = 15
    private const val PEARL_WEIGHT = 5
}

internal object DragonLoot {
    data class Unique(val id: String, val weight: Int)

    private val pieces = mapOf("Helmet" to 295, "Chestplate" to 410, "Leggings" to 360, "Boots" to 290)
    private val named = mapOf(
        "Dragon Horn" to Unique("DRAGON_HORN", 452),
        "Dragon Claw" to Unique("DRAGON_CLAW", 451),
        "Dragon Scale" to Unique("DRAGON_SCALE", 295),
        "Aspect of the Dragons" to Unique("ASPECT_OF_THE_DRAGON", 450),
        "Ender Dragon" to Unique("ENDER_DRAGON;3", 450),
        "Travel Scroll to Dragon's Nest" to Unique("DRAGON_NEST_TRAVEL_SCROLL", 250),
    )
    private val armor = Regex("""(\w+) Dragon (Helmet|Chestplate|Leggings|Boots)""")
    private val countSuffix = Regex("""\s+x\d+$""")

    fun unique(rawName: String): Unique? {
        val name = countSuffix.replace(stripFormatting(rawName).trim(), "").replace(Regex("""^\[Lvl \d+] """), "")
        named[name]?.let { return it }
        val match = armor.matchEntire(name) ?: return null
        val type = DragonType.of(match.groupValues[1]) ?: return null
        val piece = match.groupValues[2]
        return Unique("${type.name}_DRAGON_${piece.uppercase()}", pieces.getValue(piece))
    }
}

@Serializable
internal data class DragonStats(
    val kills: Map<DragonType, Int> = emptyMap(),
    val eyesPlaced: Int = 0,
    val loot: Map<String, Int> = emptyMap(),
    val sinceUnique: Int = 0,
) {
    val totalKills: Int get() = kills.values.sum()

    fun record(fight: DragonFightResult): DragonStats {
        val drops = loot.toMutableMap()
        for ((id, amount) in fight.loot) if (amount > 0) drops[id] = (drops[id] ?: 0) + amount
        return copy(
            kills = kills + (fight.type to (kills[fight.type] ?: 0) + 1),
            eyesPlaced = eyesPlaced + fight.eyes,
            loot = drops,
            sinceUnique = if (fight.unique != null) 0 else sinceUnique + 1,
        )
    }

    fun profit(price: (String) -> Double?): Double =
        loot.entries.sumOf { (id, amount) -> (price(id) ?: 0.0) * amount } - eyesPlaced * (price(SUMMONING_EYE) ?: 0.0)

    companion object {
        const val SUMMONING_EYE = "SUMMONING_EYE"
    }
}

internal data class DragonFightResult(
    val type: DragonType,
    val eyes: Int,
    val weight: Double,
    val unique: DragonLoot.Unique?,
    val loot: Map<String, Int>,
)

internal class DragonFight {
    var type: DragonType? = null
        private set
    var eyes = 0
        private set
    var health: Long? = null
        private set
    var ownDamage = 0.0
        private set
    var topDamage = 0.0
        private set
    var place: Int? = null
        private set
    private var ended: DragonType? = null
    private var finalTop = 0.0

    val active: Boolean get() = type != null

    fun liveWeight(): Double = DragonWeight.weight(eyes, place ?: UNKNOWN_PLACE, topDamage, ownDamage)

    fun onChat(raw: String): PendingResult? {
        when (val event = DragonChat.parse(raw) ?: return null) {
            is DragonChat.Event.Spawned -> {
                type = event.type
                ended = null
            }
            DragonChat.Event.EyePlaced -> eyes++
            DragonChat.Event.EyeRecovered -> eyes = (eyes - 1).coerceAtLeast(0)
            is DragonChat.Event.Down -> {
                ended = event.type
                finalTop = 0.0
            }
            is DragonChat.Event.TopDamage -> if (ended != null) finalTop = event.damage
            is DragonChat.Event.OwnResult -> {
                val downType = ended ?: return null
                val weight = DragonWeight.weight(eyes, event.position, finalTop, event.damage)
                val result = PendingResult(downType, eyes, weight, event.position, event.damage > 0.0)
                reset()
                return result
            }
        }
        return null
    }

    fun onScoreboard(lines: List<String>) {
        for (raw in lines) {
            val line = stripFormatting(raw).trim()
            dragonHp.matchEntire(line)?.let { health = SkyBlockNumbers.parseGroupedLong(it.groupValues[1]) }
            yourDamage.matchEntire(line)?.let { match -> SkyBlockNumbers.parseGroupedDouble(match.groupValues[1])?.let { ownDamage = it } }
        }
    }

    fun onTab(lines: List<String>, playerName: String?) {
        if (!active) return
        val damagers = lines.mapNotNull { tabDamage.matchEntire(stripFormatting(it).trimEnd()) }
        if (damagers.isEmpty()) return
        damagers.first().groupValues[2].let(::compact)?.let { topDamage = it }
        val index = damagers.indexOfFirst { it.groupValues[1].trim() == playerName }
        place = if (index >= 0) index + 1 else null
    }

    fun reset() {
        type = null
        eyes = 0
        health = null
        ownDamage = 0.0
        topDamage = 0.0
        place = null
        ended = null
        finalTop = 0.0
    }

    data class PendingResult(val type: DragonType, val eyes: Int, val weight: Double, val place: Int, val damaged: Boolean) {
        fun finish(unique: DragonLoot.Unique?): DragonFightResult {
            val left = if (unique != null && weight >= unique.weight) weight - unique.weight else weight
            val filler = DragonWeight.fillerLoot(left, place)
            val loot = buildMap {
                unique?.let { put(it.id, 1) }
                put(type.fragmentId, filler.fragments)
                put("ENCHANTED_ENDER_PEARL", filler.enchantedPearls)
                put("ENDER_PEARL", filler.pearls)
                put("ESSENCE_DRAGON", if (type == DragonType.SUPERIOR) SUPERIOR_ESSENCE else ESSENCE)
            }
            return DragonFightResult(type, eyes, weight, unique, loot)
        }
    }

    private fun compact(text: String): Double? {
        val number = text.dropLastWhile { it == 'k' || it == 'M' }.toDoubleOrNull() ?: return null
        return when {
            text.endsWith("M") -> number * 1_000_000
            text.endsWith("k") -> number * 1_000
            else -> number
        }
    }

    private companion object {
        const val UNKNOWN_PLACE = 13
        const val ESSENCE = 5
        const val SUPERIOR_ESSENCE = 10
        val dragonHp = Regex("""Dragon HP: ([\d,]+) ❤""")
        val yourDamage = Regex("""Your Damage: ([\d,.]+)""")
        val tabDamage = Regex("""^\s*(.+): ([\d.]+[kM]?)❤$""")
    }
}

internal class DragonStatsStore(private val path: Path) {
    fun load(): DragonStats = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString(DragonStats.serializer(), content)
    } ?: DragonStats()

    fun save(stats: DragonStats) {
        JsonFiles.writeAtomic(path, "gsm-dragons-", JsonFiles.prettyJson.encodeToString(DragonStats.serializer(), stats))
    }
}
