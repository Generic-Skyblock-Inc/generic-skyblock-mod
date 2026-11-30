package dev.gsm.features.dungeons

import dev.gsm.util.stripFormatting
import kotlin.math.abs

data class QuizOption(val letter: Char, val text: String)
data class NumberedExperimentSlot(val index: Int, val number: Int)

object PuzzleSolvers {
    private val npcLine = Regex("""\[NPC] ([A-Za-z][A-Za-z' -]*): (.+)""")
    private val weirdoClues = setOf(
        "the reward is not in my chest",
        "my chest doesn't have the reward. we are all telling the truth",
        "my chest has the reward and i'm telling the truth",
        "the reward isn't in any of our chests",
    )
    private val namedWeirdoClue = Regex(
        """(?:at least one of them is lying, and the reward is not in [a-z-]+'s chest|both of them are telling the truth\. also, [a-z-]+ has the reward in their chest)""",
    )
    private val optionLine = Regex("""(?:([ⓐⓑⓒ])|([ABC])[.)])\s+(.+)""")
    private val whitespace = Regex("""\s+""")

    private val bossTitles = mapOf(
        "bonzo" to "new necromancer",
        "scarf" to "apprentice necromancer",
        "the professor" to "professor",
        "thorn" to "shaman necromancer",
        "livid" to "master necromancer",
        "sadan" to "necromancer lord",
        "the watcher" to "stalker",
        "maxor, storm, goldor, and necron" to "the wither lords",
        "maxor" to "the wither lords",
        "storm" to "the wither lords",
        "goldor" to "the wither lords",
        "necron" to "the wither lords",
    )
    private val fairySouls = mapOf(
        "backwater bayou" to 5, "crimson isle" to 29, "deep caverns" to 21, "dungeon hub" to 7,
        "gold mine" to 12, "hub" to 80, "jerry's workshop" to 5, "spider's den" to 19,
        "end" to 12, "farming islands" to 20, "park" to 12,
    )
    private val wrongSpiders = setOf("zombie spider", "cave spider", "wither skeleton", "dashing spooder", "broodfather", "night spider")
    private val wrongDragons = setOf(
        "zoomer dragon", "zombie dragon", "weak dragon", "stonk dragon", "holy dragon", "boomer dragon",
        "booger dragon", "older dragon", "elder dragon", "stable dragon", "professor dragon",
    )

    fun threeWeirdos(line: String): String? {
        val match = npcLine.matchEntire(stripFormatting(line).trim()) ?: return null
        val (name, dialogue) = match.destructured
        val clue = normalize(dialogue)
        return name.takeIf { clue in weirdoClues || namedWeirdoClue.matches(clue) }
    }

    fun quizOption(line: String): QuizOption? {
        val match = optionLine.matchEntire(stripFormatting(line).trim()) ?: return null
        val (circled, plain, answer) = match.destructured
        val letter = if (circled.isEmpty()) plain.single() else 'A' + "ⓐⓑⓒ".indexOf(circled.single())
        return QuizOption(letter, answer)
    }

    fun quizAnswer(question: String, options: Collection<QuizOption>, epochSeconds: Long): QuizOption? {
        val answers = answers(question, epochSeconds)
        return options.singleOrNull { normalize(it.text) in answers }
    }

    internal fun knowsQuizQuestion(question: String, epochSeconds: Long): Boolean =
        answers(question, epochSeconds).isNotEmpty()

    internal fun quizAnswerBlock(letter: Char): RoomPos? = when (letter) {
        'A' -> RoomPos(20, 69, 6)
        'B' -> RoomPos(15, 69, 9)
        'C' -> RoomPos(10, 69, 6)
        else -> null
    }

    internal fun quizClickBlocked(answer: Char, clicked: RoomPos): Boolean {
        val option = "ABC".firstOrNull { letter ->
            val block = quizAnswerBlock(letter) ?: return@firstOrNull false
            abs(block.x - clicked.x) + abs(block.y - clicked.y) + abs(block.z - clicked.z) <= 1
        } ?: return false
        return option != answer
    }

