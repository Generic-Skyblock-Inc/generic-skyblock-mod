package dev.gsm.core.repo

import dev.gsm.core.net.BoundedBody
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.nio.file.Path
import java.util.zip.ZipFile

internal class NeuRepoIndexBuilder {
    private val items = LinkedHashMap<String, NeuItem>()
    private val recipes = ArrayList<NeuRecipe>()
    private var reforgeStones: Map<String, NeuReforgeStone> = emptyMap()
    private var starUpgrades: Map<String, NeuStarUpgrades> = emptyMap()
    private var gemstoneSlotCosts: Map<String, Map<String, List<NeuIngredient>>> = emptyMap()
    private var misc = NeuMiscConstants()
    private var leveling = NeuLeveling()
    private var petLeveling = NeuPetLeveling()
    private var fairySouls: Map<String, List<NeuCoordinate>> = emptyMap()
    private val miningBlocks = ArrayList<NeuMiningBlock>()
    var skippedFiles = 0
        private set

    fun accepts(path: String): Boolean = itemPath.matches(path) || path in constantFiles || miningBlockPath.matches(path)

    fun add(path: String, content: String) {
        try {
            val root = Json.parseToJsonElement(content) as? JsonObject ?: error("Expected a JSON object")
            if (miningBlockPath.matches(path)) {
                miningBlocks += NeuRepoParser.miningBlock(root)
                return
            }
            when (path) {
                REFORGE_STONES -> reforgeStones = NeuRepoParser.reforgeStones(root)
                ESSENCE_COSTS -> starUpgrades = NeuRepoParser.starUpgrades(root)
                GEMSTONE_COSTS -> gemstoneSlotCosts = NeuRepoParser.gemstoneSlotCosts(root)
                MISC -> misc = NeuRepoParser.misc(root)
                FAIRY_SOULS -> fairySouls = NeuRepoParser.fairySouls(root)
                LEVELING -> leveling = NeuRepoParser.leveling(root)
                PETS -> petLeveling = NeuRepoParser.petLeveling(root)
                else -> {
                    val parsed = NeuRepoParser.item(root)
                    items[parsed.item.id] = parsed.item
                    recipes += parsed.recipes
                }
            }
        } catch (_: IllegalArgumentException) {
            skippedFiles++
        } catch (_: IllegalStateException) {
            skippedFiles++
        }
    }

    fun build(version: String): NeuRepoIndex {
        require(items.isNotEmpty()) { "NEU repo has no items" }
        return NeuRepoIndex(version, items.toMap(), recipes.toList(), reforgeStones, starUpgrades, gemstoneSlotCosts, misc, leveling, petLeveling, fairySouls, miningBlocks.toList())
    }

    private companion object {
        const val REFORGE_STONES = "constants/reforgestones.json"
        const val ESSENCE_COSTS = "constants/essencecosts.json"
        const val GEMSTONE_COSTS = "constants/gemstonecosts.json"
        const val MISC = "constants/misc.json"
        const val LEVELING = "constants/leveling.json"
        const val PETS = "constants/pets.json"
        const val FAIRY_SOULS = "constants/fairy_souls.json"
        val constantFiles = setOf(REFORGE_STONES, ESSENCE_COSTS, GEMSTONE_COSTS, MISC, LEVELING, PETS, FAIRY_SOULS)
        val itemPath = Regex("""items/[^/]+\.json""")
        val miningBlockPath = Regex("""mining/blocks/(?:[^/]+/)*[^/]+\.json""")
    }
}

internal object NeuRepoParser {
    data class ParsedItem(val item: NeuItem, val recipes: List<NeuRecipe>)

