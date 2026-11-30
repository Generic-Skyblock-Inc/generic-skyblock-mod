package dev.gsm.features.foraging

import dev.gsm.util.JsonFiles
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import java.nio.file.Path

internal enum class ShardRarity(val letter: Char, val levelCosts: List<Int>) {
    COMMON('C', listOf(1, 3, 5, 6, 7, 8, 10, 14, 18, 24)),
    UNCOMMON('U', listOf(1, 2, 3, 4, 5, 6, 7, 8, 12, 16)),
    RARE('R', listOf(1, 2, 3, 3, 4, 4, 5, 6, 8, 12)),
    EPIC('E', listOf(1, 1, 2, 2, 3, 3, 4, 4, 5, 7)),
    LEGENDARY('L', listOf(1, 1, 1, 2, 2, 2, 3, 3, 4, 5));

    companion object {
        fun named(name: String): ShardRarity? = entries.firstOrNull { it.name == name.uppercase() }

        fun ofLetter(letter: Char): ShardRarity? = entries.firstOrNull { it.letter == letter.uppercaseChar() }
    }
}

@Serializable
internal data class ShardProgress(
    val ability: String? = null,
    val rarity: ShardRarity? = null,
    val level: Int = 0,
    val toNext: Int? = null,
    val owned: Int? = null,
) {
    val maxed: Boolean get() = level >= ShardMath.MAX_LEVEL

    fun updatedWith(update: ShardProgress): ShardProgress =
        ShardProgress(update.ability ?: ability, update.rarity ?: rarity, update.level, update.toNext, update.owned ?: owned)
}

internal data class ShardInfo(val name: String, val progress: ShardProgress)

internal data class ShardItem(val name: String, val ability: String?, val rarity: ShardRarity)

internal object ShardMath {
    const val MAX_LEVEL = 10

    fun toNext(rarity: ShardRarity, level: Int, toNext: Int?): Int? {
        if (level >= MAX_LEVEL) return null
        return toNext ?: rarity.levelCosts[level.coerceAtLeast(0)]
    }

    fun toMax(rarity: ShardRarity, level: Int, toNext: Int?): Int {
        if (level >= MAX_LEVEL) return 0
        val current = level.coerceAtLeast(0)
        return (toNext ?: rarity.levelCosts[current]) + rarity.levelCosts.drop(current + 1).sum()
    }
}

internal object ShardParser {
    private val shardName = Regex("""^(.+?)(?: Shards?)?$""")
    private val idLine = Regex("""\(ID ([CUREL])\d+\)""")
    private val rarityLine = Regex("""^Rarity: (COMMON|UNCOMMON|RARE|EPIC|LEGENDARY)$""")
    private val sourceLine = Regex("""^Source: (.+?) Shard \(([CUREL])\d+\)$""")
    private val attributeLevelLine = Regex("""^Attribute Level: (\d+)""")
    private val syphonLine = Regex("""^Syphon (\d+) (?:more|shards?) to (?:level up|unlock)!$""")
    private val ownedLine = Regex("""^Owned: ([\d,]+) Shards?$""")
    private val abilityLine = Regex("""^(.+?)(?: ([IVX]+))? \(\w+\)$""")
    private val trailingRoman = Regex("""^(.+?) ([IVX]+)$""")

