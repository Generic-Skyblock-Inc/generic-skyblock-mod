package dev.gsm.features.general.navigation

import dev.gsm.core.repo.NeuItem
import dev.gsm.core.repo.NeuLocation
import dev.gsm.core.repo.NeuRecipe
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.skyblock.HypixelIslandModes
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.stripFormatting

internal data class NavTarget(
    val label: String,
    val island: SkyBlockIsland?,
    val position: GraphVec?,
    val npcId: String? = null,
)

internal sealed interface NavMatch {
    data class LocalGraph(val label: String, val node: IslandGraphNode, val allowRerouting: Boolean) : NavMatch
    data class LocalPosition(val label: String, val position: GraphVec) : NavMatch
    data class OtherIsland(val label: String, val island: SkyBlockIsland, val position: GraphVec, val warpCommand: String?) : NavMatch
    data class Ambiguous(val choices: List<Choice>) : NavMatch
    data object NotFound : NavMatch

    data class Choice(val label: String, val island: SkyBlockIsland?, val distance: Double?)
}

internal object NavigationLogic {
    const val TARGET_REACHED_DISTANCE_SQ = 9.0
    const val ON_PATH_MAX_DISTANCE_SQ = 49.0
    const val FAST_MOVEMENT_THRESHOLD = 20.0
    const val NEARBY_NODE_CACHE_SIZE = 20
    const val MAX_CHOICES = 8

    private val npcSuffix = Regex("""\s*\(npc\)\s*$""", RegexOption.IGNORE_CASE)
    private val whitespace = Regex("""\s+""")
    private val nonWord = Regex("""[^a-z0-9\s]+""")
    private val coordPattern = Regex("""^([+-]?\d+(?:\.\d+)?)\s+([+-]?\d+(?:\.\d+)?)\s+([+-]?\d+(?:\.\d+)?)$""")

    private val katFallback = NavTarget("Kat", SkyBlockIsland.HUB, GraphVec(10.0, 72.0, -54.0), "KAT_NPC")
    private val forgeFallback = NavTarget("Fred", SkyBlockIsland.DWARVEN_MINES, GraphVec(-2.0, 150.0, -68.0), "FRED_NPC")

    private val islandWarps = mapOf(
        SkyBlockIsland.PRIVATE_ISLAND to "warp home",
        SkyBlockIsland.HUB to "warp hub",
        SkyBlockIsland.FARMING_ISLANDS to "warp barn",
        SkyBlockIsland.THE_PARK to "warp park",
        SkyBlockIsland.GOLD_MINE to "warp gold",
        SkyBlockIsland.DEEP_CAVERNS to "warp deep",
        SkyBlockIsland.DWARVEN_MINES to "warp mines",
        SkyBlockIsland.GLACITE_TUNNELS to "warp camp",
        SkyBlockIsland.CRYSTAL_HOLLOWS to "warp crystals",
        SkyBlockIsland.SPIDERS_DEN to "warp spider",
        SkyBlockIsland.THE_END to "warp end",
        SkyBlockIsland.CRIMSON_ISLE to "warp isle",
        SkyBlockIsland.GARDEN to "warp garden",
        SkyBlockIsland.DUNGEON_HUB to "warp dungeon_hub",
        SkyBlockIsland.RIFT to "warp rift",
        SkyBlockIsland.BACKWATER_BAYOU to "warp bayou",
        SkyBlockIsland.GALATEA to "warp galatea",
        SkyBlockIsland.JERRYS_WORKSHOP to "warp winter",
    )

    fun warpCommand(island: SkyBlockIsland): String? = islandWarps[island]

    fun cleanNpcName(raw: String): String = npcSuffix.replace(stripFormatting(raw).trim(), "").trim()

    fun cleanNpcId(id: String): String =
        id.removeSuffix("_NPC").lowercase().replace('_', ' ').trim()

    fun resolveIsland(location: NeuLocation): SkyBlockIsland? {
        val base = HypixelIslandModes.island(location.island.trim().lowercase()) ?: return null
        if (base == SkyBlockIsland.DWARVEN_MINES && isGlaciteTunnelsCoords(location.x, location.y, location.z)) {
            return SkyBlockIsland.GLACITE_TUNNELS
        }
        return base
    }

