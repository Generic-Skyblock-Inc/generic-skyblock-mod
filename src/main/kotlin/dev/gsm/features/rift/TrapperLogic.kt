package dev.gsm.features.rift

import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import java.nio.file.Path
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal object TrapperLogic {
    enum class Animal(val label: String) { COW("Cow"), HORSE("Horse"), SHEEP("Sheep"), PIG("Pig"), RABBIT("Rabbit"), CHICKEN("Chicken") }

    private val rarityColors = mapOf(
        "TRACKABLE" to 0xFFCDD6F4.toInt(),
        "UNTRACKABLE" to 0xFFA6E3A1.toInt(),
        "UNDETECTED" to 0xFF89B4FA.toInt(),
        "ENDANGERED" to 0xFFCBA6F7.toInt(),
        "ELUSIVE" to 0xFFF9E2AF.toInt(),
    )

    fun rarityColor(rarity: String?): Int? = rarity?.let { rarityColors[it.uppercase(Locale.ROOT)] }

    enum class MobArea(val label: String, val x: Int, val y: Int, val z: Int) {
        OASIS("Oasis", 126, 77, -456),
        MUSHROOM_GORGE("Mushroom Gorge", 300, 80, -509),
        OVERGROWN_CAVE("Overgrown Mushroom Cave", 242, 60, -389),
        DESERT_SETTLEMENT("Desert Settlement", 184, 86, -384),
        GLOWING_CAVE("Glowing Mushroom Cave", 199, 50, -512),
        DESERT_MOUNTAIN("Desert Mountain", 255, 148, -518);

        companion object {
            fun of(label: String): MobArea? = entries.firstOrNull { it.label.equals(label.trim(), ignoreCase = true) }
        }
    }

    sealed interface ChatEvent {
        data class QuestStarted(val rarity: String, val area: MobArea?, val areaName: String) : ChatEvent
        data object AnimalDied : ChatEvent
        data object OutOfTime : ChatEvent
        data class Height(val offset: Int) : ChatEvent
        data object ExactHeight : ChatEvent
        data class Pelts(val amount: Int, val selfKill: Boolean) : ChatEvent
    }

    const val CALL_TREVOR_COMMAND = "/call trevor"
    const val COOLDOWN_MS = 20_000L
    private const val PROMPT_COMMAND = "/chatprompt "
    private const val PROMPT_TEXT = "Click an option: [YES] - [NO]"
    private val questStarted = Regex("""^\[NPC] Trevor: You can find your (\w+) animal near the (.+)\.$""")
    private val height = Regex("""^The target is around (\d+) blocks (above|below), at a -?\d+ degrees angle!$""")
    private val killPelts = Regex("""^Killing the animal rewarded you (\d+) pelts?\.$""")
    private val selfKillPelts = Regex("""^Your mob died randomly, you are rewarded (\d+) pelts?\.$""")
    private val trapperHealths = setOf(100, 200, 500, 1_000, 2_000, 5_000, 10_000, 30_000)
    private val compass = listOf("S", "SW", "W", "NW", "N", "NE", "E", "SE")

    fun chat(message: String): ChatEvent? {
        val text = message.trim()
        questStarted.matchEntire(text)?.let { match ->
            val (rarity, areaName) = match.destructured
            return ChatEvent.QuestStarted(rarity, MobArea.of(areaName), areaName)
        }
        height.matchEntire(text)?.let { match ->
            val blocks = match.groupValues[1].toInt()
            return ChatEvent.Height(if (match.groupValues[2] == "above") blocks else -blocks)
        }
        killPelts.matchEntire(text)?.let { return ChatEvent.Pelts(it.groupValues[1].toInt(), selfKill = false) }
        selfKillPelts.matchEntire(text)?.let { return ChatEvent.Pelts(it.groupValues[1].toInt(), selfKill = true) }
        return when (text) {
            "Return to the Trapper soon to get a new animal to hunt!" -> ChatEvent.AnimalDied
            "You ran out of time and the animal disappeared!" -> ChatEvent.OutOfTime
            "You are at the exact height!" -> ChatEvent.ExactHeight
            else -> null
        }
    }

    fun isAcceptPrompt(message: String): Boolean = message.contains(PROMPT_TEXT)

    fun acceptCommand(clickCommands: List<String>): String? =
        clickCommands.firstOrNull { it.startsWith(PROMPT_COMMAND) && it.trimEnd().endsWith(" YES") }

    fun isTrapperHealth(baseMaxHealth: Int): Boolean =
        baseMaxHealth in trapperHealths || (baseMaxHealth % 2 == 0 && baseMaxHealth / 2 in trapperHealths)

    fun heading(dx: Double, dz: Double): String {
        val degrees = Math.toDegrees(atan2(-dx, dz))
        val index = Math.floorMod((degrees / 45.0).roundToInt(), compass.size)
        return compass[index]
    }

    fun horizontalDistance(dx: Double, dz: Double): Int = sqrt(dx * dx + dz * dz).roundToInt()
}

internal class TrapperQuest {
    enum class Status { READY, WAITING, ACTIVE }

    var area: TrapperLogic.MobArea? = null
        private set
    var areaName: String? = null
        private set
    var rarity: String? = null
        private set
    var targetY: Int? = null
        private set
    private var active = false
    private var readyAtMs = Long.MIN_VALUE