    fun huntingBox(name: String, lore: List<String>): ShardInfo? {
        val plain = lore.map(::clean)
        val owned = plain.firstNotNullOfOrNull { ownedLine.matchEntire(it) }
            ?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedLong)?.toInt() ?: return null
        val shard = shardNameOf(name) ?: return null
        val ability = plain.firstNotNullOfOrNull { abilityLine.matchEntire(it) }
        val level = ability?.groupValues?.get(2)?.takeIf(String::isNotEmpty)?.let(SkyBlockNumbers::parseRomanNumeral) ?: 0
        return ShardInfo(shard, ShardProgress(
            ability = ability?.groupValues?.get(1),
            rarity = rarityFromId(plain),
            level = level.coerceIn(0, ShardMath.MAX_LEVEL),
            toNext = syphon(plain),
            owned = owned,
        ))
    }

    fun attributeMenu(name: String, lore: List<String>): ShardInfo? {
        val plain = lore.map(::clean)
        val source = plain.firstNotNullOfOrNull { sourceLine.matchEntire(it) } ?: return null
        val title = clean(name)
        val roman = trailingRoman.matchEntire(title)
        val level = plain.firstNotNullOfOrNull { attributeLevelLine.find(it) }?.groupValues?.get(1)?.toIntOrNull()
            ?: roman?.groupValues?.get(2)?.let(SkyBlockNumbers::parseRomanNumeral) ?: 0
        val rarity = plain.firstNotNullOfOrNull { rarityLine.matchEntire(it) }?.groupValues?.get(1)?.let(ShardRarity::named)
            ?: ShardRarity.ofLetter(source.groupValues[2].single())
        return ShardInfo(source.groupValues[1], ShardProgress(
            ability = roman?.groupValues?.get(1) ?: title,
            rarity = rarity,
            level = level.coerceIn(0, ShardMath.MAX_LEVEL),
            toNext = syphon(plain),
        ))
    }

    fun item(name: String, lore: List<String>): ShardItem? {
        val plain = lore.map(::clean)
        val rarity = rarityFromId(plain) ?: return null
        val shard = shardNameOf(name) ?: return null
        val ability = plain.firstOrNull()?.let { trailingRoman.matchEntire(it)?.groupValues?.get(1) ?: it }?.takeIf(String::isNotBlank)
        return ShardItem(shard, ability, rarity)
    }

    private fun shardNameOf(name: String): String? = shardName.matchEntire(clean(name))?.groupValues?.get(1)?.takeIf(String::isNotBlank)

    private fun rarityFromId(plain: List<String>): ShardRarity? =
        plain.firstNotNullOfOrNull { idLine.find(it) }?.groupValues?.get(1)?.single()?.let(ShardRarity::ofLetter)

    private fun syphon(plain: List<String>): Int? =
        plain.firstNotNullOfOrNull { syphonLine.matchEntire(it) }?.groupValues?.get(1)?.toIntOrNull()

    private fun clean(text: String) = stripFormatting(text).trim()
}

internal enum class ShardSource(val countsAsProfit: Boolean, val addsToBox: Boolean) {
    HUNT(true, true),
    FISHING(true, false),
    LOOT_SHARE(true, true),
    CHARM(true, true),
    CAPTURE(true, true),
    FLOOR_DROP(true, true),
    BOSS(true, true),
    FUSION(false, true),
    SENT_TO_BOX(false, true),
}

internal data class ShardGain(val name: String, val amount: Int, val source: ShardSource)

internal data class ShardSyphon(val ability: String, val amount: Int, val level: Int, val toNext: Int?)

internal object ShardChat {
    private class GainPattern(val regex: Regex, val source: ShardSource) {
        val hasAmount = "(?<amount>" in regex.pattern
    }

