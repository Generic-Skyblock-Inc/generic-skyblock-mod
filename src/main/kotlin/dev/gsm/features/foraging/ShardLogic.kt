package dev.gsm.features.foraging

import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ActiveClock
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.SortedMapStore
import dev.gsm.util.cleanText
import dev.gsm.util.formatCoins
import dev.gsm.util.hourlyRate
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import kotlinx.serialization.serializer
import java.nio.file.Path

internal enum class ShardRarity(val letter: Char, val levelCosts: List<Int>, val color: Int) {
    COMMON('C', listOf(1, 3, 5, 6, 7, 8, 10, 14, 18, 24), 0xFFFFFFFF.toInt()),
    UNCOMMON('U', listOf(1, 2, 3, 4, 5, 6, 7, 8, 12, 16), 0xFF55FF55.toInt()),
    RARE('R', listOf(1, 2, 3, 3, 4, 4, 5, 6, 8, 12), 0xFF5555FF.toInt()),
    EPIC('E', listOf(1, 1, 2, 2, 3, 3, 4, 4, 5, 7), 0xFFAA00AA.toInt()),
    LEGENDARY('L', listOf(1, 1, 1, 2, 2, 2, 3, 3, 4, 5), 0xFFFFAA00.toInt());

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

    fun withOwnedChange(delta: Int): ShardProgress =
        owned?.let { copy(owned = (it.toLong() + delta).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()) } ?: this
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
    private val fusionCost = Regex("""Required to fuse: ([\d,]+)""")

    fun huntingBox(name: String, lore: List<String>): ShardInfo? {
        val plain = lore.map(::cleanText)
        val owned = plain.firstNotNullOfOrNull { ownedLine.matchEntire(it) }
            ?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedLong)
            ?.coerceIn(0, Int.MAX_VALUE.toLong())?.toInt() ?: return null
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
        val plain = lore.map(::cleanText)
        val source = plain.firstNotNullOfOrNull { sourceLine.matchEntire(it) } ?: return null
        val title = cleanText(name)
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
        val plain = lore.map(::cleanText)
        val rarity = rarityFromId(plain) ?: return null
        val shard = shardNameOf(name) ?: return null
        val ability = plain.firstOrNull()?.let { trailingRoman.matchEntire(it)?.groupValues?.get(1) ?: it }?.takeIf(String::isNotBlank)
        return ShardItem(shard, ability, rarity)
    }

    fun fusionInput(name: String, lore: List<String>): ShardQuantity? {
        val shard = shardNameOf(name) ?: return null
        val amount = lore.firstNotNullOfOrNull { fusionCost.matchEntire(cleanText(it))?.groupValues?.get(1) }
            ?.let(SkyBlockNumbers::parseGroupedInt)?.takeIf { it > 0 } ?: return null
        return ShardQuantity(shard, amount)
    }

    fun shardNameOf(name: String): String? = shardName.matchEntire(cleanText(name))?.groupValues?.get(1)?.takeIf(String::isNotBlank)

    private fun rarityFromId(plain: List<String>): ShardRarity? =
        plain.firstNotNullOfOrNull { idLine.find(it) }?.groupValues?.get(1)?.single()?.let(ShardRarity::ofLetter)

    private fun syphon(plain: List<String>): Int? =
        plain.firstNotNullOfOrNull { syphonLine.matchEntire(it) }?.groupValues?.get(1)?.toIntOrNull()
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

internal data class ShardQuantity(val name: String, val amount: Int)

internal data class ShardFusion(val output: String, val first: ShardQuantity, val second: ShardQuantity) {
    fun spentBy(gain: ShardGain): List<ShardQuantity> =
        if (gain.source == ShardSource.FUSION && gain.name == output) listOf(first, second) else emptyList()
}

internal fun MutableMap<String, ShardProgress>.applyShardBoxGain(gain: ShardGain, fusion: ShardFusion?): Boolean {
    if (!gain.source.addsToBox) return false
    var changed = false
    fun changeOwned(shard: String, delta: Int) {
        val current = get(shard) ?: return
        val updated = current.withOwnedChange(delta)
        if (current == updated) return
        put(shard, updated)
        changed = true
    }
    fusion?.spentBy(gain)?.forEach { changeOwned(it.name, -it.amount) }
    changeOwned(gain.name, gain.amount)
    return changed
}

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
            if (pattern.source == ShardSource.FISHING && name == "Prismarine") return null
            val rawAmount = if (pattern.hasAmount) match.groups["amount"]?.value else null
            val amount = if (rawAmount == null) 1 else rawAmount.toIntOrNull()?.takeIf { it > 0 } ?: return null
            return ShardGain(name, amount, pattern.source)
        }
        return null
    }

    fun syphon(line: String): ShardSyphon? {
        val match = syphon.matchEntire(stripFormatting(line).trim()) ?: return null
        val (amount, ability, level, toNext) = match.destructured
        val spent = amount.toIntOrNull()?.takeIf { it > 0 } ?: return null
        val parsedLevel = level.toIntOrNull()?.takeIf { it in 1..ShardMath.MAX_LEVEL } ?: return null
        val remaining = if (toNext.isEmpty()) null else toNext.toIntOrNull() ?: return null
        return ShardSyphon(ability, spent, parsedLevel, remaining)
    }
}

internal object ShardMarket {
    fun bazaarId(shard: String): String =
        requireNotNull(SkyBlockItemUtil.shardBazaarId(shard)) { "not a shard name: $shard" }
}

internal class ShardSession {
    private val counts = linkedMapOf<String, Int>()
    private val clock = ActiveClock(MAX_IDLE_MILLIS)
    private var lastGainAt: Long? = null

