package dev.gsm.features.general.profileviewer

import dev.gsm.util.obj
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal data class EncodedPage(val name: String?, val parts: List<String?>)

internal data class SavedLoadout(
    val number: Int,
    val name: String,
    val armorSet: Int?,
    val equipmentSet: Int?,
    val petId: String?,
    val powerStone: String?,
    val tuning: Map<String, Int>,
)

internal data class ProfileLoadouts(
    val saved: List<SavedLoadout> = emptyList(),
    val equippedArmor: Int? = null,
    val equippedEquipment: Int? = null,
)

internal object LoadoutParser {
    const val SETS_PER_PAGE = 9
    const val RIFT_INVENTORY = "Inventory"
    private const val MAX_SETS = 90
    private val armorSlots = listOf("HELMET", "CHESTPLATE", "LEGGINGS", "BOOTS")
    private val equipmentSlots = (1..4).map { "EQUIPMENT_SLOT_$it" }
    private val toolkitFlags = setOf("IN_USE", "IS_UNLOCKED")

    fun loadouts(member: JsonObject): ProfileLoadouts? {
        val loadout = member.obj("loadout") ?: return null
        val tuning = member.obj("accessory_bag_storage")?.obj("tuning")
        val saved = loadout.obj("loadouts").orEmpty().mapNotNull { (key, value) ->
            val entry = value as? JsonObject ?: return@mapNotNull null
            val number = key.toIntOrNull() ?: return@mapNotNull null
            val tuningSlot = entry.number("tuning_points_slot")?.toInt()
            SavedLoadout(
                number = number,
                name = entry.text("name") ?: "Loadout $number",
                armorSet = entry.number("armor_set_id")?.toInt(),
                equipmentSet = entry.number("equipment_set_id")?.toInt(),
                petId = entry.text("pet"),
                powerStone = entry.text("power_stone")?.let(ProfileText::titleCase),
                tuning = tuningSlot?.let { tuning?.obj("slot_$it") }?.counts().orEmpty()
                    .filterValues { it > 0 }.mapValues { it.value.toInt() },
            )
        }.filter { it.armorSet != null || it.equipmentSet != null || it.petId != null || it.powerStone != null }
        return ProfileLoadouts(
            saved = saved.sortedBy { it.number },
            equippedArmor = loadout.obj("armor")?.number("equipped_set")?.toInt()?.takeIf { it > 0 },
            equippedEquipment = loadout.obj("equipment")?.number("equipped_set")?.toInt()?.takeIf { it > 0 },
        )
    }

    fun itemPages(profile: JsonObject, member: JsonObject): Map<InventoryKind, List<EncodedPage>> {
        val loadout = member.obj("loadout")
        return mapOf(
            InventoryKind.WARDROBE to setPages(loadout?.obj("armor"), armorSlots),
            InventoryKind.EQUIPMENT_SETS to setPages(loadout?.obj("equipment"), equipmentSlots),
            InventoryKind.BAGS to bags(member),
            InventoryKind.MUSEUM to museum(profile.obj("museum")),
            InventoryKind.RIFT to rift(member.obj("rift")?.obj("inventory")),
        ).filterValues { pages -> pages.any { page -> page.parts.any { it != null } } }
    }

    private fun setPages(sets: JsonObject?, slots: List<String>): List<EncodedPage> {
        val byNumber = sets.orEmpty().mapNotNull { (key, value) ->
            val number = key.toIntOrNull()?.takeIf { it in 1..MAX_SETS } ?: return@mapNotNull null
            (value as? JsonObject)?.let { number to it }
        }.toMap()
        val pages = Math.ceilDiv(byNumber.keys.maxOrNull() ?: return emptyList(), SETS_PER_PAGE)
        return List(pages) { page ->
            EncodedPage(null, slots.flatMap { slot ->
                (1..SETS_PER_PAGE).map { column -> byNumber[page * SETS_PER_PAGE + column]?.data(slot) }
            })
        }
    }

    private fun bags(member: JsonObject): List<EncodedPage> {
        val inventory = member.obj("inventory")
        val bags = inventory?.obj("bag_contents")
        val shared = member.obj("shared_inventory")
        return listOf(
            EncodedPage("Sack of Sacks", listOf(bags?.data("sacks_bag"))),
            EncodedPage("Fishing Bag", listOf(bags?.data("fishing_bag"))),
            EncodedPage("Potion Bag", listOf(bags?.data("potion_bag"))),
            EncodedPage("Quiver", listOf(bags?.data("quiver"))),
            EncodedPage("Farming Toolkit", toolkit(member.obj("garden_player_data")?.obj("farming_toolkit"))),
            EncodedPage("Hunting Toolkit", toolkit(member.obj("foraging")?.obj("hunting_toolkit"))),
            EncodedPage("Carnival Masks", listOf(shared?.data("carnival_mask_inventory_contents"))),
            EncodedPage("Candy Bag", listOf(shared?.data("candy_inventory_contents"))),
            EncodedPage("Placed Backpacks", inventory?.obj("backpack_icons").orEmpty().entries
                .sortedBy { (slot, _) -> slot.toIntOrNull() ?: Int.MAX_VALUE }
                .map { (_, value) -> (value as? JsonObject)?.text("data") }),
        ).filter { page -> page.parts.any { it != null } }
    }

    private fun toolkit(toolkit: JsonObject?): List<String> {
        if (toolkit?.flag("IS_UNLOCKED") != true) return emptyList()
        val inUse = toolkit.obj("IN_USE")
        return toolkit.filterKeys { it !in toolkitFlags }.flatMap { (category, tools) ->
            (tools as? JsonArray).orEmpty().mapIndexedNotNull { index, tool ->
                (tool as? JsonObject)?.text("data")?.takeUnless { inUse?.obj(category)?.flag(index.toString()) == true }
            }
        }
    }

    private fun museum(museum: JsonObject?): List<EncodedPage> {
        val donated = museum?.obj("items").orEmpty().values
            .filterNot { (it as? JsonObject)?.flag("borrowing") == true } + (museum?.get("special") as? JsonArray).orEmpty()
        return listOf(EncodedPage(null, donated.mapNotNull { (it as? JsonObject)?.data("items") }))
    }

    private fun rift(inventory: JsonObject?): List<EncodedPage> = listOf(
        EncodedPage(RIFT_INVENTORY, listOf(inventory?.data("inv_contents"))),
        EncodedPage("Armor and Equipment", listOf(inventory?.data("inv_armor"), inventory?.data("equipment_contents"))),
        EncodedPage("Ender Chest", listOf(inventory?.data("ender_chest_contents"))),
    ).filter { page -> page.parts.any { it != null } }

    private fun JsonObject.data(key: String): String? = obj(key)?.text("data")
}