    private val gains = listOf(
        GainPattern(Regex("""^.*CATCH! You caught(?: an?)? (?<name>.+?) Shard(?: x(?<amount>\d+))?!$"""), ShardSource.FISHING),
        GainPattern(Regex("""^You caught(?: an?)?(?: x(?<amount>\d+))? (?<name>.+?) Shards?!$"""), ShardSource.HUNT),
        GainPattern(
            Regex("""^LOOT SHARE!? You received .+ and (?:an?|(?<amount>\d+)x) (?<name>.+?) Shards? from .+ catching an? SPARKLING .+!$"""),
            ShardSource.LOOT_SHARE,
        ),
        GainPattern(
            Regex("""^LOOT SHARE!? You received (?:an?|(?<amount>\d+)x?) (?<name>.+?) Shards? (?:for assisting|from) .+!$"""),
            ShardSource.LOOT_SHARE,
        ),
        GainPattern(Regex("""^CHARM! You charmed .+? and received (?<amount>\d+) (?<name>.+?) Shards?!$"""), ShardSource.CHARM),
        GainPattern(
            Regex(
                """^CAPTURE! You (?:caught|found) .+? and (?:gained|received .+ and|as a reward (?:he|she|they|it) gave you) """ +
                    """(?:an?|(?<amount>\d+)x) (?<name>.+?) Shards?!$""",
            ),
            ShardSource.CAPTURE,
        ),
        GainPattern(Regex("""^FLOOR DROP! You found (?:an? )?(?<name>.+?) Shard on the ground!$"""), ShardSource.FLOOR_DROP),
        GainPattern(Regex("""^SHARD! Your contribution earned you the (?<name>.+?) Shard!$"""), ShardSource.BOSS),
        GainPattern(Regex("""^FUSION! You obtained(?: an?)? (?<name>.+?) Shard(?: x(?<amount>\d+))?!(?: NEW!)?$"""), ShardSource.FUSION),
        GainPattern(Regex("""^You sent (?:an?|(?<amount>\d+)) (?<name>.+?) Shards? to your Hunting Box\.$"""), ShardSource.SENT_TO_BOX),
    )
    private val syphon = Regex("""^\+(\d+) (.+) Attribute \(Level (\d+)\) (?:- (\d+) more to upgrade!|MAXED)$""")

    fun gain(line: String): ShardGain? {
        val plain = stripFormatting(line).trim()
        for (pattern in gains) {
            val match = pattern.regex.matchEntire(plain) ?: continue
            val name = match.groups["name"]?.value?.takeIf(String::isNotBlank) ?: continue
            val amount = if (pattern.hasAmount) match.groups["amount"]?.value?.toIntOrNull() ?: 1 else 1
            return ShardGain(name, amount, pattern.source)
        }
        return null
    }

    fun syphon(line: String): ShardSyphon? {
        val match = syphon.matchEntire(stripFormatting(line).trim()) ?: return null
        val (amount, ability, level, toNext) = match.destructured
        return ShardSyphon(ability, amount.toInt(), level.toInt(), toNext.toIntOrNull())
    }
}

internal object ShardMarket {
    private val bazaarIds = mapOf(
        "Bogged" to "SHARD_SEA_ARCHER", "Lotusfish" to "SHARD_LOTUS_FISH", "Inkling" to "SHARD_NIGHT_SQUID",
        "Loch Emperor" to "SHARD_SEA_EMPEROR", "Inferno Demonlord" to "SHARD_BURNINGSOUL",
        "End Stone Protector" to "SHARD_ENDSTONE_PROTECTOR", "Cinderbat" to "SHARD_CINDER_BAT", "Beetle" to "SHARD_CROPEETLE",
        "Abyssal Lanternfish" to "SHARD_ABYSSAL_LANTERN", "Seashine" to "SHARD_SEA_SHINE", "Wither Spectre" to "SHARD_WITHER_SPECTER",
        "Field Mouse" to "SHARD_PEST", "Zealot Bruiser" to "SHARD_BRUISER", "Stridersurfer" to "SHARD_STRIDER_SURFER",
        "Earthworm" to "SHARD_TERMITE", "Flipflopper" to "SHARD_FLIP_FLOPPER", "Packrat" to "SHARD_PACKRAT_SKULL",
    )

    fun bazaarId(shard: String): String = bazaarIds[shard] ?: SkyBlockNumbers.candidateMarketIds("$shard Shard").first()
}

internal class ShardSession {
    private val counts = linkedMapOf<String, Int>()
    private var lastGainAt: Long? = null
    private var elapsedMillis = 0L

    val total: Int get() = counts.values.sum()
    val hasActivity: Boolean get() = counts.isNotEmpty()

