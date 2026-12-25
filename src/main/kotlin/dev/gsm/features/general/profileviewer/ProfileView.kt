package dev.gsm.features.general.profileviewer

import dev.gsm.core.net.MojangProfile
import dev.gsm.core.repo.HypixelSkills
import dev.gsm.core.repo.NeuLeveling
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.core.skyblock.SkyBlockRarity
import dev.gsm.features.economy.AccessoryHelperLogic
import net.minecraft.world.item.ItemStack

internal data class LoadedPlayer(val player: MojangProfile, val profiles: List<ProfileData>, val collections: List<CollectionDefinition>)

internal sealed interface ProfileLoad {
    val name: String

    data class Loading(override val name: String) : ProfileLoad
    data class Failed(override val name: String, val message: String) : ProfileLoad
    data class Ready(val loaded: LoadedPlayer) : ProfileLoad {
        override val name: String get() = loaded.player.name
    }
}

internal sealed interface InventoryView {
    data class Pages(val pages: List<List<ItemStack>>, val names: List<String> = emptyList()) : InventoryView
    data class Unreadable(val reason: String) : InventoryView
}

internal data class PetEntry(
    val stats: PetStats,
    val level: LevelProgress?,
    val stack: ItemStack,
    val value: Double,
)

internal class ProfileView(
    val data: ProfileData,
    val inventories: Map<InventoryKind, InventoryView>,
    val pets: List<ItemStack>,
    val networth: Networth,
    val collections: List<CollectionCategory>,
    val petEntries: List<PetEntry> = emptyList(),
    val inventoryValues: Map<InventoryKind, Double> = emptyMap(),
    val inventoryCounts: Map<InventoryKind, Int> = emptyMap(),
    val leveling: NeuLeveling? = null,
    val magicalPower: Int? = data.magicalPower,
) {
    val activePet: PetEntry? get() = petEntries.firstOrNull { it.stats.active }

    val armorSlots: List<ItemStack> get() {
        val page = (inventories[InventoryKind.ARMOR] as? InventoryView.Pages)?.pages?.firstOrNull().orEmpty()
        return List(4) { page.getOrNull(it) ?: ItemStack.EMPTY }
    }

    val equipmentSlots: List<ItemStack> get() {
        val page = (inventories[InventoryKind.EQUIPMENT] as? InventoryView.Pages)?.pages?.firstOrNull().orEmpty()
        return List(4) { page.getOrNull(it) ?: ItemStack.EMPTY }
    }

    val hotbarSlots: List<ItemStack> get() {
        val page = (inventories[InventoryKind.INVENTORY] as? InventoryView.Pages)?.pages?.firstOrNull().orEmpty()
        return List(9) { page.getOrNull(27 + it) ?: ItemStack.EMPTY }
    }

    fun armorSet(number: Int): List<ItemStack> = set(InventoryKind.WARDROBE, number, data.wardrobeEquippedSlot, armorSlots)

    fun equipmentSet(number: Int): List<ItemStack> =
        set(InventoryKind.EQUIPMENT_SETS, number, data.loadouts?.equippedEquipment, equipmentSlots)

    private fun set(kind: InventoryKind, number: Int, equipped: Int?, worn: List<ItemStack>): List<ItemStack> {
        if (number == equipped) return worn
        val page = (inventories[kind] as? InventoryView.Pages)?.pages?.getOrNull((number - 1) / SETS_PER_PAGE).orEmpty()
        val column = (number - 1) % SETS_PER_PAGE
        return List(4) { row -> page.getOrNull(row * SETS_PER_PAGE + column) ?: ItemStack.EMPTY }
    }

    private companion object {
        const val SETS_PER_PAGE = LoadoutParser.SETS_PER_PAGE
    }
}

internal object ProfileViews {
    private const val ROW = 9
    private const val WARDROBE_PAGE = 36
    private const val CHEST_PAGE = 45
    private const val PLAYER_INVENTORY = 36

