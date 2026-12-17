package dev.gsm.features.events

import dev.gsm.core.config.GsmPaths
import dev.gsm.util.JsonStore
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import java.nio.file.Path
import java.util.UUID

internal object HoppityChat {
    enum class Rarity { COMMON, UNCOMMON, RARE, EPIC, LEGENDARY, MYTHIC, DIVINE }

    sealed interface Message {
        data class EggFound(val meal: HoppityLogic.Meal?) : Message
        data class RabbitFound(val name: String, val rarity: Rarity?) : Message
        data class NewRabbit(val reward: String) : Message
        data class Duplicate(val chocolate: Long) : Message
        data object CallStarted : Message
        data object CallAnswered : Message
        data class TimeTower(val durationMs: Long) : Message
    }

    private val mealNames = HoppityLogic.Meal.entries.joinToString("|") { it.displayName }
    private val eggFound = Regex("""HOPPITY'S HUNT You found a (?:Chocolate ($mealNames) Egg(?: [^\r\n]+)?|Hitman Egg)!""")
    private val rabbitFound = Regex("""HOPPITY'S HUNT You found (?!an? )(.+?)(?: \((COMMON|UNCOMMON|RARE|EPIC|LEGENDARY|MYTHIC|DIVINE)\))?!""")
    private val newRabbit = Regex("""NEW RABBIT! (.+)""")
    private val duplicate = Regex("""DUPLICATE RABBIT! \+(\d{1,3}(?:,\d{3})*) Chocolate""")
    private val callStarted = Regex("""✆ Hoppity ✆.*""")
    private val timeTower = Regex("""TIME TOWER! Your Chocolate Factory production has increased by \+[\d.]+x for (\d+)h!""")
    private val callAnswered = Regex("""\[NPC] Hoppity: ✆ What's up, .+\?""")

    fun parse(raw: String): Message? {
        val line = stripFormatting(raw).trim().replace('’', '\'')
        eggFound.matchEntire(line)?.let { match ->
            val meal = match.groupValues[1].takeIf(String::isNotEmpty)?.let { name ->
                HoppityLogic.Meal.entries.first { it.displayName == name }
            }
            return Message.EggFound(meal)
        }
        rabbitFound.matchEntire(line)?.let { match ->
            return Message.RabbitFound(match.groupValues[1], match.groups[2]?.value?.let(Rarity::valueOf))
        }
        newRabbit.matchEntire(line)?.let { return Message.NewRabbit(it.groupValues[1].trim()) }
        duplicate.matchEntire(line)?.let { match ->
            return SkyBlockNumbers.parseGroupedLong(match.groupValues[1])?.let(Message::Duplicate)
        }
        if (callStarted.matches(line)) return Message.CallStarted
        if (callAnswered.matches(line)) return Message.CallAnswered
        timeTower.matchEntire(line)?.let { match ->
            return match.groupValues[1].toLongOrNull()?.let { Message.TimeTower(it * HOUR_MS) }
        }
        return null
    }

    fun isCompactable(message: Message): Boolean =
        message is Message.EggFound || message is Message.RabbitFound || message is Message.NewRabbit || message is Message.Duplicate

    class CompactChat(private val waitMs: Long = COMPACT_WAIT_MS) {
        private var egg: Message.EggFound? = null
        private var rabbit: Message.RabbitFound? = null
        private var startedAt = 0L

        fun accept(message: Message, now: Long): String? {
            val flushed = when (message) {
                is Message.EggFound -> pending()?.also { reset() }
                is Message.RabbitFound -> if (rabbit != null) pending()?.also { reset() } else null
                else -> null
            }
            if (egg == null && rabbit == null) startedAt = now
            when (message) {
                is Message.EggFound -> egg = message
                is Message.RabbitFound -> rabbit = message
                is Message.NewRabbit -> return finish("new rabbit ${message.reward.lowercase().removeSuffix("!")}")
                is Message.Duplicate -> return finish("duplicate +${formatCoins(message.chocolate.toDouble())} chocolate")
                else -> Unit
            }
            return flushed
        }

        fun expire(now: Long): String? {
            if (egg == null && rabbit == null || now - startedAt < waitMs) return null
            return pending().also { reset() }
        }

        fun clear() = reset()

        private fun finish(outcome: String): String {
            val parts = listOfNotNull(eggLabel(), rabbitLabel(), outcome)
            reset()
            return line(parts)
        }

