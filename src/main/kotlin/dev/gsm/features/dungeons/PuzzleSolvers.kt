package dev.gsm.features.dungeons

import dev.gsm.util.stripFormatting

data class QuizOption(val letter: Char, val text: String)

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
        "backwater bayou" to setOf(5), "crimson isle" to setOf(29), "deep caverns" to setOf(21, 22),
        "dungeon hub" to setOf(7), "gold mine" to setOf(12), "golemforge" to setOf(15), "hub" to setOf(81),
        "jerry's workshop" to setOf(5), "spider's den" to setOf(19), "end" to setOf(12),
        "farming islands" to setOf(20), "park" to setOf(12),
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

    fun isCorrectQuizOption(question: String, option: QuizOption, epochSeconds: Long): Boolean =
        normalize(option.text) in answers(question, epochSeconds)

    internal fun knowsQuizQuestion(question: String, epochSeconds: Long): Boolean =
        answers(question, epochSeconds).isNotEmpty()

    internal fun quizAnswerBlock(letter: Char): RoomPos? = when (letter) {
        'A' -> RoomPos(20, 70, 6)
        'B' -> RoomPos(15, 70, 9)
        'C' -> RoomPos(10, 70, 6)
        else -> null
    }

    internal val quizAnswerLetters = listOf('A', 'B', 'C')

    internal class QuizTimer {
        var remainingTicks = 0
            private set

        val active: Boolean get() = remainingTicks > 0

        fun onChat(cleanLine: String) {
            val trimmed = cleanLine.trim()
            if (trimmed.startsWith("PUZZLE FAIL!")) {
                remainingTicks = 0
                return
            }
            if (!trimmed.startsWith("[STATUE] Oruo the Omniscient:")) return
            when {
                trimmed.contains("I am Oruo the Omniscient") -> remainingTicks = INTRO_TICKS
                trimmed.contains("answered the final question") || trimmed.contains("wrong answer") -> remainingTicks = 0
                trimmed.contains("answered Question #") -> remainingTicks = QUESTION_TICKS
            }
        }

        fun onServerTick() {
            if (remainingTicks > 0) remainingTicks--
        }

        fun clear() {
            remainingTicks = 0
        }

        fun formattedSeconds(): String = String.format(java.util.Locale.ROOT, "%.1fs", remainingTicks / 20.0)

        companion object {
            const val INTRO_TICKS = 220
            const val QUESTION_TICKS = 140
        }
    }

    private fun answers(question: String, epochSeconds: Long): Set<String> {
        val key = normalize(question).replace("spiders den", "spider's den")
        if (key.startsWith("what is the status of ")) {
            return bossTitles[key.removePrefix("what is the status of ")]?.let(::setOf).orEmpty()
        }
        if (key.startsWith("how many fairy souls are there in ")) {
            val area = key.removePrefix("how many fairy souls are there in ").removePrefix("the ")
            return fairySouls[area].orEmpty().mapTo(mutableSetOf()) { "$it fairy souls" }
        }
        return when (key) {
            "glass", "what is the name of the vendor in the hub who sells stained glass" -> setOf("wool weaver")
            "what skyblock year is it" -> setOf("year ${1 + Math.floorDiv(epochSeconds - 1_560_276_000L, 446_400L)}")
            "how many total fairy souls are there" -> setOf("295 fairy souls")
            "how many unique minions are there" -> setOf("69 minions")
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

    private fun normalize(text: String): String =
        whitespace.replace(stripFormatting(text).lowercase().replace('’', '\'').trim(), " ")
            .trimEnd('!', '.', '?')
}
