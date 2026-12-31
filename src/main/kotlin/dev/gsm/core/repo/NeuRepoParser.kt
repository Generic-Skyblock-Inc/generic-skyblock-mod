package dev.gsm.core.repo

import com.mojang.brigadier.exceptions.CommandSyntaxException
import dev.gsm.core.net.BoundedBody
import dev.gsm.util.stripFormatting
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import net.minecraft.SharedConstants
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.TagParser
import net.minecraft.resources.Identifier
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.nio.file.Path
import java.util.zip.ZipFile
import kotlin.math.floor

internal data class NeuItemOverlay(val minecraftId: String?, val itemModel: Identifier?, val customData: CompoundTag? = null)

internal class NeuRepoIndexBuilder(dataVersion: () -> Int = {
    SharedConstants.tryDetectVersion()
    SharedConstants.getCurrentVersion().dataVersion().version()
}) {
    private class VersionedOverlay(val version: Int, val overlay: NeuItemOverlay)

    private val supportedDataVersion by lazy(dataVersion)
    private val items = LinkedHashMap<String, NeuItem>()
    private val overlays = HashMap<String, VersionedOverlay>()
    private val recipes = ArrayList<NeuRecipe>()
    private var reforgeStones: Map<String, NeuReforgeStone> = emptyMap()
    private var starUpgrades: Map<String, NeuStarUpgrades> = emptyMap()
    private var gemstoneSlotCosts: Map<String, Map<String, List<NeuIngredient>>> = emptyMap()
    private var misc = NeuMiscConstants()
    private var leveling = NeuLeveling()
    private var petLeveling = NeuPetLeveling()
    private var petNumbers: Map<String, Map<String, NeuPetNumbers>> = emptyMap()
    private var georgePrices: Map<String, Double> = emptyMap()
    private var fairySouls: Map<String, List<NeuCoordinate>> = emptyMap()
    private val miningBlocks = ArrayList<NeuMiningBlock>()
    var skippedFiles = 0
        private set

    fun accepts(path: String): Boolean = itemPath.matches(path) || path in constantFiles || miningBlockPath.matches(path) ||
        overlayPath.matchEntire(path)?.groupValues?.get(1)?.toIntOrNull()?.let { it <= supportedDataVersion } == true

    fun add(path: String, content: String) {
        try {
            val overlay = overlayPath.matchEntire(path)
            if (overlay != null) {
                val (version, id) = overlay.destructured
                addOverlay(version.toIntOrNull(), id, content)
                return
            }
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
                PET_NUMS -> petNumbers = NeuRepoParser.petNumbers(root)
                GEORGE -> georgePrices = NeuRepoParser.georgePrices(root)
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
        } catch (_: CommandSyntaxException) {
            skippedFiles++
        }
    }

    private fun addOverlay(version: Int?, id: String, content: String) {
        if (version == null || version > supportedDataVersion || version <= (overlays[id]?.version ?: -1)) return
        overlays[id] = VersionedOverlay(version, NeuRepoParser.overlay(content))
    }

    fun build(version: String): NeuRepoIndex {
        require(items.isNotEmpty()) { "NEU repo has no items" }
        val itemOverlays = overlays.filterKeys(items::containsKey).mapValues { it.value.overlay }
        return NeuRepoIndex(
            version, items.toMap(), recipes.toList(), reforgeStones, starUpgrades, gemstoneSlotCosts,
            misc, leveling, petLeveling, fairySouls, miningBlocks.toList(),
            itemOverlays = itemOverlays, petNumbers = petNumbers, georgePrices = georgePrices,
        )
    }

    private companion object {
        const val REFORGE_STONES = "constants/reforgestones.json"
        const val ESSENCE_COSTS = "constants/essencecosts.json"
        const val GEMSTONE_COSTS = "constants/gemstonecosts.json"
        const val MISC = "constants/misc.json"
        const val LEVELING = "constants/leveling.json"
        const val PETS = "constants/pets.json"
        const val PET_NUMS = "constants/petnums.json"
        const val GEORGE = "constants/george.json"
        const val FAIRY_SOULS = "constants/fairy_souls.json"
        val constantFiles = setOf(REFORGE_STONES, ESSENCE_COSTS, GEMSTONE_COSTS, MISC, LEVELING, PETS, PET_NUMS, GEORGE, FAIRY_SOULS)
        val itemPath = Regex("""items/[^/]+\.json""")
        val overlayPath = Regex("""itemsOverlay/(\d+)/([^/]+)\.snbt""")
        val miningBlockPath = Regex("""mining/blocks/(?:[^/]+/)*[^/]+\.json""")
    }
}