    fun build(
        data: ProfileData, collections: List<CollectionDefinition>, repo: NeuRepoIndex?, networth: ProfileNetworth, skills: HypixelSkills? = null,
    ): ProfileView {
        val inventories = (data.inventories.mapValues { (kind, encoded) -> inventory(kind, encoded, repo) } +
            data.itemPages.mapValues { (kind, pages) -> pages(kind, pages, repo) }).toSortedMap()
        val petLeveling = repo?.petLeveling
        val sortedPets = data.pets
            .sortedWith(compareByDescending<PetStats> { it.active }.thenByDescending { rarityRank(it.shownTier) }.thenByDescending { it.xp })
        val petEntries = sortedPets.map { stats ->
            val level = ProfileItemStacks.petLevel(stats, petLeveling)
            PetEntry(stats, level, ProfileItemStacks.pet(stats, level, repo), networth.petValue(stats))
        }
        val pets = petEntries.map { it.stack }
        val stacks = inventories.mapValues { (_, view) -> (view as? InventoryView.Pages)?.pages?.flatten().orEmpty() }
        val summary = networth.summarize(
            data.purse, data.bank, stacks - InventoryKind.RIFT, sortedPets, data.sacks, pets, data.personalBank, data.essence,
            data.shards, data.mining?.forge.orEmpty().map { it.id },
        )
        val valueByLabel = summary.lines.associate { it.label to it.coins }
        val inventoryValues = InventoryKind.entries.mapNotNull { kind ->
            valueByLabel[kind.label]?.let { kind to it }
        }.toMap()
        val inventoryCounts = stacks.mapValues { (_, list) -> list.count { !it.isEmpty } }
        return ProfileView(
            data = data,
            inventories = inventories,
            pets = pets,
            networth = summary,
            collections = data.collections?.let { ProfileCollections.categories(collections, it, data.collectionTiers) }.orEmpty(),
            petEntries = petEntries,
            inventoryValues = inventoryValues,
            inventoryCounts = inventoryCounts,
            leveling = repo?.leveling?.let { skills?.applyTo(it) ?: it },
            magicalPower = repo?.let { magicalPower(data, stacks[InventoryKind.ACCESSORIES].orEmpty(), it) } ?: data.magicalPower,
        )
    }

    private fun magicalPower(data: ProfileData, bag: List<ItemStack>, repo: NeuRepoIndex): Int? {
        val owned = bag.filterNot(ItemStack::isEmpty).mapNotNull { AccessoryHelperLogic.owned(SkyBlockItemUtil.metadata(it)) }
        if (owned.isEmpty()) return null
        val contacts = if (owned.any { AccessoryHelperLogic.isAbicase(it.id) }) data.abiphoneContacts ?: return null else 0
        val accessories = AccessoryHelperLogic.familyPower(owned, AccessoryHelperLogic.catalog(repo).families).values.sum()
        return accessories + contacts / 2
    }

    fun pageSlots(kind: InventoryKind, slots: List<LegacyItem?>): List<List<LegacyItem?>> = when (kind) {
        InventoryKind.INVENTORY -> listOf(playerInventoryOrder(slots))
        InventoryKind.ARMOR -> listOf(slots.asReversed())
        InventoryKind.EQUIPMENT, InventoryKind.BACKPACKS -> listOf(slots)
        InventoryKind.WARDROBE, InventoryKind.EQUIPMENT_SETS -> slots.chunked(WARDROBE_PAGE)
        InventoryKind.ENDER_CHEST, InventoryKind.ACCESSORIES, InventoryKind.VAULT,
        InventoryKind.BAGS, InventoryKind.MUSEUM, InventoryKind.RIFT -> slots.chunked(CHEST_PAGE)
    }.ifEmpty { listOf(emptyList()) }

    fun playerInventoryOrder(slots: List<LegacyItem?>): List<LegacyItem?> {
        val padded = slots.take(PLAYER_INVENTORY) + List((PLAYER_INVENTORY - slots.size).coerceAtLeast(0)) { null }
        return padded.drop(ROW) + padded.take(ROW)
    }

    private fun inventory(kind: InventoryKind, encoded: List<String>, repo: NeuRepoIndex?): InventoryView {
        val pages = ArrayList<List<ItemStack>>()
        for (data in encoded) {
            when (val decoded = ProfileNbt.decode(data)) {
                is DecodedInventory.Unreadable -> return InventoryView.Unreadable(decoded.reason)
                is DecodedInventory.Items -> pageSlots(kind, decoded.slots).mapTo(pages) { stacks(it, repo) }
            }
        }
        return InventoryView.Pages(pages)
    }

    private fun pages(kind: InventoryKind, encoded: List<EncodedPage>, repo: NeuRepoIndex?): InventoryView {
        val pages = ArrayList<List<ItemStack>>()
        val names = ArrayList<String>()
        for (page in encoded) {
            val slots = page.parts.flatMap { part ->
                (part?.let(ProfileNbt::decode) as? DecodedInventory.Items)?.slots ?: listOf(null)
            }
            val ordered = if (kind == InventoryKind.RIFT && page.name == LoadoutParser.RIFT_INVENTORY) playerInventoryOrder(slots) else slots
            for (chunk in pageSlots(kind, ordered)) {
                pages += stacks(chunk, repo)
                page.name?.let(names::add)
            }
        }
        return InventoryView.Pages(pages, names)
    }

    private fun stacks(slots: List<LegacyItem?>, repo: NeuRepoIndex?): List<ItemStack> =
        slots.map { item -> item?.let { ProfileItemStacks.stack(it, repo) } ?: ItemStack.EMPTY }

    private fun rarityRank(tier: String): Int =
        SkyBlockRarity.ofName(tier.uppercase())?.takeIf { it <= SkyBlockRarity.VERY_SPECIAL }?.ordinal ?: -1
}
