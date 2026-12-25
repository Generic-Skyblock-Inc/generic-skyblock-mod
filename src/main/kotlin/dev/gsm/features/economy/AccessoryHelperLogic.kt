package dev.gsm.features.economy

import dev.gsm.core.repo.NeuItem
import dev.gsm.core.repo.NeuRecipe
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.core.skyblock.SkyBlockRarity
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable

internal object AccessoryHelperLogic {
    @Serializable
    data class Owned(val id: String, val rarity: String, val recombobulated: Boolean? = null)

    data class Accessory(val id: String, val name: String, val rarity: String, val soulbound: Boolean)

    class Catalog(val accessories: List<Accessory>, val families: Map<String, String>, val ranks: Map<String, Int>)

    data class Candidate(val accessory: Accessory, val gain: Int, val price: Double) {
        val coinsPerPower: Double get() = price / gain
    }

    data class Summary(val magicalPower: Int, val missingFamilies: Int, val candidates: List<Candidate>)

    data class MissingRecomb(val owned: Owned, val gain: Int, val page: Int)

    enum class SlotIssue { DUPLICATE, SUPERSEDED }

    private const val HEGEMONY = "HEGEMONY_ARTIFACT"
    private const val ABICASE = "ABICASE"
    private val powerByRarity = mapOf(
        "COMMON" to 3, "UNCOMMON" to 5, "RARE" to 8, "EPIC" to 12, "LEGENDARY" to 16, "MYTHIC" to 22, "DIVINE" to 28,
        "SPECIAL" to 3, "VERY SPECIAL" to 5,
    )
    private val bagTitle = Regex("(?:\\((?<prefixPage>\\d+)/(?<prefixPages>\\d+)\\) )?Accessory Bag(?: \\((?<suffixPage>\\d+)/(?<suffixPages>\\d+)\\))?")
    private val rarityLine = Regex("(VERY SPECIAL|UNCOMMON|COMMON|RARE|EPIC|LEGENDARY|MYTHIC|DIVINE|SPECIAL) (?:DUNGEON )?(?:ACCESSORY|HATCESSORY)")

    private val shownPowerLine = Regex("Accessory Power: ([\\d,]+)")

    private var catalogCache: Pair<NeuRepoIndex, Catalog>? = null

    fun catalog(index: NeuRepoIndex): Catalog {
        catalogCache?.takeIf { it.first === index }?.let { return it.second }
        val accessories = accessories(index.items.values, index.misc.ignoredTalismans)
        val upgrades = upgrades(index.misc.talismanUpgrades, index.recipes, accessories)
        return Catalog(accessories, families(upgrades), tierRanks(upgrades)).also { catalogCache = index to it }
    }

    fun owned(item: SkyBlockItemUtil.Metadata): Owned? {
        val id = item.id ?: return null
        return accessoryRarity(item.lore)?.let { Owned(id, it, item.recombobulated) }
    }

    data class BagPage(val page: Int, val pages: Int)

    fun bagPage(title: String): BagPage? {
        val match = bagTitle.matchEntire(stripFormatting(title).trim()) ?: return null
        val groups = match.groups
        if (groups["prefixPage"] != null && groups["suffixPage"] != null) return null
        val page = (groups["prefixPage"] ?: groups["suffixPage"])?.value?.toInt() ?: 1
        val pages = (groups["prefixPages"] ?: groups["suffixPages"])?.value?.toInt() ?: 1
        return if (page in 1..pages) BagPage(page, pages) else null
    }

    fun isActiveSearch(name: String, lore: List<String>): Boolean =
        stripFormatting(name).trim() == "Search" && lore.any { stripFormatting(it).trim().startsWith("Query:") }

    fun accessoryRarity(lore: List<String>): String? =
        lore.asReversed().firstNotNullOfOrNull { line ->
            if ("CESSORY" in line) rarityLine.find(stripFormatting(line))?.groupValues?.get(1) else null
        }