internal object NeuRepoParser {
    data class ParsedItem(val item: NeuItem, val recipes: List<NeuRecipe>)

    private const val MAX_ENTRY_BYTES = 8 * 1024 * 1024
    private const val MAX_EXPANDED_BYTES = 512 * 1024 * 1024
    private val gridSlots = listOf("A1", "A2", "A3", "B1", "B2", "B3", "C1", "C2", "C3")
    private val skullValue = Regex("""Value:\\?"([A-Za-z0-9+/=]+)\\?"""")

    fun readArchive(archive: Path, version: String): Pair<NeuRepoIndex, Int> {
        val builder = NeuRepoIndexBuilder()
        var remaining = MAX_EXPANDED_BYTES
        ZipFile(archive.toFile()).use { zip ->
            for (entry in zip.entries()) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                if (entry.isDirectory) continue
                if ('\\' in entry.name || entry.name.split('/').any { it.isEmpty() || it == "." || it == ".." }) continue
                val path = entry.name.substringAfter('/', "")
                if (!builder.accepts(path)) continue
                if (entry.size > remaining) throw IOException("Expanded NEU repo exceeds the size limit")
                val content = BoundedBody.readBytes(zip.getInputStream(entry), minOf(MAX_ENTRY_BYTES, remaining))
                remaining -= content.size
                builder.add(path, content.toString(Charsets.UTF_8))
            }
        }
        return builder.build(version) to builder.skippedFiles
    }

    fun item(root: JsonObject): ParsedItem {
        val id = root.string("internalname")?.takeIf(String::isNotBlank) ?: error("Missing internalname")
        val nbt = root.string("nbttag")
        val info = root.stringList("info").filter(String::isNotBlank)
        val lore = root.stringList("lore")
        val item = NeuItem(
            id = id,
            displayName = root.string("displayname").orEmpty(),
            lore = lore,
            minecraftId = root.string("itemid").orEmpty(),
            skullTexture = nbt?.let { skullValue.find(it)?.groupValues?.get(1) },
            damage = root.number("damage")?.toInt() ?: 0,
            glint = nbt?.contains("ench:[") == true,
            info = info.filter { webLink(it) == null },
            wikiPage = info.firstNotNullOfOrNull(::webLink),
            requirements = useRequirements(lore),
            craftRequirements = craftRequirements(root),
            location = npcLocation(root),
        )
        val recipes = buildList {
            (root["recipe"] as? JsonObject)?.let { crafting(it, id) }?.let { add(it) }
            (root["recipes"] as? JsonArray)?.forEach { element -> (element as? JsonObject)?.let { recipe(it, id) }?.let { add(it) } }
        }
        return ParsedItem(item, recipes)
    }

    private val requirementLine = Regex("""^❣\s*Requires\s+""")
    private val slayerRequirement = Regex("""^([A-Z]+)_(\d+)$""")
    private val slayerNames = mapOf("ZOMBIE" to "Zombie", "SPIDER" to "Spider", "WOLF" to "Wolf", "EMAN" to "Enderman", "BLAZE" to "Blaze", "VAMPIRE" to "Vampire")

    private fun useRequirements(lore: List<String>): List<String> {
        val lines = lore.map { stripFormatting(it).trim() }
        return lines.mapIndexedNotNull { i, line ->
            if (!requirementLine.containsMatchIn(line)) return@mapIndexedNotNull null
            val continued = lines.getOrNull(i + 1)?.takeIf { line.last() !in ".!" && it.isNotEmpty() && !requirementLine.containsMatchIn(it) }
            listOfNotNull(line.replaceFirst(requirementLine, ""), continued).joinToString(" ").trimEnd('.', '!')
        }
    }

    private fun craftRequirements(root: JsonObject): List<String> = listOfNotNull(
        root.string("crafttext")?.let(::stripFormatting)?.trim()?.removePrefix("Requires")?.trimStart(':', ' ')?.takeIf(String::isNotEmpty),
        root.string("slayer_req")?.let(slayerRequirement::matchEntire)?.let { match ->
            val (type, level) = match.destructured
            slayerNames[type]?.let { "$it Slayer $level" }
        },
    ).distinct()