    fun record(gain: ShardGain, now: Long) {
        if (!gain.source.countsAsProfit || gain.amount <= 0) return
        counts[gain.name] = (counts[gain.name] ?: 0) + gain.amount
        lastGainAt?.let { elapsedMillis += (now - it).coerceIn(0, MAX_IDLE_MILLIS) }
        lastGainAt = now
    }

    fun shards(): List<Pair<String, Int>> = counts.entries.sortedByDescending { it.value }.map { it.key to it.value }

    fun value(price: (String) -> Double?): Double = counts.entries.sumOf { (name, amount) -> (price(name) ?: 0.0) * amount }

    fun perHour(amount: Double): Double? = elapsedMillis.takeIf { it >= MIN_RATE_MILLIS }?.let { amount * 3_600_000.0 / it }

    fun reset() {
        counts.clear()
        lastGainAt = null
        elapsedMillis = 0
    }

    fun hudLines(rows: Int, price: (String) -> Double?): List<String> {
        if (!hasActivity) return emptyList()
        val value = value(price)
        return buildList {
            for ((name, amount) in shards().take(rows)) {
                val worth = price(name)?.let { " (${formatCoins(it * amount)})" }.orEmpty()
                add("$name: $amount$worth")
            }
            add("shards: $total${perHour(total.toDouble())?.let { " (${formatCoins(it)}/hr)" }.orEmpty()}")
            add("profit: ${formatCoins(value)}${perHour(value)?.let { " (${formatCoins(it)}/hr)" }.orEmpty()}")
        }
    }

    private companion object {
        const val MAX_IDLE_MILLIS = 5 * 60_000L
        const val MIN_RATE_MILLIS = 1_000L
    }
}

internal enum class SafariBiome(val label: String) { CAVERN("Cavern"), FOREST("Forest"), HAUNTED("Haunted"), ICY("Icy") }

internal enum class SafariShard(val shard: String, val biome: SafariBiome, val rarity: ShardRarity) {
    CAVERNFISH("Cavernfish", SafariBiome.CAVERN, ShardRarity.COMMON),
    FLITTER("Flitter", SafariBiome.CAVERN, ShardRarity.COMMON),
    SHYWORM("Shyworm", SafariBiome.CAVERN, ShardRarity.COMMON),
    DRIFTLING("Driftling", SafariBiome.CAVERN, ShardRarity.UNCOMMON),
    CHUCKWALLA("Chuckwalla", SafariBiome.CAVERN, ShardRarity.RARE),
    ROCKMITE("Rockmite", SafariBiome.CAVERN, ShardRarity.RARE),
    SCRAPPY("Scrappy", SafariBiome.CAVERN, ShardRarity.RARE),
    SNOOZLE("Snoozle", SafariBiome.CAVERN, ShardRarity.RARE),
    GEMZIE("Gemzie", SafariBiome.CAVERN, ShardRarity.EPIC),
    FOXTROT("Foxtrot", SafariBiome.FOREST, ShardRarity.COMMON),
    HONEYBUG("Honeybug", SafariBiome.FOREST, ShardRarity.UNCOMMON),
    HIDEONFLOOR("Hideonfloor", SafariBiome.FOREST, ShardRarity.RARE),
    TREEFROG("Treefrog", SafariBiome.FOREST, ShardRarity.UNCOMMON),
    WOODCHUCKER("Woodchucker", SafariBiome.FOREST, ShardRarity.UNCOMMON),
    FLUFFLING("Fluffling", SafariBiome.FOREST, ShardRarity.RARE),
    BLUEBIRD("Bluebird", SafariBiome.FOREST, ShardRarity.UNCOMMON),
    PARAKEET("Parakeet", SafariBiome.FOREST, ShardRarity.RARE),
    MACAW("Macaw", SafariBiome.FOREST, ShardRarity.LEGENDARY),
    SOLSNATCHER("Solsnatcher", SafariBiome.HAUNTED, ShardRarity.UNCOMMON),
    BLOODBAT("Bloodbat", SafariBiome.HAUNTED, ShardRarity.UNCOMMON),
    LITTERBUG("Litterbug", SafariBiome.HAUNTED, ShardRarity.UNCOMMON),
    AREITA("Areita", SafariBiome.HAUNTED, ShardRarity.UNCOMMON),
    DUPLICO("Duplico", SafariBiome.HAUNTED, ShardRarity.UNCOMMON),
    GAZER("Gazer", SafariBiome.HAUNTED, ShardRarity.UNCOMMON),
    HIDEONWALL("Hideonwall", SafariBiome.HAUNTED, ShardRarity.RARE),
    GIMMIEGOLD("Gimmiegold", SafariBiome.HAUNTED, ShardRarity.RARE),
    HIDEYHO("Hideyho", SafariBiome.HAUNTED, ShardRarity.RARE),
    DOOMSPIRAL("Doomspiral", SafariBiome.HAUNTED, ShardRarity.LEGENDARY),
    STRONGARM("Strongarm", SafariBiome.ICY, ShardRarity.COMMON),
    POLARIS("Polaris", SafariBiome.ICY, ShardRarity.UNCOMMON),
    BILLYGOAT("Billygoat", SafariBiome.ICY, ShardRarity.RARE),
    TEPID("Tepid", SafariBiome.ICY, ShardRarity.COMMON),
    NOZZLENOSE("Nozzlenose", SafariBiome.ICY, ShardRarity.RARE),
    MANTIS_SHRIMP("Mantis Shrimp", SafariBiome.ICY, ShardRarity.RARE),
    SHUDDERSQUID("Shuddersquid", SafariBiome.ICY, ShardRarity.UNCOMMON),
    TROODON("Troodon", SafariBiome.ICY, ShardRarity.RARE),
    WUMPA("Wumpa", SafariBiome.ICY, ShardRarity.LEGENDARY),
}