    fun isGlaciteTunnelsCoords(x: Int, y: Int, z: Int): Boolean =
        z >= 191 && y <= 165 && x in -130..130

    fun parseCoordinates(raw: String): GraphVec? {
        val match = coordPattern.matchEntire(raw.trim()) ?: return null
        val x = match.groupValues[1].toDoubleOrNull()?.takeIf(Double::isFinite) ?: return null
        val y = match.groupValues[2].toDoubleOrNull()?.takeIf(Double::isFinite) ?: return null
        val z = match.groupValues[3].toDoubleOrNull()?.takeIf(Double::isFinite) ?: return null
        return GraphVec(x, y, z)
    }

    fun targetForItem(item: NeuItem): NavTarget? {
        val loc = item.location ?: return null
        val label = cleanNpcName(item.plainName).ifEmpty { cleanNpcId(item.id).ifEmpty { item.id } }
        return NavTarget(
            label = label,
            island = resolveIsland(loc),
            position = GraphVec(loc.x.toDouble(), loc.y.toDouble(), loc.z.toDouble()),
            npcId = item.id,
        )
    }

    fun targetForRecipe(index: NeuRepoIndex, recipe: NeuRecipe): NavTarget? = when (recipe) {
        is NeuRecipe.NpcShop -> {
            val item = index.item(recipe.npcId)
            item?.let(::targetForItem) ?: NavTarget(
                label = item?.let { cleanNpcName(it.plainName) }?.takeIf(String::isNotEmpty) ?: cleanNpcId(recipe.npcId).ifEmpty { recipe.npcId },
                island = null,
                position = null,
                npcId = recipe.npcId,
            )
        }
        is NeuRecipe.KatUpgrade -> index.item("KAT_NPC")?.let(::targetForItem) ?: katFallback
        is NeuRecipe.Forge -> index.item("FRED_NPC")?.let(::targetForItem) ?: forgeFallback
        else -> null
    }

    fun tooltipLabel(target: NavTarget): String {
        val island = target.island?.displayName
        val pos = target.position
        return when {
            island != null && pos != null -> "navigate to ${target.label} ($island, ${pos.x.toInt()} ${pos.y.toInt()} ${pos.z.toInt()})"
            island != null -> "navigate to ${target.label} ($island)"
            else -> "navigate to ${target.label}"
        }
    }

    fun locationSummary(location: NeuLocation): String {
        val island = resolveIsland(location)?.displayName ?: location.island
        return "$island (${location.x}, ${location.y}, ${location.z})"
    }

    fun resolveNpcTarget(
        target: NavTarget,
        currentIsland: SkyBlockIsland,
        graph: IslandGraph?,
        playerPos: GraphVec?,
        repoIndex: NeuRepoIndex?,
    ): NavMatch {
        if (graph != null) {
            val matching = graph.sameNpcNodes(target.label)
            if (matching.isNotEmpty()) {
                val chosen = if (target.island == currentIsland && target.position != null) {
                    matching.minBy { it.position.distanceSq(target.position) }
                } else if (playerPos != null) {
                    closestByPath(graph, playerPos, matching)
                } else {
                    matching.first()
                }
                return NavMatch.LocalGraph(chosen.cleanName ?: target.label, chosen, allowRerouting = true)
            }
        }
        val pos = target.position
        val targetIsland = target.island
        if (pos != null) {
            return when {
                targetIsland == null || targetIsland == currentIsland -> NavMatch.LocalPosition(target.label, pos)
                else -> NavMatch.OtherIsland(target.label, targetIsland, pos, warpCommand(targetIsland))
            }
        }
        return resolveQuery(target.label, currentIsland, graph, playerPos, repoIndex)
    }