        private fun pending(): String? = listOfNotNull(eggLabel(), rabbitLabel()).takeIf { it.isNotEmpty() }?.let(::line)

        private fun line(parts: List<String>): String = parts.joinToString(", ", prefix = "hoppity: ")

        private fun eggLabel(): String? = egg?.let { "${it.meal?.displayName?.lowercase() ?: "hitman"} egg" }

        private fun rabbitLabel(): String? = rabbit?.let { found ->
            found.name + found.rarity?.let { " (${it.name.lowercase()})" }.orEmpty()
        }

        private fun reset() {
            egg = null
            rabbit = null
        }
    }

    @Serializable
    data class Summary(
        val year: Long,
        val eggs: Map<String, Int> = emptyMap(),
        val newRabbits: Map<Rarity, Int> = emptyMap(),
        val duplicates: Map<Rarity, Int> = emptyMap(),
        val duplicateChocolate: Long = 0,
        val reported: Boolean = false,
    ) {
        val isEmpty: Boolean get() = eggs.isEmpty() && newRabbits.isEmpty() && duplicates.isEmpty()
    }

    class SummaryTracker {
        var summary: Summary? = null
            private set
        private var lastRarity: Rarity? = null

        fun load(saved: Summary?) {
            summary = saved
        }

        fun record(message: Message, huntYear: Long?): Boolean {
            if (huntYear == null) return false
            val current = summary?.takeIf { it.year == huntYear } ?: Summary(huntYear)
            val next = when (message) {
                is Message.EggFound -> current.copy(eggs = current.eggs.increment(message.meal?.displayName ?: HITMAN))
                is Message.RabbitFound -> {
                    lastRarity = message.rarity
                    return false
                }
                is Message.NewRabbit -> lastRarity?.let { current.copy(newRabbits = current.newRabbits.increment(it)) }
                is Message.Duplicate -> lastRarity?.let {
                    current.copy(duplicates = current.duplicates.increment(it), duplicateChocolate = current.duplicateChocolate + message.chocolate)
                }
                else -> null
            } ?: return false
            if (message is Message.NewRabbit || message is Message.Duplicate) lastRarity = null
            summary = next
            return true
        }

        fun reportDue(huntYear: Long?): Summary? {
            val current = summary ?: return null
            if (current.reported || current.isEmpty || current.year == huntYear) return null
            summary = current.copy(reported = true)
            return current
        }

        fun clearPending() {
            lastRarity = null
        }
    }

    fun summaryLines(summary: Summary): List<String> = buildList {
        add("hoppity hunt year ${summary.year}")
        val eggOrder = HoppityLogic.Meal.entries.map { it.displayName } + HITMAN
        val eggs = eggOrder.mapNotNull { name -> summary.eggs[name]?.let { "${name.lowercase()} $it" } }
        add("eggs: ${summary.eggs.values.sum()}" + eggs.joinToString(", ", " (", ")").takeIf { eggs.isNotEmpty() }.orEmpty())
        add("new rabbits: ${summary.newRabbits.values.sum()}" + rarities(summary.newRabbits))
        add("duplicates: ${summary.duplicates.values.sum()}" + rarities(summary.duplicates))
        if (summary.duplicateChocolate > 0) add("duplicate chocolate: +${formatCoins(summary.duplicateChocolate.toDouble())}")
    }

    private fun rarities(counts: Map<Rarity, Int>): String {
        if (counts.isEmpty()) return ""
        return Rarity.entries.mapNotNull { rarity -> counts[rarity]?.let { "${rarity.name.lowercase()} $it" } }.joinToString(", ", " (", ")")
    }

    private fun <K> Map<K, Int>.increment(key: K): Map<K, Int> = this + (key to (this[key] ?: 0) + 1)

    private const val HITMAN = "Hitman"
    private const val HOUR_MS = 3_600_000L
    private const val COMPACT_WAIT_MS = 1_500L
}

internal class HoppitySummaryStore(path: Path) : JsonStore<HoppityChat.Summary?>(path, "gsm-hoppity-", HoppityChat.Summary.serializer(), null) {
    constructor(paths: GsmPaths, uuid: UUID, profile: String) :
        this(paths.profileFile(uuid.toString(), profile, "hoppity", "hoppity", paths.resolveFile(paths.hoppitySummaryFile)))
}
