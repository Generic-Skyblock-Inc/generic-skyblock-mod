package dev.gsm.features.events

import dev.gsm.util.stripFormatting
import kotlin.random.Random

internal object CarnivalLogic {
    enum class Game { ZOMBIE_SHOOTOUT, FRUIT_DIGGING }

    enum class ZombieType(val points: Int, val color: Int, val lifetimeMs: Long) {
        LEATHER(30, 0xA52A2A, 8_000),
        IRON(50, 0xC0C0C0, 7_000),
        GOLD(80, 0xFFD700, 6_000),
        DIAMOND(120, 0x2CD6FA, 5_000),
    }

    private val shootoutStart = Regex("""\[NPC] Carnival Cowboy: Good luck, pal!""")
    private val diggingStart = Regex("""\[NPC] Carnival Pirateman: Good luck, matey!""")

    fun gameStarted(raw: String): Game? {
        val line = clean(raw)
        return when {
            shootoutStart.matches(line) -> Game.ZOMBIE_SHOOTOUT
            diggingStart.matches(line) -> Game.FRUIT_DIGGING
            else -> null
        }
    }

    fun gameEnded(raw: String): Game? = when (clean(raw)) {
        "Zombie Shootout" -> Game.ZOMBIE_SHOOTOUT
        "Fruit Digging" -> Game.FRUIT_DIGGING
        else -> null
    }

    private fun clean(raw: String) = stripFormatting(raw).trim()
}

internal enum class Fruit(val label: String, val points: Int, val count: Int, val edible: Boolean = true) {
    BOMB("Bomb", 0, 10, edible = false),
    RUM("Rum", 0, 5, edible = false),
    MANGO("Mango", 300, 10),
    APPLE("Apple", 100, 8),
    WATERMELON("Watermelon", 100, 4),
    POMEGRANATE("Pomegranate", 200, 4),
    COCONUT("Coconut", 200, 3),
    CHERRY("Cherry", 200, 2),
    DURIAN("Durian", 800, 2),
    DRAGON_FRUIT("Dragonfruit", 1200, 1);

    val dowsingRank: Int get() = if (this == APPLE) 0 else points

    companion object {
        fun named(name: String): Fruit? = entries.firstOrNull { it.label.equals(name.trim(), ignoreCase = true) }
    }
}

internal class FruitDiggingBoard {
    class Cell {
        var diggable = true
        var destroyed = false
        var content: Fruit? = null
        var bombsNearby: Int? = null
        var bestNearby: Fruit? = null
        var noFruitNearby = false
    }

    data class Recommendation(val cell: Int, val bombChance: Double)

    val cells = List(SIZE * SIZE) { Cell() }
    var lastDug: Int? = null
        private set

    fun dug(cell: Int) {
        cells[cell].diggable = false
        lastDug = cell
    }

    fun destroyed(cell: Int) {
        cells[cell].diggable = false
        cells[cell].destroyed = true
    }

    fun reveal(cell: Int, fruit: Fruit) {
        cells[cell].content = fruit
    }

    fun chat(raw: String): Boolean {
        val cell = lastDug?.let(cells::get) ?: return false
        val line = stripFormatting(raw).trim()
        mines.matchEntire(line)?.let {
            cell.bombsNearby = it.groupValues[1].toInt()
            return true
        }
        treasure.matchEntire(line)?.let { match ->
            cell.bestNearby = Fruit.named(match.groupValues[1]) ?: return false
            return true
        }
        if (noFruit.matches(line)) {
            cell.noFruitNearby = true
            return true
        }
        return false
    }

    fun remaining(): Map<Fruit, Int> {
        val known = cells.mapNotNull { it.content }.groupingBy { it }.eachCount()
        return Fruit.entries.associateWith { (it.count - (known[it] ?: 0)).coerceAtLeast(0) }.filterValues { it > 0 }
    }

    fun recommend(random: Random = Random.Default): Recommendation? {
        val candidates = cells.indices.filter { cells[it].diggable && cells[it].content == null }
        if (candidates.isEmpty()) return null
        val bombs = bombChances(random)
        val best = candidates.minWith(compareBy<Int> { bombs[it] ?: 1.0 }.thenBy { it })
        return Recommendation(best, bombs[best] ?: 0.0)
    }