    fun resolveQuery(
        rawQuery: String,
        currentIsland: SkyBlockIsland,
        graph: IslandGraph?,
        playerPos: GraphVec?,
        repoIndex: NeuRepoIndex?,
    ): NavMatch {
        val query = normalize(cleanNpcName(rawQuery))
        if (query.isEmpty()) return NavMatch.NotFound

        val distances = if (graph != null && playerPos != null) {
            val startIdx = graph.nearestIndex(playerPos)
            if (startIdx >= 0) IslandGraphPathfinder.shortestDistancesArray(graph, startIdx) else null
        } else null

        if (graph != null) {
            matchGraphNodes(query, graph, graph.npcNodes, distances, playerPos, allowRerouting = true)?.let { return it }
        }

        if (repoIndex != null) {
            val localNpcs = repoIndex.locatedItems.filter { it.location != null && resolveIsland(it.location) == currentIsland }
            matchNeuItems(query, localNpcs, currentIsland, playerPos)?.let { return it }
        }

        if (graph != null) {
            val nonNpc = graph.navigableNodes.filterNot { it.hasTag(IslandGraph.TAG_NPC) }
            matchGraphNodes(query, graph, nonNpc, distances, playerPos, allowRerouting = false)?.let { return it }
        }

        if (repoIndex != null) {
            val otherNpcs = repoIndex.locatedItems.filter {
                val island = it.location?.let(::resolveIsland)
                island != null && island != currentIsland
            }
            matchNeuItems(query, otherNpcs, currentIsland, playerPos)?.let { return it }
        }

        return NavMatch.NotFound
    }

    fun suggestions(currentIsland: SkyBlockIsland, graph: IslandGraph?, repoIndex: NeuRepoIndex?): List<String> {
        val seen = LinkedHashMap<String, String>()
        if (graph != null) {
            for (node in graph.npcNodes) {
                val name = node.cleanName ?: continue
                seen.putIfAbsent(name.lowercase(), name)
            }
        }
        if (repoIndex != null) {
            val local = ArrayList<String>()
            val remote = ArrayList<String>()
            for (item in repoIndex.locatedItems) {
                val loc = item.location ?: continue
                val name = cleanNpcName(item.plainName).takeIf(String::isNotEmpty) ?: continue
                if (resolveIsland(loc) == currentIsland) local.add(name) else remote.add(name)
            }
            for (name in local.sorted()) seen.putIfAbsent(name.lowercase(), name)
            for (name in remote.sorted()) seen.putIfAbsent(name.lowercase(), name)
        }
        return seen.values.toList()
    }

    fun buildRoute(
        graph: IslandGraph?,
        playerPos: GraphVec,
        targetPosition: GraphVec,
        goalNode: IslandGraphNode? = null,
        probe: WalkProbe = NoOpWalkProbe,
    ): List<GraphVec> = RouteOptimizer.planRoute(
        graph = graph,
        playerPos = playerPos,
        targetPos = targetPosition,
        explicitGoalNodes = listOfNotNull(goalNode),
        probe = probe,
        checkWarps = false,
    ).points

    private fun closestByPath(
        graph: IslandGraph,
        playerPos: GraphVec,
        nodes: List<IslandGraphNode>,
    ): IslandGraphNode {
        if (nodes.size == 1) return nodes.first()
        val start = graph.nearest(playerPos) ?: return nodes.minBy { it.position.distanceSq(playerPos) }
        val path = IslandGraphPathfinder.shortestPathToAny(graph, start, nodes)
        return path?.goal ?: nodes.minBy { it.position.distanceSq(playerPos) }
    }