    private const val MAX_ENTRY_BYTES = 8 * 1024 * 1024
    private val gridSlots = listOf("A1", "A2", "A3", "B1", "B2", "B3", "C1", "C2", "C3")
    private val skullValue = Regex("""Value:\\?"([A-Za-z0-9+/=]+)\\?"""")

    fun readArchive(archive: Path, version: String): Pair<NeuRepoIndex, Int> {
        val builder = NeuRepoIndexBuilder()
        ZipFile(archive.toFile()).use { zip ->
            for (entry in zip.entries()) {
                if (entry.isDirectory) continue
                val path = entry.name.substringAfter('/', "")
                if (!builder.accepts(path)) continue
                val content = BoundedBody.read(zip.getInputStream(entry), MAX_ENTRY_BYTES)
                builder.add(path, content)
            }
        }
        return builder.build(version) to builder.skippedFiles
    }

    fun item(root: JsonObject): ParsedItem {
        val id = root.string("internalname")?.takeIf(String::isNotBlank) ?: error("Missing internalname")
        val nbt = root.string("nbttag")
        val item = NeuItem(
            id = id,
            displayName = root.string("displayname").orEmpty(),
            lore = root.stringList("lore"),
            minecraftId = root.string("itemid").orEmpty(),
            skullTexture = nbt?.let { skullValue.find(it)?.groupValues?.get(1) },
            damage = root.number("damage")?.toInt() ?: 0,
            glint = nbt?.contains("ench:[") == true,
        )
        val recipes = buildList {
            (root["recipe"] as? JsonObject)?.let { crafting(it, id) }?.let { add(it) }
            (root["recipes"] as? JsonArray)?.forEach { element -> (element as? JsonObject)?.let { recipe(it, id) }?.let { add(it) } }
        }
        return ParsedItem(item, recipes)
    }

    private fun recipe(root: JsonObject, ownerId: String): NeuRecipe? = when (root.string("type")) {
        "crafting" -> crafting(root, ownerId)
        "forge" -> forge(root, ownerId)
        "npc_shop" -> npcShop(root, ownerId)
        "trade" -> trade(root)
        "katgrade" -> katUpgrade(root)
        "drops" -> mobDrops(root, ownerId)
        else -> null
    }

    private fun crafting(root: JsonObject, ownerId: String): NeuRecipe.Crafting? {
        val grid = gridSlots.map { slot -> root.string(slot)?.let(NeuIngredient::parse) }
        if (grid.all { it == null }) return null
        return NeuRecipe.Crafting(grid, output(root, ownerId))
    }

    private fun forge(root: JsonObject, ownerId: String): NeuRecipe.Forge? {
        val inputs = root.stringList("inputs").mapNotNull(NeuIngredient::parse).takeIf { it.isNotEmpty() } ?: return null
        return NeuRecipe.Forge(inputs, output(root, ownerId), root.number("duration")?.toLong() ?: 0L)
    }

    private fun npcShop(root: JsonObject, ownerId: String): NeuRecipe.NpcShop? {
        val output = root.string("result")?.let(NeuIngredient::parse) ?: return null
        return NeuRecipe.NpcShop(ownerId, root.stringList("cost").mapNotNull(NeuIngredient::parse), output)
    }

    private fun trade(root: JsonObject): NeuRecipe.Trade? {
        val cost = root.string("cost")?.let(NeuIngredient::parse) ?: return null
        val output = root.string("result")?.let(NeuIngredient::parse) ?: return null
        return NeuRecipe.Trade(cost, output)
    }

    private fun katUpgrade(root: JsonObject): NeuRecipe.KatUpgrade? {
        val input = root.string("input")?.let(NeuIngredient::parse) ?: return null
        val output = root.string("output")?.let(NeuIngredient::parse) ?: return null
        return NeuRecipe.KatUpgrade(
            input = input,
            output = output,
            materials = root.stringList("items").mapNotNull(NeuIngredient::parse),
            coins = root.number("coins") ?: 0.0,
            durationSeconds = root.number("time")?.toLong() ?: 0L,
        )
    }

    private fun mobDrops(root: JsonObject, ownerId: String): NeuRecipe.MobDrops? {
        val drops = (root["drops"] as? JsonArray).orEmpty().mapNotNull { element ->
            val drop = element as? JsonObject ?: return@mapNotNull null
            val item = drop.string("id")?.let(NeuIngredient::parse) ?: return@mapNotNull null
            NeuRecipe.Drop(item, drop.string("chance"))
        }
        if (drops.isEmpty()) return null
        return NeuRecipe.MobDrops(
            mobId = ownerId,
            mobName = root.string("name").orEmpty(),
            level = root.number("level")?.toInt(),
            coins = root.number("coins"),
            drops = drops,
        )
    }

    private fun output(root: JsonObject, ownerId: String): NeuIngredient {
        val id = root.string("overrideOutputId")?.takeIf(String::isNotBlank) ?: ownerId
        val count = root.number("count")?.takeIf { it > 0.0 } ?: 1.0
        return NeuIngredient(id, count)
    }

    fun reforgeStones(root: JsonObject): Map<String, NeuReforgeStone> = buildMap {
        for ((key, element) in root) {
            val entry = element as? JsonObject ?: continue
            val reforgeName = entry.string("reforgeName") ?: continue
            val stoneId = entry.string("internalName") ?: key
            val modifier = entry.string("nbtModifier") ?: nbtModifier(reforgeName)
            val costs = (entry["reforgeCosts"] as? JsonObject).orEmpty()
                .mapNotNull { (rarity, cost) -> (cost as? JsonPrimitive)?.longOrNull?.let { rarity to it } }
                .toMap()
            put(modifier, NeuReforgeStone(stoneId, reforgeName, modifier, costs))
        }
    }

    internal fun nbtModifier(reforgeName: String): String =
        reforgeName.lowercase().replace(Regex("""[^a-z0-9\s_-]"""), "").replace(Regex("""[\s-]"""), "_")

    fun starUpgrades(root: JsonObject): Map<String, NeuStarUpgrades> = buildMap {
        for ((id, element) in root) {
            val entry = element as? JsonObject ?: continue
            val type = entry.string("type") ?: continue
            val items = entry["items"] as? JsonObject
            val tiers = generateSequence(1) { it + 1 }
                .map { star -> star to entry.number(star.toString())?.toInt() }
                .takeWhile { (_, essence) -> essence != null }
                .map { (star, essence) ->
                    NeuStarTier(essence ?: 0, items?.stringList(star.toString()).orEmpty().mapNotNull(NeuIngredient::parse))
                }
                .toList()
            if (tiers.isNotEmpty()) put(id, NeuStarUpgrades(type, tiers))
        }
    }

    fun gemstoneSlotCosts(root: JsonObject): Map<String, Map<String, List<NeuIngredient>>> = buildMap {
        for ((id, element) in root) {
            val slots = element as? JsonObject ?: continue
            put(id, slots.keys.associateWith { slot -> slots.stringList(slot).mapNotNull(NeuIngredient::parse) })
        }
    }

    fun misc(root: JsonObject): NeuMiscConstants {
        val upgradeRoot = root["talisman_upgrades"] as? JsonObject
        val upgrades = upgradeRoot?.keys?.associateWith { upgradeRoot.stringList(it) }.orEmpty()
        val ignored = (root["ignored_talisman"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
        val minions = (root["minions"] as? JsonObject).orEmpty().mapNotNull { (id, tier) ->
            (tier as? JsonPrimitive)?.longOrNull?.toInt()?.let { id to it }
        }.toMap()
        return NeuMiscConstants(upgrades, ignored, minions)
    }

    fun leveling(root: JsonObject): NeuLeveling = NeuLeveling(
        skillXp = root.longList("leveling_xp"),
        skillCaps = root.intMap("leveling_caps"),
        runecraftingXp = root.longList("runecrafting_xp"),
        socialXp = root.longList("social"),
        catacombsXp = root.longList("catacombs"),
        slayerXp = (root["slayer_xp"] as? JsonObject)?.let { slayers -> slayers.keys.associateWith { slayers.longList(it) } }.orEmpty(),
        hotmXp = root.longList("HOTM"),
    )

    fun petLeveling(root: JsonObject): NeuPetLeveling {
        val custom = (root["custom_pet_leveling"] as? JsonObject).orEmpty().mapNotNull { (type, value) -> (value as? JsonObject)?.let { type to it } }
        return NeuPetLeveling(
            levels = root.longList("pet_levels"),
            rarityOffset = root.intMap("pet_rarity_offset"),
            extraLevels = custom.filter { (_, value) -> value.number("type") == 1.0 }
                .associate { (type, value) -> type to value.longList("pet_levels") },
            maxLevels = custom.mapNotNull { (type, value) -> value.number("max_level")?.toInt()?.let { type to it } }.toMap(),
        )
    }

    private fun JsonObject.longList(key: String): List<Long> =
        (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.longOrNull }

    private fun JsonObject.intMap(key: String): Map<String, Int> =
        (this[key] as? JsonObject).orEmpty().mapNotNull { (name, value) -> (value as? JsonPrimitive)?.longOrNull?.toInt()?.let { name to it } }.toMap()

    fun fairySouls(root: JsonObject): Map<String, List<NeuCoordinate>> = buildMap {
        for ((mode, element) in root) {
            val entries = element as? JsonArray ?: continue
            val souls = entries.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(NeuCoordinate::parse) }
            if (souls.isNotEmpty()) put(mode, souls)
        }
    }

    fun miningBlock(root: JsonObject): NeuMiningBlock = NeuMiningBlock(
        name = requireNotNull(root.string("name")) { "Mining block has no name" },
        breakingPower = root.number("breakingPower")?.toInt() ?: 0,
        strength = root.number("blockStrength")?.toInt() ?: 0,
        baseDrop = root.string("baseDrop"),
        variants = (root["blocks189"] as? JsonArray).orEmpty().mapNotNull { element ->
            val variant = element as? JsonObject ?: return@mapNotNull null
            NeuMiningBlockVariant(variant.string("itemId") ?: return@mapNotNull null, variant.stringList("onlyIn"))
        },
    )

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.number(key: String): Double? =
        (this[key] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }?.takeIf { it.isFinite() }

    private fun JsonObject.stringList(key: String): List<String> =
        (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()

    private fun JsonObject?.orEmpty(): Map<String, JsonElement> = this ?: emptyMap()
}
