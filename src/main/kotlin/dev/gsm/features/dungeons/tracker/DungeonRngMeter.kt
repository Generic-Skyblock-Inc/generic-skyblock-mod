package dev.gsm.features.dungeons.tracker

import dev.gsm.features.dungeons.CroesusLogic
import dev.gsm.features.dungeons.DungeonFloor
import dev.gsm.util.JsonFiles
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.cleanText
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal object DungeonRngMeter {
    data class Required(val score: Int, val exact: Boolean)
    data class Drop(val item: String, val marketId: String?, val required: Required?)
    data class MenuItem(val name: String, val marketId: String?, val lore: List<String>)

    sealed interface FloorReading {
        val floor: DungeonFloor

        data class Selected(override val floor: DungeonFloor, val drop: Drop) : FloorReading
        data class Empty(override val floor: DungeonFloor) : FloorReading
    }

    private val overviewTitles = setOf("Catacombs RNG Meter", "Catacombs RNG Meters")
    private val noDropLines = listOf("You don't have an RNG drop", "You don't have a drop selected")
    private val pageTitle = Regex("""(?:\(\d+/\d+\) )?Catacombs \(([FM][1-7])\) RNG Meter""")
    private val floorTag = Regex("""\(([FM][1-7])\)""")
    private val neededScore = Regex("""Dungeon Score: [\d,.]+[kKmM]?\s*/\s*([\d,.]+)([kKmM]?)""")
    private val reselected = Regex(
        """RNG METER! Reselected the (.+) for (Master (?:Mode )?)?(?:The )?Catacombs - Floor ([IVX]+|[1-7])!.*""",
    )
    private val dropSet = Regex("""You set your Catacombs \(([FM][1-7])\) RNG Meter to drop (.+)!""")
    private val dropReset = Regex("""You reset your selected drop for your Catacombs \(([FM][1-7])\) RNG Meter!""")

    fun isOverview(title: String): Boolean = cleanText(title) in overviewTitles

    fun pageFloor(title: String): DungeonFloor? = pageTitle.matchEntire(cleanText(title))?.let { floorOf(it.groupValues[1]) }

    fun readings(pageFloor: DungeonFloor?, items: List<MenuItem>): List<FloorReading> {
        val floors = items.mapNotNull { overview(it.name, it.lore) }
        if (pageFloor == null) return floors
        val marked = items.firstNotNullOfOrNull { selectedDrop(it.name, it.marketId, it.lore) }
        val shown = floors.firstOrNull { it.floor == pageFloor }
        val page = when (shown) {
            is FloorReading.Selected -> FloorReading.Selected(pageFloor, dropOnPage(shown.drop, items) ?: marked ?: shown.drop)
            is FloorReading.Empty -> shown
            null -> marked?.let { FloorReading.Selected(pageFloor, it) }
        }
        return floors.filter { it.floor != pageFloor } + listOfNotNull(page)
    }

    fun overview(name: String, lore: List<String>): FloorReading? {
        val lines = (listOf(name) + lore).map(::cleanText)
        val floor = lines.firstNotNullOfOrNull { line ->
            floorTag.find(line)?.takeIf { "Catacombs" in line }?.let { floorOf(it.groupValues[1]) }
        } ?: return null
        if (lines.any { line -> noDropLines.any(line::startsWith) }) return FloorReading.Empty(floor)
        val heading = lines.indexOfFirst { it.startsWith("Selected Drop") }
        if (heading < 0) return null
        val item = lines.drop(heading + 1).firstOrNull(String::isNotEmpty) ?: return null
        return FloorReading.Selected(floor, Drop(item, null, required(lines)))
    }

    fun selectedDrop(name: String, marketId: String?, lore: List<String>): Drop? {
        val lines = lore.map(::cleanText)
        if (lines.none { "SELECTED" in it }) return null
        return Drop(cleanText(name), marketId, required(lines))
    }

    private fun dropOnPage(selected: Drop, items: List<MenuItem>): Drop? = items.firstNotNullOfOrNull { item ->
        val required = required(item.lore.map(::cleanText)) ?: return@firstNotNullOfOrNull null
        Drop(selected.item, item.marketId, required).takeIf { cleanText(item.name) == selected.item }
    }

    fun chat(line: String): FloorReading? {
        val clean = cleanText(line)
        dropSet.matchEntire(clean)?.let { match ->
            val floor = floorOf(match.groupValues[1]) ?: return null
            return FloorReading.Selected(floor, Drop(match.groupValues[2], null, null))
        }
        dropReset.matchEntire(clean)?.let { match -> return floorOf(match.groupValues[1])?.let(FloorReading::Empty) }
        val (item, master, number) = reselected.matchEntire(clean)?.destructured ?: return null
        val level = number.toIntOrNull() ?: SkyBlockNumbers.parseRomanNumeral(number) ?: return null
        val floor = floorOf((if (master.isEmpty()) "F" else "M") + level) ?: return null
        return FloorReading.Selected(floor, Drop(item, null, null))
    }

    fun requiredScores(json: String): Map<DungeonFloor, Map<String, Int>> {
        val floors = JsonFiles.compactJson.parseToJsonElement(json).jsonObject["catacombs"] as? JsonObject ?: return emptyMap()
        return buildMap {
            for ((name, drops) in floors) {
                val floor = floorOf(name) ?: continue
                put(floor, (drops as? JsonObject).orEmpty().mapNotNull { (id, score) ->
                    score.jsonPrimitive.intOrNull?.takeIf { it > 0 }?.let { marketId(id) to it }
                }.toMap())
            }
        }
    }

    fun select(drop: Drop, scores: Map<String, Int>?): MeterSelection? {
        val candidates = listOfNotNull(drop.marketId) + CroesusLogic.marketIds(drop.item)
        val known = scores.orEmpty()
        val id = candidates.firstOrNull(known::containsKey)
            ?: known.keys.firstOrNull { comparable(it) == comparable(drop.item) }
            ?: candidates.firstOrNull()
            ?: return null
        val required = drop.required?.takeIf { it.exact }?.score ?: known[id] ?: drop.required?.score ?: return null
        return MeterSelection(drop.item, id, required)
    }

    private fun required(lines: List<String>): Required? {
        val match = lines.firstNotNullOfOrNull(neededScore::find) ?: return null
        val (number, suffix) = match.destructured
        val score = SkyBlockNumbers.parseCompactNumber(number + suffix)?.toInt()?.takeIf { it > 0 } ?: return null
        return Required(score, suffix.isEmpty())
    }

    private fun floorOf(name: String): DungeonFloor? = DungeonFloor.entries.firstOrNull { it.name == name }

    private fun marketId(neuId: String): String {
        val parts = neuId.split(';')
        return if (parts.size == 2) "ENCHANTMENT_${parts[0]}_${parts[1]}" else neuId
    }

    private fun comparable(text: String): String = text.uppercase().filter(Char::isLetterOrDigit)
}
