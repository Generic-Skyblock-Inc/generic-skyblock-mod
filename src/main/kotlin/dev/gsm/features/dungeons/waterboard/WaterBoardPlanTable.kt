package dev.gsm.features.dungeons.waterboard

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal object WaterBoardPlanTable {
    class Entry(private val flips: List<WaterFlip>, private val solvedAt: Int, private val window: List<IntRange>) {
        fun at(start: Int): WaterPlan {
            val d = start - flips[0].tick
            return WaterPlan(flips.map { WaterFlip(it.tick + d, it.lever) }, solvedAt + d, 0.0, window)
        }
    }

    private class Table(val layouts: List<List<String>>, val plans: Map<Int, Entry>)

    private val rotations = listOf("NORTH", "EAST", "SOUTH", "WEST")
    private val json = Json { ignoreUnknownKeys = true }

    private val table: Table? by lazy { runCatching { read() }.getOrNull() }

    private fun key(layout: Int, rotation: String, closed: Int, objective: WaterObjective) =
        ((layout * 4 + rotations.indexOf(rotation)) * 32 + closed) * WaterObjective.entries.size + objective.ordinal

    private fun read(): Table {
        val stream = checkNotNull(WaterBoardPlanTable::class.java.getResourceAsStream("/assets/gsm/puzzles/waterboard-plans.json"))
        val text = stream.bufferedReader().use { it.readText() }
        val root = json.parseToJsonElement(text).jsonObject
        val layouts = root.getValue("layouts").jsonArray
            .sortedBy { it.jsonObject.getValue("id").jsonPrimitive.int }
            .map { l -> l.jsonObject.getValue("rows").jsonArray.map { it.jsonPrimitive.content } }
        val plans = HashMap<Int, Entry>()
        for (e in root.getValue("plans").jsonArray) {
            val o = e.jsonObject
            val obj = runCatching { WaterObjective.valueOf(o.getValue("objective").jsonPrimitive.content) }.getOrNull() ?: continue
            val flips = o.getValue("flips").jsonArray.map {
                val a = it.jsonArray
                WaterFlip(a[0].jsonPrimitive.int, a[1].jsonPrimitive.int)
            }
            val window = o.getValue("window").jsonArray.map {
                val a = it.jsonArray
                a[0].jsonPrimitive.int..a[1].jsonPrimitive.int
            }
            if (flips.isEmpty() || window.size != flips.size) continue
            val layoutId = o.getValue("layout").jsonPrimitive.int
            val rotation = o.getValue("rotation").jsonPrimitive.content
            val closed = o.getValue("closed").jsonPrimitive.int
            val solvedAt = o.getValue("solvedAt").jsonPrimitive.int
            plans[key(layoutId, rotation, closed, obj)] = Entry(flips, solvedAt, window)
        }
        return Table(layouts, plans)
    }

    fun load() {
        table
    }

    fun layoutsCount(): Int = table?.layouts?.size ?: 0

    fun layoutRows(index: Int): List<String>? = table?.layouts?.getOrNull(index)

    fun layoutOf(rows: List<String>): Int = table?.layouts?.indexOfFirst { it == rows } ?: -1

    fun lookup(layout: Int, rotation: String, closed: Int, objective: WaterObjective): Entry? =
        if (layout < 0) null else table?.plans?.get(key(layout, rotation, closed, objective))
}
