package dev.gsm.features.economy

import dev.gsm.core.net.SkyBlockProfiles
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.string
import dev.gsm.util.stripFormatting
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal data class MuseumEntry(val id: String, val name: String, val pieces: List<String>, val upgrade: String?)

internal class MuseumCatalog(
    val entries: Map<String, MuseumEntry>,
    private val entriesByItem: Map<String, List<String>>,
    private val aliases: Map<String, String> = emptyMap(),
    private val itemNames: Map<String, String> = emptyMap(),
) {
    fun entriesFor(itemId: String): List<String> = entriesByItem[itemId].orEmpty()
    fun canonicalItemId(itemId: String): String = aliases[itemId] ?: itemId
    fun itemName(itemId: String): String = itemNames[itemId] ?: itemId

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
        val itemNames = mutableMapOf<String, String>()
        for (element in items) {
            val item = element as? JsonObject ?: continue
            val id = item.string("id") ?: continue
            val museum = item["museum_data"] as? JsonObject ?: continue
            val name = item.string("name")?.let(::stripFormatting)?.trim()?.ifEmpty { null } ?: id
            itemNames[id] = name
            val upgrades = (museum["parent"] as? JsonObject).orEmpty()
            val sets = (museum["armor_set_donation_xp"] as? JsonObject)?.keys.orEmpty()
            (museum["mapped_item_ids"] as? JsonArray)?.forEach { mapped ->
                (mapped as? JsonPrimitive)?.contentOrNull?.let { aliases[it] = id }
            }
            if (sets.isEmpty()) {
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
        val mappedAliases = buildMap {
            for ((alias, base) in aliases) {
                if (alias in entriesByItem) continue
                entriesByItem[alias] = entriesByItem[base] ?: continue
                put(alias, base)
            }
        }
        val entries = LinkedHashMap<String, MuseumEntry>(singles)
        for ((set, pieces) in setPieces) {
            if (set in entries) continue
            entries[set] = MuseumEntry(set, setName(set), pieces.toList(), setUpgrades[set])
        }
        return MuseumCatalog(entries, entriesByItem, mappedAliases, itemNames)
    }

    fun profileId(root: JsonObject, profileName: String?): String? {
        val chosen = if (profileName == null) SkyBlockProfiles.selected(root) else SkyBlockProfiles.named(root, profileName)
        return chosen?.string("profile_id")
    }

    fun donations(root: JsonObject, memberUuid: String, catalog: MuseumCatalog): MuseumDonations {
        val members = root["members"] as? JsonObject ?: return MuseumDonations.Hidden
        val member = members[SkyBlockProfiles.memberKey(memberUuid)] as? JsonObject ?: return MuseumDonations.Hidden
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

    private fun JsonObject?.orEmpty(): JsonObject = this ?: JsonObject(emptyMap())
}

internal object MuseumOverlayLogic {
    private val museumMenuTitle = Regex("""^(?:Your Museum|Museum(?: (?!.*\b(?:Rewards|Appraisal)\b).+)?)$""")

    data class Pick(val entry: MuseumEntry, val price: Double?)

    data class Summary(val owned: List<Pick>, val cheapest: List<Pick>, val remaining: List<Pick>, val missing: Int)

    fun donationStatus(catalog: MuseumCatalog, donated: Set<String>, itemId: String): Boolean? {
        val entries = catalog.entriesFor(itemId).ifEmpty { return null }
        return entries.any { catalog.isDonated(it, donated) }
    }

    fun summarize(
        catalog: MuseumCatalog, donated: Set<String>, ownedItemIds: Collection<String>, price: (String) -> Double?, cheapestLimit: Int,
    ): Summary {
        val missing = catalog.entries.values.filterNot { catalog.isDonated(it.id, donated) }
        val ownedIds = ownedItemIds.mapTo(hashSetOf(), catalog::canonicalItemId)
        val owned = mutableListOf<Pick>()
        val unowned = mutableListOf<Pick>()
        for (entry in missing) {
            val pieces = entry.pieces.filterNot(ownedIds::contains)
            if (pieces.isEmpty()) {
                owned += Pick(entry, entryPrice(entry, price))
                continue
            }
            val unownedEntry = if (pieces.size == entry.pieces.size) entry else entry.copy(
                name = "${entry.name}, missing ${pieces.joinToString(transform = catalog::itemName)}",
                pieces = pieces,
            )
            unowned += Pick(unownedEntry, entryPrice(unownedEntry, price))
        }
        val ordered = unowned.sortedWith(compareBy<Pick> { it.price ?: Double.POSITIVE_INFINITY }.thenBy { it.entry.name })
        val cheapest = ordered.take(cheapestLimit.coerceAtLeast(0)).takeWhile { it.price != null }
        return Summary(owned.sortedBy { it.entry.name }, cheapest, ordered.drop(cheapest.size), missing.size)
    }

    data class Panel(val bounds: ContainerPanelBounds, val first: Int, val count: Int, val scrollable: Boolean)

    fun panel(
        chest: ContainerPanelBounds, width: Int, height: Int, preferredWidth: Int, rowHeight: Int,
        total: Int, offset: Int, occupied: List<ContainerPanelBounds>,
    ): Panel? {
        val capacity = minOf(total, (height - 8) / rowHeight)
        for (rows in capacity downTo 1) {
            val scrollable = rows < total
            val visible = if (scrollable) rows - 1 else rows
            if (visible == 0) break
            val bounds = sidePanelPlacement(chest, width, height, preferredWidth, 8 + rows * rowHeight, occupied) ?: continue
            val first = offset.coerceIn(0, total - visible)
            return Panel(bounds, first, visible, scrollable)
        }
        return null
    }

    fun nameWidth(innerWidth: Int, priceWidth: Int): Int =
        (innerWidth - priceWidth - if (priceWidth > 0) 4 else 0).coerceAtLeast(0)

    fun entryPrice(entry: MuseumEntry, price: (String) -> Double?): Double? {
        var total = 0.0
        for (piece in entry.pieces) total += price(piece) ?: return null
        return total
    }

    fun isMuseumMenu(title: String): Boolean = museumMenuTitle.matches(stripFormatting(title).trim())
}
