package dev.gsm.features.mining

import dev.gsm.util.stripFormatting
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.PriorityQueue

internal object TunnelMapsLogic {
    data class Node(
        val id: Int, val x: Double, val y: Double, val z: Double, val name: String?, val color: Int?,
        val neighbours: Map<Int, Double>,
    ) {
        fun distanceSq(px: Double, py: Double, pz: Double): Double {
            val dx = x - px
            val dy = y - py
            val dz = z - pz
            return dx * dx + dy * dy + dz * dz
        }
    }

    class Graph(nodes: List<Node>) {
        val nodes: List<Node> = nodes.sortedBy { it.id }
        private val byId = this.nodes.associateBy { it.id }
        val locations: Map<String, List<Node>> = this.nodes.filter { it.name != null && it.color != null }.groupBy { it.name!! }

        operator fun get(id: Int): Node? = byId[id]

        fun nearest(x: Double, y: Double, z: Double): Node? = nodes.minByOrNull { it.distanceSq(x, y, z) }
    }

    data class Path(val nodes: List<Node>, val distance: Double) {
        val goal: Node get() = nodes.last()
    }

    const val COMMISSION = "Commission"
    val targets = listOf(
        COMMISSION, "Aquamarine Gemstone", "Onyx Gemstone", "Citrine Gemstone", "Peridot Gemstone",
        "Ruby Gemstone", "Amethyst Gemstone", "Jade Gemstone", "Sapphire Gemstone", "Amber Gemstone", "Topaz Gemstone",
        "Umber", "Tungsten", "Mithril", "Campfire", "Fairy Soul Lake", "Fairy Soul Dr. Stone", "Fairy Soul Citrine",
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val colorCodes = mapOf(
        '0' to 0x000000, '1' to 0x0000AA, '2' to 0x00AA00, '3' to 0x00AAAA, '4' to 0xAA0000, '5' to 0xAA00AA,
        '6' to 0xFFAA00, '7' to 0xAAAAAA, '8' to 0x555555, '9' to 0x5555FF, 'a' to 0x55FF55, 'b' to 0x55FFFF,
        'c' to 0xFF5555, 'd' to 0xFF55FF, 'e' to 0xFFFF55, 'f' to 0xFFFFFF,
    )
    private val ignoredCommissions = Regex("""Glacite|Scrap""", RegexOption.IGNORE_CASE)

    fun parse(text: String): Graph {
        val root = json.parseToJsonElement(text).jsonObject
        val nodes = root.map { (key, value) ->
            val node = value.jsonObject
            val id = requireNotNull(key.toIntOrNull()) { "Invalid node id $key" }
            val (x, y, z) = node.getValue("Position").jsonPrimitive.content.split(':').map(String::toDouble)
            val raw = node["Name"]?.jsonPrimitive?.content
            val neighbours = (node["Neighbours"] as? JsonObject).orEmpty()
                .mapKeys { requireNotNull(it.key.toIntOrNull()) { "Invalid neighbour ${it.key}" } }
                .mapValues { it.value.jsonPrimitive.double }
            Node(id, x, y, z, raw?.let(::stripFormatting)?.trim(), raw?.let(::leadingColor), neighbours)
        }
        val ids = nodes.mapTo(HashSet()) { it.id }
        nodes.forEach { node -> require(ids.containsAll(node.neighbours.keys)) { "Node ${node.id} links to a missing node" } }
        return Graph(nodes)
    }

    fun shortestPath(graph: Graph, start: Node, goals: Collection<Node>): Path? {
        if (goals.isEmpty()) return null
        val goalIds = goals.mapTo(HashSet()) { it.id }
        val distances = HashMap<Int, Double>().apply { put(start.id, 0.0) }
        val previous = HashMap<Int, Int>()
        val queue = PriorityQueue<Pair<Int, Double>>(compareBy { it.second }).apply { add(start.id to 0.0) }
        while (queue.isNotEmpty()) {
            val (id, distance) = queue.poll()
            if (distance > distances.getValue(id)) continue
            if (id in goalIds) {
                val route = generateSequence(id) { previous[it] }.mapNotNull(graph::get).toList().asReversed()
                return Path(route, distance)
            }
            val node = graph[id] ?: continue
            for ((next, weight) in node.neighbours) {
                val candidate = distance + weight
                if (candidate < (distances[next] ?: Double.POSITIVE_INFINITY)) {
                    distances[next] = candidate
                    previous[next] = id
                    queue.add(next to candidate)
                }
            }
        }
        return null
    }

    fun commissionTarget(commissions: Map<String, String>, names: Collection<String>): String? =
        commissions.entries.firstNotNullOfOrNull { (commission, progress) ->
            if (CommissionWaypointsLogic.isDone(progress) || ignoredCommissions.containsMatchIn(commission)) return@firstNotNullOfOrNull null
            val wanted = commission.replace(Regex("""\s+Collector\b.*""", RegexOption.IGNORE_CASE), "").trim()
            if (wanted.isEmpty()) return@firstNotNullOfOrNull null
            names.firstOrNull { it.equals(wanted, true) } ?: names.firstOrNull { it.startsWith(wanted, true) }
        }

    class Route(private val graph: Graph) {
        private val cooldowns = HashMap<Int, Long>()
        private var target: String? = null
        var path: Path? = null
            private set
        private var lastStart: Int? = null
        private var nextCooldownEndsAt: Long? = null

        fun update(targetName: String?, x: Double, y: Double, z: Double, now: Long): Path? {
            if (targetName != target) {
                target = targetName
                path = null
                lastStart = null
            }
            val candidates = targetName?.let(graph.locations::get)
            if (candidates.isNullOrEmpty()) {
                path = null
                return null
            }
            path?.goal?.let { goal ->
                if (goal.distanceSq(x, y, z) <= REACHED_SQ) {
                    cooldowns[goal.id] = now + REACHED_COOLDOWN_MS
                    path = null
                    lastStart = null
                }
            }
            val start = graph.nearest(x, y, z) ?: return null
            if (path != null && start.id == lastStart && nextCooldownEndsAt?.let { now >= it } != true) return path
            lastStart = start.id
            cooldowns.values.removeAll { it <= now }
            nextCooldownEndsAt = cooldowns.values.minOrNull()
            val ready = candidates.filter { it.id !in cooldowns }
            val goals = ready.ifEmpty { listOfNotNull(candidates.minByOrNull { cooldowns[it.id] ?: 0L }) }
            path = shortestPath(graph, start, goals)
            return path
        }

        fun skip(now: Long) {
            val goal = path?.goal ?: return
            cooldowns[goal.id] = now + SKIP_COOLDOWN_MS
            path = null
            lastStart = null
        }

        fun reset() {
            cooldowns.clear()
            nextCooldownEndsAt = null
            target = null
            path = null
            lastStart = null
        }
    }

    private fun leadingColor(raw: String): Int? {
        val index = raw.indexOf('§')
        if (index < 0 || index + 1 >= raw.length) return null
        return colorCodes[raw[index + 1].lowercaseChar()]
    }

    private const val REACHED_SQ = 6.0 * 6.0
    private const val REACHED_COOLDOWN_MS = 60_000L
    private const val SKIP_COOLDOWN_MS = 5_000L
}