    val total: Int get() = counts.values.sum()
    val hasActivity: Boolean get() = counts.isNotEmpty()

    fun record(gain: ShardGain, now: Long) {
        if (!gain.source.countsAsProfit || gain.amount <= 0) return
        counts[gain.name] = (counts[gain.name] ?: 0) + gain.amount
        clock.activity(now)
        lastGainAt = now
    }

    fun recentlyActive(now: Long): Boolean = lastGainAt?.let { now - it <= MAX_IDLE_MILLIS } == true

    fun shards(): List<Pair<String, Int>> = counts.entries.sortedByDescending { it.value }.map { it.key to it.value }

    fun value(price: (String) -> Double?): Double = counts.entries.sumOf { (name, amount) -> (price(name) ?: 0.0) * amount }

    fun perHour(amount: Double): Double? = hourlyRate(amount, clock.elapsed)

    fun tick(now: Long) = clock.tick(now)

    fun pause(now: Long) {
        clock.tick(now)
        clock.pause()
    }

    fun reset() {
        counts.clear()
        clock.reset()
        lastGainAt = null
    }

    fun hudLines(rows: Int, price: (String) -> Double?): List<HudLine> {
        if (!hasActivity) return emptyList()
        val value = value(price)
        return buildList {
            for ((name, amount) in shards().take(rows)) add(shardLine(name, amount, price(name)?.let { formatCoins(it * amount) }))
            add(shardsLine(total.toString(), perHour(total.toDouble())?.let(::formatCoins)))
            add(profitLine(formatCoins(value), perHour(value)?.let(::formatCoins)))
        }
    }

    companion object {
        private const val MAX_IDLE_MILLIS = 5 * 60_000L

        fun previewLines(): List<HudLine> = listOf(
            shardLine("Bluebird", 14, "42K"),
            shardLine("Parakeet", 6, "31K"),
            shardsLine("20", "96"),
            profitLine("73K", "350K"),
        )

        private fun shardLine(name: String, amount: Int, worth: String?): HudLine {
            val line = HudItems.line(name, amount.toString(), id = HudItems.idOf("$name Shard"))
            return if (worth == null) line else line + HudSpan(" ($worth)", HudText.COINS)
        }

        private fun shardsLine(total: String, perHour: String?): HudLine =
            withRate(HudText.line("Shards", total, HudText.AQUA), perHour)

        private fun profitLine(profit: String, perHour: String?): HudLine =
            withRate(HudText.line("Profit", profit, HudText.COINS), perHour)

        private fun withRate(line: HudLine, perHour: String?): HudLine =
            if (perHour == null) line else HudLine(line.spans + HudSpan(" ($perHour/hr)", HudText.MUTED))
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
    private const val UNSYNCED = "open your attribute menu to sync"

    fun lines(progress: Map<String, ShardProgress>): List<HudLine> {
        if (progress.isEmpty()) return listOf(HudText.text(UNSYNCED, HudText.WARN))
        return buildList {
            for (biome in SafariBiome.entries) {
                val shards = SafariShard.entries.filter { it.biome == biome }
                val needed = shards.filter { progress[it.shard]?.maxed != true }
                add(biomeLine(biome, shards.size - needed.size, shards.size))
                for (shard in needed) add(shardLine(shard, progress[shard.shard]))
            }
        }
    }

    fun previewLines(): List<HudLine> = listOf(
        biomeLine(SafariBiome.CAVERN, 7, 9),
        shardLine(SafariShard.ROCKMITE, ShardProgress(level = 4)),
        shardLine(SafariShard.GEMZIE, null),
        biomeLine(SafariBiome.FOREST, 9, 9),
    )

    private fun biomeLine(biome: SafariBiome, done: Int, total: Int): HudLine =
        HudText.line(biome.label, "$done/$total", HudText.progressColor(done, total))

    private fun shardLine(shard: SafariShard, progress: ShardProgress?): HudLine {
        val name = HudSpan("  ${shard.shard}", shard.rarity.color)
        val separator = HudSpan(": ", HudText.LABEL)
        val icon = HudItems.icon(HudItems.idOf("${shard.shard} Shard"))
        if (progress == null) return HudLine(listOf(name, separator, HudSpan("?", HudText.MUTED)), icon)
        val toMax = ShardMath.toMax(progress.rarity ?: shard.rarity, progress.level, progress.toNext)
        return HudLine(listOf(
            name, separator,
            HudSpan("${progress.level}/${ShardMath.MAX_LEVEL}", HudText.progressColor(progress.level, ShardMath.MAX_LEVEL)),
            HudSpan(" ($toMax to max)", HudText.MUTED),
        ), icon)
    }
}

internal object AttributeTooltip {
    fun lines(progress: ShardProgress, rarity: ShardRarity, buyPrice: Double?): List<String> {
        if (progress.maxed) return listOf("Attribute maxed")
        val toNext = ShardMath.toNext(rarity, progress.level, progress.toNext)
        val toMax = ShardMath.toMax(rarity, progress.level, progress.toNext)
        return buildList {
            add("Attribute level: ${progress.level}/${ShardMath.MAX_LEVEL}")
            toNext?.let { add("To next level: $it") }
            add("To max: $toMax")
            val missing = (toMax - (progress.owned ?: 0)).coerceAtLeast(0)
            if (missing > 0 && buyPrice != null) add("Cost to max: ${formatCoins(buyPrice * missing)}")
        }
    }
}

internal class ShardProgressStore(path: Path) :
    SortedMapStore<Map<String, ShardProgress>>(path, "gsm-shard-progress-", serializer(), Map<*, *>::isEmpty)
