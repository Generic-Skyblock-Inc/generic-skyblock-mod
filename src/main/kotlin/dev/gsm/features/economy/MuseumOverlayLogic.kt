package dev.gsm.features.economy

import dev.gsm.util.stripFormatting
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

internal data class MuseumEntry(val id: String, val name: String, val pieces: List<String>, val upgrade: String?)

internal class MuseumCatalog(val entries: Map<String, MuseumEntry>, private val entriesByItem: Map<String, List<String>>) {
    fun entriesFor(itemId: String): List<String> = entriesByItem[itemId].orEmpty()

    fun isDonated(entryId: String, donated: Set<String>): Boolean {
        var current: String? = entryId
        val seen = mutableSetOf<String>()
        while (current != null && seen.add(current)) {
            if (current in donated) return true
            current = entries[current]?.upgrade
        }
        return false
    }
}

internal sealed interface MuseumDonations {
    data class Known(val ids: Set<String>) : MuseumDonations
    data object Hidden : MuseumDonations
}

internal object MuseumParser {
    fun catalog(root: JsonObject): MuseumCatalog {
        val items = root["items"] as? JsonArray ?: return MuseumCatalog(emptyMap(), emptyMap())
        val singles = linkedMapOf<String, MuseumEntry>()
        val setPieces = linkedMapOf<String, MutableList<String>>()
        val setUpgrades = mutableMapOf<String, String>()
        val entriesByItem = mutableMapOf<String, MutableList<String>>()
        val aliases = mutableMapOf<String, String>()
        for (element in items) {
            val item = element as? JsonObject ?: continue
            val id = item.string("id") ?: continue
            val museum = item["museum_data"] as? JsonObject ?: continue
            val upgrades = (museum["parent"] as? JsonObject).orEmpty()
            val sets = (museum["armor_set_donation_xp"] as? JsonObject)?.keys.orEmpty()
            (museum["mapped_item_ids"] as? JsonArray)?.forEach { mapped ->
                (mapped as? JsonPrimitive)?.contentOrNull?.let { aliases[it] = id }
            }
            if (sets.isEmpty()) {
                val name = item.string("name")?.let(::stripFormatting)?.trim()?.ifEmpty { null } ?: id
                singles[id] = MuseumEntry(id, name, listOf(id), (upgrades[id] as? JsonPrimitive)?.contentOrNull)
                entriesByItem.getOrPut(id) { mutableListOf() }.add(id)
            } else {
                for (set in sets) {
                    setPieces.getOrPut(set) { mutableListOf() }.add(id)
                    (upgrades[set] as? JsonPrimitive)?.contentOrNull?.let { setUpgrades[set] = it }
                    entriesByItem.getOrPut(id) { mutableListOf() }.add(set)
                }
            }
        }
        for ((alias, base) in aliases) {
            if (alias !in entriesByItem) entriesByItem[alias] = entriesByItem[base] ?: continue
        }
        val entries = LinkedHashMap<String, MuseumEntry>(singles)
        for ((set, pieces) in setPieces) {
            if (set in entries) continue
            entries[set] = MuseumEntry(set, setName(set), pieces.toList(), setUpgrades[set])
        }
        return MuseumCatalog(entries, entriesByItem)
    }

    fun profileId(root: JsonObject, profileName: String?): String? {
        val profiles = (root["profiles"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val chosen = if (profileName == null) {
            profiles.firstOrNull { (it["selected"] as? JsonPrimitive)?.booleanOrNull == true }
        } else {
            profiles.firstOrNull { it.string("cute_name").equals(profileName, ignoreCase = true) }
        }
        return chosen?.string("profile_id")
    }

    fun donations(root: JsonObject, memberUuid: String, catalog: MuseumCatalog): MuseumDonations {
        val members = root["members"] as? JsonObject ?: return MuseumDonations.Hidden
        val member = members[memberUuid.replace("-", "").lowercase()] as? JsonObject ?: return MuseumDonations.Hidden
        val items = member["items"] as? JsonObject ?: return MuseumDonations.Hidden
        val ids = buildSet {
            for (id in items.keys) {
                add(id)
                addAll(catalog.entriesFor(id))
            }
        }
        return MuseumDonations.Known(ids)
    }

    private fun setName(id: String): String =
        id.split('_').filter(String::isNotEmpty).joinToString(" ") { part -> part.lowercase().replaceFirstChar(Char::uppercase) } + " Set"

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonObject?.orEmpty(): JsonObject = this ?: JsonObject(emptyMap())
}

internal object MuseumOverlayLogic {
    data class Pick(val entry: MuseumEntry, val price: Double?)

    data class Summary(val owned: List<Pick>, val cheapest: List<Pick>, val missing: Int)

    fun donationStatus(catalog: MuseumCatalog, donated: Set<String>, itemId: String): Boolean? {
        val entries = catalog.entriesFor(itemId).ifEmpty { return null }
        return entries.any { catalog.isDonated(it, donated) }
    }

    fun summarize(
        catalog: MuseumCatalog, donated: Set<String>, ownedItemIds: Collection<String>, price: (String) -> Double?, cheapestLimit: Int,
    ): Summary {
        val missing = catalog.entries.values.filterNot { catalog.isDonated(it.id, donated) }
        val missingIds = missing.mapTo(mutableSetOf()) { it.id }
        val ownedIds = ownedItemIds.flatMap(catalog::entriesFor).filter { it in missingIds }.toSet()
        val owned = ownedIds.mapNotNull { catalog.entries[it] }.sortedBy { it.name }.map { Pick(it, entryPrice(it, price)) }
        val cheapest = missing.asSequence()
            .filter { it.id !in ownedIds }
            .mapNotNull { entry -> entryPrice(entry, price)?.let { Pick(entry, it) } }
            .sortedBy { it.price }
            .take(cheapestLimit.coerceAtLeast(0))
            .toList()
        return Summary(owned, cheapest, missing.size)
    }

    fun entryPrice(entry: MuseumEntry, price: (String) -> Double?): Double? {
        var total = 0.0
        for (piece in entry.pieces) total += price(piece) ?: return null
        return total
    }

    fun isMuseumMenu(title: String): Boolean = "Museum" in stripFormatting(title)
}