    private fun answers(question: String, epochSeconds: Long): Set<String> {
        val key = normalize(question).replace("spiders den", "spider's den")
        if (key.startsWith("what is the status of ")) {
            return bossTitles[key.removePrefix("what is the status of ")]?.let(::setOf).orEmpty()
        }
        if (key.startsWith("how many fairy souls are there in ")) {
            val area = key.removePrefix("how many fairy souls are there in ").removePrefix("the ")
            return fairySouls[area]?.let { setOf("$it fairy souls") }.orEmpty()
        }
        return when (key) {
            "glass", "what is the name of the vendor in the hub who sells stained glass" -> setOf("wool weaver")
            "what skyblock year is it" -> setOf("year ${1 + Math.floorDiv(epochSeconds - 1_560_276_000L, 446_400L)}")
            "how many total fairy souls are there" -> setOf("289 fairy souls")
            "how many unique minions are there" -> setOf("61 minions")
            "what is the name of rick's brother" -> setOf("pat")
            "which brother is on the spider's den" -> setOf("rick")
            "what is the name of the lady of the nether" -> setOf("elle")
            "what is the name of the person that upgrades pets" -> setOf("kat")
            "which villager in the village gives you a rogue sword" -> setOf("jamie")
            "which of these is not a dragon in the end" -> wrongDragons
            "which of these enemies does not spawn in the spider's den" -> wrongSpiders
            "which of these monsters only spawns at night" -> setOf("zombie villager", "ghast")
            else -> emptySet()
        }
    }

    fun numberedSlot(index: Int, hoverName: String): NumberedExperimentSlot? =
        stripFormatting(hoverName).trim().toIntOrNull()?.takeIf { it in 1..36 }
            ?.let { NumberedExperimentSlot(index, it) }

    fun ultrasequencer(slots: Collection<NumberedExperimentSlot>): List<Int> {
        val sorted = slots.sortedBy(NumberedExperimentSlot::number)
        if (sorted.withIndex().any { (index, slot) -> slot.number != index + 1 }) return emptyList()
        return sorted.map(NumberedExperimentSlot::index)
    }

    fun chronomatronColor(item: String): String? =
        chronoMaterials.firstOrNull(item::endsWith)?.let { item.removeSuffix(it).takeIf(String::isNotEmpty) }

    private val chronoMaterials = listOf("_terracotta", "_stained_glass", "_stained_glass_pane")

    private fun normalize(text: String): String =
        whitespace.replace(stripFormatting(text).lowercase().replace('’', '\'').trim(), " ")
            .trimEnd('!', '.', '?')
}

internal enum class ExperimentPhase { REMEMBER, REPLAY, INACTIVE }

internal class ExperimentPattern(private val chronomatron: Boolean) {
    private var phase = ExperimentPhase.INACTIVE
    private val colors = mutableListOf<String>()
    private var previousColors = emptyList<String>()
    private var lastFlash: String? = null
    private var replayBoard = emptyMap<String, Int>()
    private var numbered = emptyList<Int>()
    private var expectedNumbers = 0
    private var played = 0

    val nextSlot: Int?
        get() = if (phase != ExperimentPhase.REPLAY) null else {
            if (chronomatron) colors.getOrNull(played)?.let(replayBoard::get) else numbered.getOrNull(played)
        }

    fun observe(
        nextPhase: ExperimentPhase,
        flash: String? = null,
        numbers: List<NumberedExperimentSlot> = emptyList(),
        board: Map<String, Int> = emptyMap(),
    ) {
        if (nextPhase != phase) {
            when (nextPhase) {
                ExperimentPhase.INACTIVE -> {
                    colors.clear()
                    previousColors = emptyList()
                    numbered = emptyList()
                    expectedNumbers = 0
                }
                ExperimentPhase.REMEMBER -> {
                    previousColors = colors.toList()
                    colors.clear()
                    expectedNumbers = if (numbered.isEmpty()) 0 else numbered.size + 1
                    numbered = emptyList()
                }
                ExperimentPhase.REPLAY -> {
                    if (phase != ExperimentPhase.REMEMBER ||
                        previousColors.isNotEmpty() &&
                        (colors.size != previousColors.size + 1 || colors.take(previousColors.size) != previousColors)
                    ) colors.clear()
                    if (phase != ExperimentPhase.REMEMBER || numbered.size < expectedNumbers) numbered = emptyList()
                    played = 0
                }
            }
            phase = nextPhase
            lastFlash = null
        }
        if (phase == ExperimentPhase.REPLAY) replayBoard = board
        if (phase != ExperimentPhase.REMEMBER) return
        if (chronomatron) {
            if (flash != null && flash != lastFlash) colors.add(flash)
            lastFlash = flash
        } else {
            expectedNumbers = maxOf(expectedNumbers, numbers.maxOfOrNull(NumberedExperimentSlot::number) ?: 0)
            val shown = PuzzleSolvers.ultrasequencer(numbers)
            if (shown.size >= expectedNumbers) numbered = shown
        }
    }

    fun played(slot: Int) {
        if (nextSlot == slot) played++
    }
}