    private fun webLink(raw: String): URI? = try {
        URI(stripFormatting(raw).trim()).takeIf { it.scheme?.lowercase() in setOf("http", "https") && it.host != null && it.userInfo == null }
    } catch (_: URISyntaxException) {
        null
    }

    fun overlay(content: String): NeuItemOverlay {
        val tag = TagParser.parseCompoundFully(content)
        val minecraftId = tag.getString("id").orElse(null)?.let(Identifier::tryParse)?.toString()
        val components = tag.getCompoundOrEmpty("components")
        val itemModel = components.getString("minecraft:item_model").orElse(null)?.let(Identifier::tryParse)
        require(minecraftId != null || itemModel != null) { "NEU item overlay has no item ID or model" }
        return NeuItemOverlay(minecraftId, itemModel, components.getCompound("minecraft:custom_data").orElse(null))
    }

    private fun npcLocation(root: JsonObject): NeuLocation? {
        val island = root.string("island")?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val x = root.number("x") ?: return null
        val y = root.number("y") ?: return null
        val z = root.number("z") ?: return null
        return NeuLocation(island, floor(x).toInt(), floor(y).toInt(), floor(z).toInt())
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
            val stats = (entry["reforgeStats"] as? JsonObject).orEmpty().mapNotNull { (rarity, value) ->
                val fields = value as? JsonObject ?: return@mapNotNull null
                rarity to fields.keys.mapNotNull { stat -> fields.string(stat)?.let { stat to it } }.toMap()
            }.toMap()
            val targetIds = (entry["itemTypes"] as? JsonObject)?.stringList("internalName").orEmpty()
            put(modifier, NeuReforgeStone(stoneId, reforgeName, modifier, costs, entry.string("itemTypes"), targetIds, stats))
        }
    }

    private val modifierJunk = Regex("""[^a-z0-9\s_-]""")
    private val modifierSeparators = Regex("""[\s-]""")

    internal fun nbtModifier(reforgeName: String): String =
        reforgeName.lowercase().replace(modifierJunk, "").replace(modifierSeparators, "_")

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
            customOffsets = custom.associate { (type, value) -> type to value.intMap("rarity_offset") }.filterValues { it.isNotEmpty() },
        )
    }

    fun petNumbers(root: JsonObject): Map<String, Map<String, NeuPetNumbers>> = buildMap {
        for ((petId, tiersEl) in root) {
            val tiersObj = tiersEl as? JsonObject ?: continue
            val tiers = buildMap {
                for ((tier, dataEl) in tiersObj) {
                    val data = dataEl as? JsonObject ?: continue
                    val low = data["1"] as? JsonObject ?: continue
                    val high = data["100"] as? JsonObject ?: low
                    val curve = data.string("stats_levelling_curve")?.split(':')
                    val minLvl = curve?.getOrNull(0)?.toIntOrNull() ?: 1
                    val maxLvl = curve?.getOrNull(1)?.toIntOrNull() ?: 100
                    put(
                        tier,
                        NeuPetNumbers(
                            statsLow = low.doubleMap("statNums"),
                            statsHigh = high.doubleMap("statNums"),
                            otherLow = low.doubleList("otherNums"),
                            otherHigh = high.doubleList("otherNums"),
                            minLevel = minLvl,
                            maxLevel = maxLvl,
                        ),
                    )
                }
            }
            if (tiers.isNotEmpty()) put(petId, tiers)
        }
    }

    fun georgePrices(root: JsonObject): Map<String, Double> =
        root.doubleMap("prices").filter { (id, price) -> id.isNotBlank() && price > 0.0 }

    private fun JsonObject.doubleList(key: String): List<Double> =
        (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.let { p -> p.doubleOrNull ?: p.contentOrNull?.toDoubleOrNull() }?.takeIf(Double::isFinite) }

    private fun JsonObject.doubleMap(key: String): Map<String, Double> =
        (this[key] as? JsonObject).orEmpty().mapNotNull { (name, value) ->
            (value as? JsonPrimitive)?.let { p -> p.doubleOrNull ?: p.contentOrNull?.toDoubleOrNull() }?.takeIf(Double::isFinite)?.let { name to it }
        }.toMap()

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

    private fun JsonObject?.orEmpty(): Map<String, JsonElement> = this ?: emptyMap()
}