    private fun matchGraphNodes(
        query: String,
        graph: IslandGraph,
        nodes: List<IslandGraphNode>,
        distances: DoubleArray?,
        playerPos: GraphVec?,
        allowRerouting: Boolean,
    ): NavMatch? {
        data class Grouped(val label: String, val node: IslandGraphNode, val distance: Double?, val rank: Int)

        val grouped = LinkedHashMap<String, MutableList<IslandGraphNode>>()
        for (node in nodes) {
            val name = node.cleanName ?: continue
            grouped.getOrPut(name.lowercase(), ::ArrayList).add(node)
        }

        fun distFor(node: IslandGraphNode): Double? {
            if (distances != null) {
                val idx = graph.indexOf(node.id)
                if (idx >= 0) {
                    val d = distances[idx]
                    if (d.isFinite()) return d
                }
            }
            return playerPos?.distance(node.position)
        }

        val hits = ArrayList<Grouped>()
        for ((_, group) in grouped) {
            val label = group.first().cleanName ?: continue
            val rank = matchRank(query, label) ?: continue
            val bestNode = group.minBy { node -> distFor(node) ?: Double.MAX_VALUE }
            hits.add(Grouped(label, bestNode, distFor(bestNode), rank))
        }
        if (hits.isEmpty()) return null
        val bestRank = hits.minOf { it.rank }
        val ranked = hits.filter { it.rank == bestRank }.sortedWith(compareBy({ it.distance ?: Double.MAX_VALUE }, { it.label.lowercase() }))
        if (bestRank == 0 || ranked.size == 1) {
            val winner = ranked.first()
            return NavMatch.LocalGraph(winner.label, winner.node, allowRerouting)
        }
        return NavMatch.Ambiguous(ranked.take(MAX_CHOICES).map { NavMatch.Choice(it.label, null, it.distance) })
    }

    private fun matchNeuItems(
        query: String,
        items: List<NeuItem>,
        currentIsland: SkyBlockIsland,
        playerPos: GraphVec?,
    ): NavMatch? {
        data class Hit(val label: String, val island: SkyBlockIsland, val pos: GraphVec, val distance: Double?, val rank: Int)

        val hits = LinkedHashMap<String, Hit>()
        for (item in items) {
            val loc = item.location ?: continue
            val island = resolveIsland(loc) ?: continue
            val label = cleanNpcName(item.plainName).ifEmpty { continue }
            val rank = listOfNotNull(matchRank(query, label), matchRank(query, cleanNpcId(item.id))).minOrNull() ?: continue
            val pos = GraphVec(loc.x.toDouble(), loc.y.toDouble(), loc.z.toDouble())
            val dist = if (island == currentIsland) playerPos?.distance(pos) else null
            val key = "${label.lowercase()}|${island.name}"
            val existing = hits[key]
            if (existing == null || rank < existing.rank || (rank == existing.rank && (dist ?: Double.MAX_VALUE) < (existing.distance ?: Double.MAX_VALUE))) {
                hits[key] = Hit(label, island, pos, dist, rank)
            }
        }
        if (hits.isEmpty()) return null
        val bestRank = hits.values.minOf { it.rank }
        val ranked = hits.values.filter { it.rank == bestRank }
            .sortedWith(compareBy({ it.distance ?: Double.MAX_VALUE }, { it.label.lowercase() }))
        if (bestRank == 0 || ranked.size == 1) {
            val winner = ranked.first()
            return if (winner.island == currentIsland) {
                NavMatch.LocalPosition(winner.label, winner.pos)
            } else {
                NavMatch.OtherIsland(winner.label, winner.island, winner.pos, warpCommand(winner.island))
            }
        }
        return NavMatch.Ambiguous(ranked.take(MAX_CHOICES).map { NavMatch.Choice(it.label, it.island.takeIf { isl -> isl != currentIsland }, it.distance) })
    }

    internal fun matchRank(normalizedQuery: String, rawCandidate: String): Int? {
        val candidate = normalize(rawCandidate)
        if (candidate.isEmpty()) return null
        if (candidate == normalizedQuery) return 0
        val compactQuery = normalizedQuery.replace(" ", "")
        if (candidate.replace(" ", "") == compactQuery) return 0
        if (candidate.startsWith(normalizedQuery)) return 1
        val queryWords = normalizedQuery.split(' ')
        val candidateWords = candidate.split(' ')
        if (queryWords.all { qw -> candidateWords.any { cw -> cw.startsWith(qw) } }) return 2
        if (normalizedQuery in candidate) return 3
        return null
    }

    internal fun normalize(raw: String): String =
        whitespace.replace(nonWord.replace(stripFormatting(raw).lowercase(), " "), " ").trim()
}
