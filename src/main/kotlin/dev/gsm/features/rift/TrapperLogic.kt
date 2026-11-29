package dev.gsm.features.rift

import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal object TrapperLogic {
    enum class Animal(val label: String) { COW("Cow"), HORSE("Horse"), SHEEP("Sheep"), PIG("Pig"), RABBIT("Rabbit"), CHICKEN("Chicken") }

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
    }

    const val CALL_TREVOR_COMMAND = "/call trevor"
    const val COOLDOWN_MS = 20_000L
    private const val PROMPT_COMMAND = "/chatprompt "
    private const val PROMPT_TEXT = "Click an option: [YES] - [NO]"
    private val questStarted = Regex("""^\[NPC] Trevor: You can find your (\w+) animal near the (.+)\.$""")
    private val height = Regex("""^The target is around (\d+) blocks (above|below), at a -?\d+ degrees angle!$""")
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