    val isActive: Boolean get() = active

    fun apply(event: TrapperLogic.ChatEvent, now: Long, playerY: Int) {
        when (event) {
            is TrapperLogic.ChatEvent.QuestStarted -> {
                active = true
                area = event.area
                areaName = event.areaName
                rarity = event.rarity
                targetY = null
                readyAtMs = now + TrapperLogic.COOLDOWN_MS
            }
            TrapperLogic.ChatEvent.AnimalDied, TrapperLogic.ChatEvent.OutOfTime -> finish()
            is TrapperLogic.ChatEvent.Height -> if (active) targetY = playerY + event.offset
            TrapperLogic.ChatEvent.ExactHeight -> if (active) targetY = playerY
            is TrapperLogic.ChatEvent.Pelts -> Unit
        }
    }

    fun status(now: Long): Status = when {
        active -> Status.ACTIVE
        now < readyAtMs -> Status.WAITING
        else -> Status.READY
    }

    fun cooldownLeftMs(now: Long): Long = (readyAtMs - now).coerceAtLeast(0L)

    fun reset() {
        finish()
        readyAtMs = Long.MIN_VALUE
    }

    private fun finish() {
        active = false
        area = null
        areaName = null
        rarity = null
        targetY = null
    }
}

internal class TrapperSession {
    var quests = 0
        private set
    var pelts = 0
        private set
    var kills = 0
        private set
    var selfKills = 0
        private set
    private var startedAtMs: Long? = null

    fun apply(event: TrapperLogic.ChatEvent, now: Long) {
        when (event) {
            is TrapperLogic.ChatEvent.QuestStarted -> {
                if (startedAtMs == null) startedAtMs = now
                quests++
            }
            is TrapperLogic.ChatEvent.Pelts -> {
                pelts += event.amount
                if (event.selfKill) selfKills++ else kills++
            }
            else -> Unit
        }
    }

    fun peltsPerHour(now: Long): Int? {
        val start = startedAtMs ?: return null
        val elapsed = now - start
        if (elapsed < MIN_RATE_MS) return null
        return (pelts * HOUR_MS / elapsed).toInt()
    }

    fun lines(now: Long): List<String> {
        if (quests == 0 && pelts == 0) return emptyList()
        val rate = peltsPerHour(now)?.let { String.format(Locale.ROOT, " (%,d/h)", it) }.orEmpty()
        return listOf(
            String.format(Locale.ROOT, "Pelts: %,d%s", pelts, rate),
            "Quests: $quests · kills $kills · died $selfKills",
        )
    }

    fun reset() {
        quests = 0
        pelts = 0
        kills = 0
        selfKills = 0
        startedAtMs = null
    }

    private companion object {
        const val HOUR_MS = 3_600_000L
        const val MIN_RATE_MS = 60_000L
    }
}

@Serializable
internal data class TrapperTotals(
    val pelts: Long = 0,
    val quests: Int = 0,
    val kills: Int = 0,
    val selfKills: Int = 0,
    val animals: Map<String, Int> = emptyMap(),
)

internal class TrapperTracker {
    var totals = TrapperTotals()
        private set
    private var questRarity: String? = null

    fun restore(saved: TrapperTotals) {
        totals = saved
        questRarity = null
    }

    fun apply(event: TrapperLogic.ChatEvent): Boolean {
        when (event) {
            is TrapperLogic.ChatEvent.QuestStarted -> {
                questRarity = event.rarity.uppercase(Locale.ROOT)
                totals = totals.copy(quests = totals.quests + 1)
            }
            is TrapperLogic.ChatEvent.Pelts -> {
                val rarity = questRarity
                questRarity = null
                totals = totals.copy(
                    pelts = totals.pelts + event.amount,
                    kills = totals.kills + if (event.selfKill) 0 else 1,
                    selfKills = totals.selfKills + if (event.selfKill) 1 else 0,
                    animals = if (rarity == null) totals.animals else totals.animals + (rarity to (totals.animals[rarity] ?: 0) + 1),
                )
            }
            else -> return false
        }
        return true
    }

    fun lines(): List<String> {
        if (totals == TrapperTotals()) return emptyList()
        val ordered = totals.animals.entries.sortedBy { (rarity, _) -> RARITIES.indexOf(rarity).let { if (it < 0) RARITIES.size else it } }
        return buildList {
            add(String.format(Locale.ROOT, "total pelts: %,d", totals.pelts))
            add("total quests: ${totals.quests} · kills ${totals.kills} · died ${totals.selfKills}")
            if (ordered.isNotEmpty()) add(ordered.joinToString(" · ") { (rarity, amount) -> "${rarity.lowercase(Locale.ROOT)} $amount" })
        }
    }

    private companion object {
        val RARITIES = listOf("TRACKABLE", "UNTRACKABLE", "UNDETECTED", "ENDANGERED", "ELUSIVE")
    }
}

internal class TrapperTotalsStore(private val path: Path) {
    fun load(): Map<String, TrapperTotals> = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString<Map<String, TrapperTotals>>(content)
    }.orEmpty()

    fun save(totals: Map<String, TrapperTotals>) {
        JsonFiles.writeAtomic(path, "gsm-trapper-", JsonFiles.prettyJson.encodeToString<Map<String, TrapperTotals>>(totals.toSortedMap()))
    }
}