    fun shownPower(lore: List<String>): Int? = lore.firstNotNullOfOrNull { line ->
        shownPowerLine.matchEntire(stripFormatting(line).trim())?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedInt)
    }

    fun magicalPower(id: String, rarity: String): Int = (powerByRarity[rarity] ?: 0) * if (id == HEGEMONY) 2 else 1

    fun accessories(items: Collection<NeuItem>, ignored: Set<String>): List<Accessory> = items.mapNotNull { item ->
        if (item.id in ignored) return@mapNotNull null
        val rarity = accessoryRarity(item.lore) ?: return@mapNotNull null
        Accessory(item.id, item.plainName, rarity, item.lore.any { "Soulbound" in it })
    }

    fun upgrades(
        listed: Map<String, List<String>>, recipes: Collection<NeuRecipe>, accessories: Collection<Accessory>,
    ): Map<String, List<String>> {
        val ids = accessories.mapTo(HashSet()) { it.id }
        val crafted = HashMap<String, MutableSet<String>>()
        for (recipe in recipes) {
            if (recipe !is NeuRecipe.Crafting || recipe.output.id !in ids) continue
            for (input in recipe.inputs) {
                if (input.id in ids && input.id != recipe.output.id) crafted.getOrPut(input.id, ::LinkedHashSet).add(recipe.output.id)
            }
        }
        return (listed.keys + crafted.keys).associateWith { base ->
            val tiers = LinkedHashSet(listed[base].orEmpty())
            val queue = ArrayDeque(listOf(base) + tiers)
            while (queue.isNotEmpty()) {
                val id = queue.removeFirst()
                for (next in listed[id].orEmpty() + crafted[id].orEmpty()) {
                    if (next != base && tiers.add(next)) queue.add(next)
                }
            }
            tiers.toList()
        }
    }

    fun families(upgrades: Map<String, List<String>>): Map<String, String> {
        val parent = HashMap<String, String>()
        fun root(id: String): String {
            var current = id
            while (true) {
                val next = parent[current] ?: return current
                if (next == current) return current
                current = next
            }
        }
        for ((base, tiers) in upgrades) {
            for (tier in tiers) {
                val a = root(base)
                val b = root(tier)
                if (a != b) parent[b] = a
            }
        }
        return (parent.keys + upgrades.keys).associateWith(::root)
    }

    private fun familyOf(id: String, families: Map<String, String>): String =
        if (isAbicase(id)) ABICASE else families[id] ?: id

    fun isAbicase(id: String): Boolean = id == ABICASE || id.startsWith("${ABICASE}_")

    fun tierRanks(upgrades: Map<String, List<String>>): Map<String, Int> {
        val ranks = HashMap<String, Int>()
        for ((base, tiers) in upgrades) {
            val chain = if (base in tiers) tiers else listOf(base) + tiers
            chain.forEachIndexed { index, id -> ranks[id] = maxOf(ranks[id] ?: 0, index) }
        }
        return ranks
    }

    fun slotIssues(
        owned: Collection<Owned>,
        families: Map<String, String>,
        ranks: Map<String, Int> = emptyMap(),
    ): Map<Owned, SlotIssue> {
        fun family(id: String) = familyOf(id, families)
        val countById = HashMap<String, Int>()
        val byFamily = HashMap<String, MutableList<Owned>>()
        for (accessory in owned) {
            countById[accessory.id] = (countById[accessory.id] ?: 0) + 1
            byFamily.getOrPut(family(accessory.id), ::mutableListOf).add(accessory)
        }
        val issues = HashMap<Owned, SlotIssue>()
        for (members in byFamily.values) {
            if (members.size <= 1) continue
            val bestPower = members.maxOf { magicalPower(it.id, it.rarity) }
            val bestRank = members.filter { magicalPower(it.id, it.rarity) == bestPower }.maxOf { ranks[it.id] ?: 0 }
            val topCount = members.count { magicalPower(it.id, it.rarity) == bestPower && (ranks[it.id] ?: 0) == bestRank }
            for (member in members) {
                val power = magicalPower(member.id, member.rarity)
                val rank = ranks[member.id] ?: 0
                val issue = when {
                    (countById[member.id] ?: 0) > 1 -> SlotIssue.DUPLICATE
                    power < bestPower || rank < bestRank -> SlotIssue.SUPERSEDED
                    topCount > 1 -> SlotIssue.DUPLICATE
                    else -> null
                }
                if (issue != null) issues[member] = issue
            }
        }
        return issues
    }

    fun missingRecombs(
        pages: Map<Int, List<Owned>>, families: Map<String, String>, ranks: Map<String, Int>, canRecombobulate: (String) -> Boolean,
    ): List<MissingRecomb> = pages.flatMap { (page, items) -> items.map { page to it } }
        .groupBy { (_, owned) -> familyOf(owned.id, families) }.values
        .mapNotNull { members ->
            val (page, owned) = members.maxWith(compareBy({ magicalPower(it.second.id, it.second.rarity) }, { ranks[it.second.id] ?: 0 }))
            if (owned.recombobulated != false || !canRecombobulate(owned.id)) return@mapNotNull null
            val next = SkyBlockRarity.ofLabel(owned.rarity)?.let { SkyBlockRarity.entries.getOrNull(it.ordinal + 1) } ?: return@mapNotNull null
            val gain = magicalPower(owned.id, next.label) - magicalPower(owned.id, owned.rarity)
            if (gain > 0) MissingRecomb(owned, gain, page) else null
        }
        .sortedWith(compareBy({ -it.gain }, { it.page }))

    fun familyPower(owned: Collection<Owned>, families: Map<String, String>): Map<String, Int> =
        owned.groupingBy { familyOf(it.id, families) }.fold(0) { best, accessory -> maxOf(best, magicalPower(accessory.id, accessory.rarity)) }

    fun summary(
        all: List<Accessory>, owned: Collection<Owned>, families: Map<String, String>, price: (String) -> Double?, limit: Int,
    ): Summary {
        fun family(id: String) = familyOf(id, families)
        val best = familyPower(owned, families)
        val ownedIds = owned.mapTo(HashSet()) { it.id }
        val candidates = all.mapNotNull { accessory ->
            if (accessory.soulbound || accessory.id in ownedIds) return@mapNotNull null
            val gain = magicalPower(accessory.id, accessory.rarity) - (best[family(accessory.id)] ?: 0)
            if (gain <= 0) return@mapNotNull null
            val cost = price(accessory.id)?.takeIf { it > 0.0 && it.isFinite() } ?: return@mapNotNull null
            Candidate(accessory, gain, cost)
        }
        val missing = candidates.map { family(it.accessory.id) }.filter { it !in best }.toSet().size
        return Summary(best.values.sum(), missing, candidates.sortedBy { it.coinsPerPower }.take(limit))
    }
}
