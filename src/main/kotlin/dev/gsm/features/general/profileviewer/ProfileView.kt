package dev.gsm.features.general.profileviewer

import dev.gsm.core.net.MojangProfile
import dev.gsm.core.repo.NeuRepoIndex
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
    data class Pages(val pages: List<List<ItemStack>>) : InventoryView
    data class Unreadable(val reason: String) : InventoryView
}

internal class ProfileView(
    val data: ProfileData,
    val inventories: Map<InventoryKind, InventoryView>,
    val pets: List<ItemStack>,
    val networth: Networth,
    val collections: List<CollectionCategory>,
)

internal object ProfileViews {
    private const val ROW = 9
    private const val WARDROBE_PAGE = 36
    private const val CHEST_PAGE = 45
    private const val PLAYER_INVENTORY = 36

    fun build(data: ProfileData, collections: List<CollectionDefinition>, repo: NeuRepoIndex?, networth: ProfileNetworth): ProfileView {
        val inventories = data.inventories.mapValues { (kind, encoded) -> inventory(kind, encoded, repo) }
        val petLeveling = repo?.petLeveling
        val pets = data.pets
            .sortedWith(compareByDescending<PetStats> { it.active }.thenByDescending { rarityRank(it.tier) }.thenByDescending { it.xp })
            .map { ProfileItemStacks.pet(it, ProfileItemStacks.petLevel(it, petLeveling), repo) }
        val stacks = inventories.mapValues { (_, view) -> (view as? InventoryView.Pages)?.pages?.flatten().orEmpty() }
        return ProfileView(
            data = data,
            inventories = inventories,
            pets = pets,
            networth = networth.summarize(data.purse, data.bank, stacks, data.pets, data.sacks),
            collections = data.collections?.let { ProfileCollections.categories(collections, it) }.orEmpty(),
        )
    }

    fun pageSlots(kind: InventoryKind, slots: List<LegacyItem?>): List<List<LegacyItem?>> = when (kind) {
        InventoryKind.INVENTORY -> listOf(playerInventoryOrder(slots))
        InventoryKind.ARMOR -> listOf(slots.asReversed())
        InventoryKind.EQUIPMENT, InventoryKind.BACKPACKS -> listOf(slots)
        InventoryKind.WARDROBE -> slots.chunked(WARDROBE_PAGE)
        InventoryKind.ENDER_CHEST, InventoryKind.ACCESSORIES, InventoryKind.VAULT -> slots.chunked(CHEST_PAGE)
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
                is DecodedInventory.Items -> pageSlots(kind, decoded.slots).mapTo(pages) { page ->
                    page.map { item -> item?.let { ProfileItemStacks.stack(it, repo) } ?: ItemStack.EMPTY }
                }
            }
        }
        return InventoryView.Pages(pages)
    }

    private val rarities = listOf("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC")

    private fun rarityRank(tier: String): Int = rarities.indexOf(tier.uppercase())
}