internal object SafariChecklist {
    fun lines(progress: Map<String, ShardProgress>): List<String> {
        if (progress.isEmpty()) return listOf("open your attribute menu to sync")
        return buildList {
            for (biome in SafariBiome.entries) {
                val shards = SafariShard.entries.filter { it.biome == biome }
                val needed = shards.filter { progress[it.shard]?.maxed != true }
                add("${biome.label}: ${shards.size - needed.size}/${shards.size}")
                for (shard in needed) add("  ${shard.shard}: ${status(shard, progress[shard.shard])}")
            }
        }
    }

    private fun status(shard: SafariShard, progress: ShardProgress?): String {
        if (progress == null) return "?"
        val toMax = ShardMath.toMax(progress.rarity ?: shard.rarity, progress.level, progress.toNext)
        return "${progress.level}/${ShardMath.MAX_LEVEL} ($toMax to max)"
    }
}

internal object AttributeTooltip {
    fun lines(progress: ShardProgress, rarity: ShardRarity, buyPrice: Double?): List<String> {
        if (progress.maxed) return listOf("attribute maxed")
        val toNext = ShardMath.toNext(rarity, progress.level, progress.toNext)
        val toMax = ShardMath.toMax(rarity, progress.level, progress.toNext)
        return buildList {
            add("attribute level: ${progress.level}/${ShardMath.MAX_LEVEL}")
            toNext?.let { add("to next level: $it") }
            add("to max: $toMax")
            val missing = (toMax - (progress.owned ?: 0)).coerceAtLeast(0)
            if (missing > 0 && buyPrice != null) add("cost to max: ${formatCoins(buyPrice * missing)}")
        }
    }
}

internal class ShardProgressStore(private val path: Path) {
    fun load(): Map<String, Map<String, ShardProgress>> = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString<Map<String, Map<String, ShardProgress>>>(content)
    }.orEmpty()

    fun save(profiles: Map<String, Map<String, ShardProgress>>) {
        JsonFiles.writeAtomic(path, "gsm-shard-progress-",
            JsonFiles.prettyJson.encodeToString<Map<String, Map<String, ShardProgress>>>(profiles.toSortedMap()))
    }
}
