package dev.gsm.features.economy

import dev.gsm.core.net.SkyBlockProfiles
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.SortedMapStore
import dev.gsm.util.placeFittedSidePanel
import dev.gsm.util.string
import dev.gsm.util.stripFormatting
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.nio.file.Path

internal data class MuseumEntry(val id: String, val name: String, val pieces: List<String>, val upgrade: String?)

internal class MuseumCatalog(
    val entries: Map<String, MuseumEntry>,
    private val entriesByItem: Map<String, List<String>>,
    private val aliases: Map<String, String> = emptyMap(),
    private val itemNames: Map<String, String> = emptyMap(),
) {
    private val entriesByName: Map<String, List<String>> = buildMap {
        val grouped = mutableMapOf<String, MutableList<String>>()
        for (entry in this@MuseumCatalog.entries.values) {
            val clean = normalizeName(entry.name)
            if (clean.isNotEmpty()) grouped.getOrPut(clean) { mutableListOf() }.add(entry.id)
            if (clean.endsWith(" set")) {
                val base = clean.removeSuffix(" set").trim()
                if (base.isNotEmpty()) grouped.getOrPut(base) { mutableListOf() }.add(entry.id)
            }
        }
        for ((id, name) in itemNames) {
            val clean = normalizeName(name)
            val targets = entriesByItem[id].orEmpty()
            if (clean.isNotEmpty() && targets.isNotEmpty()) {
                val list = grouped.getOrPut(clean) { mutableListOf() }
                for (target in targets) if (target !in list) list.add(target)
            }
        }
        putAll(grouped)
    }

    fun entriesFor(itemId: String): List<String> = entriesByItem[itemId].orEmpty()
    fun entriesForName(name: String): List<String> = entriesByName[normalizeName(name)].orEmpty()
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

    private companion object {
        val trailingSymbols = Regex("""[\s✪◆✦⚚]+$""")
        val leadingSymbols = Regex("""^[\s⚚]+""")

        fun normalizeName(raw: String): String = stripFormatting(raw)
            .replace(leadingSymbols, "")
            .replace(trailingSymbols, "")
            .trim()
            .lowercase()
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
            val bounds = placeFittedSidePanel(chest, width, height, preferredWidth, 8 + rows * rowHeight, occupied) ?: continue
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

internal object MuseumMenuScanner {
    private val categoryTitle = Regex("""^Museum\s*[➜>-]\s*(?:Weapons|Armor Sets|Rarities)\b.*""", RegexOption.IGNORE_CASE)

    fun isCategoryMenu(title: String): Boolean = categoryTitle.matches(stripFormatting(title).trim())

    fun isInnerSlot(slotIndex: Int, containerSize: Int): Boolean {
        if (slotIndex < 0 || slotIndex >= containerSize) return false
        val row = slotIndex / 9
        val col = slotIndex % 9
        val rows = containerSize / 9
        return row in 1 until (rows - 1) && col in 1..7
    }

    fun donatedEntriesFromSlot(
        catalog: MuseumCatalog,
        itemId: String?,
        displayName: String,
        lore: List<String>,
        isGrayDye: Boolean,
    ): Set<String> {
        if (isGrayDye) return emptySet()
        val cleanLore = lore.map { stripFormatting(it).trim().lowercase() }
        if (cleanLore.any { "not donated" in it || "click to donate" in it || "haven't donated" in it }) return emptySet()
        val looksDonated = cleanLore.any {
            "donated" in it || "click to take" in it || "click to put back" in it || "in museum" in it || "click to view" in it
        }
        if (!looksDonated) return emptySet()
        val byId = itemId?.let(catalog::canonicalItemId)?.let(catalog::entriesFor).orEmpty()
        if (byId.isNotEmpty()) return byId.toSet()
        return catalog.entriesForName(displayName).toSet()
    }
}

internal class MuseumDonationStore(path: Path) :
    SortedMapStore<Set<String>>(path, "museum-donations", SetSerializer(String.serializer()), isEmpty = Map<String, Set<String>>::isEmpty) {
    private var loaded = false
    private val cached = linkedMapOf<String, MutableSet<String>>()

    fun key(uuid: String, profile: String?): String {
        val cleanUuid = SkyBlockProfiles.memberKey(uuid)
        val cleanProfile = profile?.trim()?.lowercase()?.takeIf(String::isNotEmpty) ?: "default"
        return "$cleanUuid:$cleanProfile"
    }

    @Synchronized
    fun get(uuid: String, profile: String?): Set<String> {
        ensureLoaded()
        return cached[key(uuid, profile)]?.toSet().orEmpty()
    }

    @Synchronized
    fun merge(uuid: String, profile: String?, entries: Collection<String>): Set<String> {
        ensureLoaded()
        val profileKey = key(uuid, profile)
        val existing = cached.getOrPut(profileKey) { linkedSetOf() }
        if (existing.addAll(entries)) persist()
        return existing.toSet()
    }

    @Synchronized
    fun replace(uuid: String, profile: String?, entries: Set<String>): Set<String> {
        ensureLoaded()
        val profileKey = key(uuid, profile)
        val current = cached[profileKey]
        if (current != entries) {
            cached[profileKey] = entries.toMutableSet()
            persist()
        }
        return entries
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val initial = runCatching { load() }.getOrDefault(emptyMap())
        for ((k, v) in initial) cached[k] = v.toMutableSet()
    }

    private fun persist() {
        runCatching { save(cached.mapValues { it.value.toSortedSet() }) }
    }
}