    fun bombChances(random: Random = Random.Default): Map<Int, Double> {
        val open = cells.indices.filter { cells[it].content == null }
        if (open.isEmpty()) return emptyMap()
        val pool = remaining().flatMap { (fruit, count) -> List(count) { fruit } }.toMutableList()
        while (pool.size < open.size) pool += Fruit.APPLE
        val deal = arrayOfNulls<Fruit>(cells.size)
        cells.forEachIndexed { index, cell -> deal[index] = cell.content }
        val bombHits = IntArray(cells.size)
        val clues = cells.indices.filter { cells[it].bombsNearby != null || cells[it].noFruitNearby || cells[it].bestNearby != null }
        val ghosts = cells.indices.filter { cells[it].destroyed && cells[it].content == null }
        var accepted = 0
        var attempts = 0
        while (accepted < TARGET_SAMPLES && attempts < MAX_ATTEMPTS) {
            attempts++
            pool.shuffle(random)
            open.forEachIndexed { slot, cell -> deal[cell] = pool[slot] }
            if (!satisfied(deal, clues, ghosts)) continue
            accepted++
            for (cell in open) if (deal[cell] == Fruit.BOMB) bombHits[cell]++
        }
        if (accepted == 0) {
            val base = (remaining()[Fruit.BOMB] ?: 0).toDouble() / open.size
            return open.associateWith { base }
        }
        return open.associateWith { bombHits[it].toDouble() / accepted }
    }

    private fun satisfied(deal: Array<Fruit?>, clues: List<Int>, ghosts: List<Int>): Boolean {
        for (ghost in ghosts) if (deal[ghost]?.edible != true) return false
        for (index in clues) {
            val cell = cells[index]
            var bombs = 0
            var fruitNearby = false
            var bestSeen = false
            var beaten = false
            for (neighbour in neighbours[index]) {
                val fruit = deal[neighbour] ?: continue
                if (fruit == Fruit.BOMB) bombs++
                if (!cells[neighbour].diggable || !fruit.edible) continue
                fruitNearby = true
                val best = cell.bestNearby ?: continue
                if (fruit == best) bestSeen = true
                if (fruit.dowsingRank > best.dowsingRank) beaten = true
            }
            if (cell.bombsNearby?.let { it != bombs } == true) return false
            if (cell.noFruitNearby && fruitNearby) return false
            if (cell.bestNearby != null && (!bestSeen || beaten)) return false
        }
        return true
    }

    companion object {
        const val SIZE = 7
        const val START_X = -112
        const val START_Z = 19
        const val GRID_Y = 72
        private const val TARGET_SAMPLES = 400
        private const val MAX_ATTEMPTS = 20_000

        private val mines = Regex("""MINES! There (?:is|are) (\d+) bombs? hidden nearby\.""")
        private val treasure = Regex("""TREASURE! There is an? (.+) nearby\.""")
        private val noFruit = Regex("""(?:TREASURE|ANCHOR)! There are no fruits nearby!""")
        private val revealed = Regex("""([A-Za-z ]+?)(?: \(\+\d+\))?""")

        private val neighbours: List<List<Int>> = List(SIZE * SIZE) { index ->
            val row = index / SIZE
            val col = index % SIZE
            buildList {
                for (dr in -1..1) for (dc in -1..1) {
                    if (dr == 0 && dc == 0) continue
                    val r = row + dr
                    val c = col + dc
                    if (r in 0 until SIZE && c in 0 until SIZE) add(r * SIZE + c)
                }
            }
        }

        fun cellAt(x: Int, z: Int): Int? {
            val col = x - START_X
            val row = z - START_Z
            return if (row in 0 until SIZE && col in 0 until SIZE) row * SIZE + col else null
        }

        fun label(cell: Int): String = "${'A' + cell / SIZE}${cell % SIZE + 1}"

        fun revealedFruit(name: String): Fruit? = revealed.matchEntire(stripFormatting(name).trim())?.groupValues?.get(1)?.let(Fruit::named)
    }
}
