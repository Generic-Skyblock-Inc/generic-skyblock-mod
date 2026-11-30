package dev.gsm.features.farming

import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.features.farming.GardenSuiteLogic.Crop
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

internal enum class VisitorRarity(val label: String, val color: Int) {
    UNCOMMON("uncommon", 0xFF55FF55.toInt()),
    RARE("rare", 0xFF5555FF.toInt()),
    LEGENDARY("legendary", 0xFFFFAA00.toInt()),
    MYTHIC("mythic", 0xFFFF55FF.toInt()),
    SPECIAL("special", 0xFFFF5555.toInt());

    companion object {
        fun of(name: String): VisitorRarity? = entries.firstOrNull { it.name.equals(name.trim(), true) }
    }
}

internal data class GardenRepoData(
    val milestones: Map<Crop, List<Long>>,
    val visitorRarities: Map<String, VisitorRarity>,
    val organicMatter: Map<String, Double>,
    val fuel: Map<String, Double>,
    val personalBestIncrements: Map<Crop, Int>,
    val dnaSolverAllowsEnds: Boolean,
    val gardenExp: List<Long>,
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(content: String): GardenRepoData {
            val root = json.parseToJsonElement(content).jsonObject
            return GardenRepoData(
                milestones = cropMap(root["crop_milestones"]?.jsonObject) { value ->
                    value.jsonArray.map { requireNotNull(it.jsonPrimitive.longOrNull) { "Bad milestone value" } }
                },
                visitorRarities = buildMap {
                    for ((name, visitor) in root["visitors"]?.jsonObject.orEmpty()) {
                        val fields = visitor as? JsonObject ?: continue
                        val rarity = (fields["new_rarity"] ?: fields["rarity"])?.primitiveString()?.let(VisitorRarity::of) ?: continue
                        put(name.lowercase(), rarity)
                    }
                },
                organicMatter = itemValues(root["organic_matter"]?.jsonObject),
                fuel = itemValues(root["fuel"]?.jsonObject),
                personalBestIncrements = cropMap(root["personal_best_increment"]?.jsonObject) { value ->
                    requireNotNull(value.jsonPrimitive.longOrNull?.toInt()) { "Bad personal best increment" }
                },
                dnaSolverAllowsEnds = root["dna_solver_allows_ends"]?.jsonPrimitive?.booleanOrNull ?: false,
                gardenExp = root["garden_exp"]?.jsonArray.orEmpty().map {
                    requireNotNull(it.jsonPrimitive.longOrNull) { "Bad garden exp value" }
                },
            )
        }

        fun repoCrop(key: String): Crop? = when (key) {
            "COCOA_BEANS" -> Crop.COCOA
            "SUGAR_CANE" -> Crop.CANE
            else -> Crop.entries.firstOrNull { it.name == key }
        }

        private fun <T> cropMap(source: JsonObject?, read: (JsonElement) -> T): Map<Crop, T> = buildMap {
            for ((key, value) in source.orEmpty()) {
                val crop = repoCrop(key) ?: continue
                put(crop, read(value))
            }
        }

        private fun itemValues(source: JsonObject?): Map<String, Double> = buildMap {
            for ((key, value) in source.orEmpty()) {
                val amount = (value as? JsonPrimitive)?.doubleOrNull?.takeIf { it > 0 } ?: continue
                put(key.replace('-', ':'), amount)
            }
        }

        private fun JsonElement.primitiveString(): String? =
            (this as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}

internal object GardenRepo {
    private val garden = SkyHanniRepo.constant("Garden", GardenRepoData::parse)

    val data: GardenRepoData? get() = garden.value
}
