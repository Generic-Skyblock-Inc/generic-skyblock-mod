package dev.gsm.features.events

import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.stripFormatting

internal object HoppityLogic {
    enum class Meal(val displayName: String, val color: Int) {
        BREAKFAST("Breakfast", HudText.COINS),
        LUNCH("Lunch", BLUE),
        DINNER("Dinner", HudText.GREEN),
        BRUNCH("Brunch", HudText.COINS),
        DEJEUNER("Déjeuner", BLUE),
        SUPPER("Supper", HudText.GREEN),
    }

    private const val BLUE = 0xFF5555FF.toInt()

    fun eggLine(label: String, meals: List<Meal>, collected: Boolean): HudLine = HudLine(listOf(HudSpan("$label: ", HudText.LABEL)) +
        meals.flatMapIndexed { index, meal ->
            val name = HudSpan(meal.displayName, if (collected) HudText.MUTED else meal.color)
            if (index == 0) listOf(name) else listOf(HudSpan(", ", HudText.LABEL), name)
        })

    enum class EggEvent { SPAWNED, FOUND, ALREADY_COLLECTED }
    enum class EggStatus { AVAILABLE, COLLECTED }

    data class EggMessage(val meal: Meal, val event: EggEvent)

    private val mealsByName = Meal.entries.associateBy(Meal::displayName)
    private val mealNames = mealsByName.keys.joinToString("|")
    private val prefix = "HOPPITY'S HUNT"
    private val spawned = Regex("""$prefix A Chocolate ($mealNames) Egg has appeared!""")
    private val found = Regex("""$prefix You found a Chocolate ($mealNames) Egg(?: [^\r\n]+)?[!.]""")
    private val alreadyCollected = Regex("""You have already collected this Chocolate ($mealNames) Egg!(?: Try again when it respawns!)?""")

    fun parse(raw: String): EggMessage? {
        val line = stripFormatting(raw).trim().replace('’', '\'')
        return eggMessage(spawned, line, EggEvent.SPAWNED)
            ?: eggMessage(found, line, EggEvent.FOUND)
            ?: eggMessage(alreadyCollected, line, EggEvent.ALREADY_COLLECTED)
    }

    private fun eggMessage(pattern: Regex, line: String, event: EggEvent): EggMessage? {
        val name = pattern.matchEntire(line)?.groupValues?.get(1) ?: return null
        return EggMessage(mealsByName.getValue(name), event)
    }

    class EggTracker {
        private val meals = mutableMapOf<Meal, EggStatus>()
        private var huntYear: Long? = null

        operator fun get(meal: Meal): EggStatus? = meals[meal]

        fun updateHunt(now: Long): Boolean {
            val year = huntYear(now)
            if (huntYear != year) {
                meals.clear()
                huntYear = year
            }
            return year != null
        }

        fun record(message: EggMessage, now: Long): Boolean {
            if (!updateHunt(now)) return false
            meals[message.meal] = when (message.event) {
                EggEvent.SPAWNED -> EggStatus.AVAILABLE
                EggEvent.FOUND, EggEvent.ALREADY_COLLECTED -> EggStatus.COLLECTED
            }
            return true
        }

        fun clear() {
            huntYear = null
            meals.clear()
        }
    }

    fun huntYear(now: Long): Long? {
        val elapsed = now - SkyBlockCalendar.EPOCH_MS
        return if (elapsed >= 0 && elapsed % SkyBlockCalendar.YEAR_MS < HUNT_DURATION) elapsed / SkyBlockCalendar.YEAR_MS + 1 else null
    }

    private const val HUNT_DURATION = 3 * SkyBlockCalendar.MONTH_MS
}
