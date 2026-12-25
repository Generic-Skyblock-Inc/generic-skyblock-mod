package dev.gsm.features.general.profileviewer

import dev.gsm.ui.skija.UiIcon
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import net.minecraft.world.item.ItemStack

internal object ProfileLoadoutPage {
    private const val CARD_HEIGHT = 122f
    private const val SLOT_GAP = 4f
    private const val SET_GAP = 12f
    private val tuningNames = mapOf(
        "health" to "Health",
        "defense" to "Defense",
        "walk_speed" to "Speed",
        "strength" to "Strength",
        "critical_damage" to "Crit Damage",
        "critical_chance" to "Crit Chance",
        "attack_speed" to "Attack Speed",
        "intelligence" to "Intelligence",
    )

    fun draw(ctx: ProfilePageContext): Float {
        val view = ctx.view
        val top = ctx.content.y - ctx.scrollOffset
        val loadouts = view.data.loadouts
        val armorSets = usedSets(view, InventoryKind.WARDROBE, view.data.wardrobeEquippedSlot, view.armorSlots)
        val equipmentSets = usedSets(view, InventoryKind.EQUIPMENT_SETS, loadouts?.equippedEquipment, view.equipmentSlots)
        if (loadouts == null || loadouts.saved.isEmpty() && armorSets == 0 && equipmentSets == 0) {
            return ProfilePages.drawEmptyState(ctx.draw, ctx.content, "No loadouts", "this player has no saved loadouts or inventory api disabled")
        }
        var y = ProfileCards.strip(ctx, top, listOf(
            StripStat("Saved Loadouts", loadouts.saved.size.toString()),
            StripStat("Armor Sets", armorSets.toString(), destination = destination(view, InventoryKind.WARDROBE)),
            StripStat("Equipment Sets", equipmentSets.toString(), destination = destination(view, InventoryKind.EQUIPMENT_SETS)),
        ))
        if (loadouts.saved.isEmpty()) {
            return y - top + ProfilePages.drawEmptyState(
                ctx.draw, UiRect(ctx.content.x, y - 12f, ctx.content.w, 0f), "No saved loadouts", "open the armor or equipment sets above",
            )
        }
        val columns = if (ctx.content.w >= 560f) 2 else 1
        val cardW = (ctx.content.w - (columns - 1) * ProfileCards.GAP) / columns
        loadouts.saved.forEachIndexed { index, loadout ->
            val card = UiRect(
                ctx.content.x + index % columns * (cardW + ProfileCards.GAP),
                y + index / columns * (CARD_HEIGHT + ProfileCards.GAP),
                cardW,
                CARD_HEIGHT,
            )
            if (card.intersects(ctx.clip)) drawLoadout(ctx, card, loadout, loadouts)
        }
        y += Math.ceilDiv(loadouts.saved.size, columns) * (CARD_HEIGHT + ProfileCards.GAP)
        return y - top
    }

    private fun usedSets(view: ProfileView, kind: InventoryKind, equipped: Int?, worn: List<ItemStack>): Int {
        val pages = (view.inventories[kind] as? InventoryView.Pages)?.pages.orEmpty()
        val stored = pages.flatMapIndexed { page, stacks ->
            stacks.withIndex().filterNot { it.value.isEmpty }.map { page * LoadoutParser.SETS_PER_PAGE + it.index % LoadoutParser.SETS_PER_PAGE + 1 }
        }.toSet()
        return if (equipped != null && worn.any { !it.isEmpty }) (stored + equipped).size else stored.size
    }

    private fun destination(view: ProfileView, kind: InventoryKind): ProfileDestination? =
        ProfileDestination(ProfilePage.INVENTORY, kind).takeIf { kind in view.inventories }

    private fun drawLoadout(ctx: ProfilePageContext, card: UiRect, loadout: SavedLoadout, loadouts: ProfileLoadouts) {
        val draw = ctx.draw
        val equipped = loadout.armorSet != null && loadout.armorSet == loadouts.equippedArmor &&
            loadout.equipmentSet == loadouts.equippedEquipment
        draw.outlined(card, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        val left = card.x + ProfileCards.PAD
        val right = card.right - ProfileCards.PAD
        val number = draw.textRight("#${loadout.number}", right, card.y + 18f, UiTheme.muted, 11f, mono = true)
        draw.text(loadout.name, left, card.y + 18f, UiTheme.text, 13f, maxWidth = number - left - if (equipped) 78f else 8f, strong = true)
        if (equipped) ProfileDraw.pill(draw, number - 66f, card.y + 18f, "Wearing", ProfileColors.ACTIVE_GREEN, size = 10f, strong = true)

        val slot = ((right - left - SET_GAP - 6f * SLOT_GAP) / 8f).coerceIn(24f, 36f)
        val slotY = card.y + 35f
        drawSet(ctx, left, slotY, slot, loadout.armorSet?.let(ctx.view::armorSet), UiIcon.SHIELD)
        drawSet(ctx, left + 4f * (slot + SLOT_GAP) - SLOT_GAP + SET_GAP, slotY, slot, loadout.equipmentSet?.let(ctx.view::equipmentSet), UiIcon.SPARKLE)

        val cy = card.bottom - 23f
        val pet = loadout.petId?.let { id -> ctx.view.petEntries.firstOrNull { it.stats.uniqueId == id } }
        var x = left
        if (pet != null) {
            val petBox = UiRect(x, cy - 13f, 26f, 26f)
            ProfileDraw.itemSlot(draw, ctx.overlay, petBox, pet.stack, ctx.clip)
            x = petBox.right + 9f
        }
        val tuning = loadout.tuning.entries.sortedByDescending { it.value }
            .joinToString(", ") { (stat, points) -> "$points ${tuningNames[stat] ?: ProfileText.titleCase(stat)}" }
        val power = listOfNotNull(loadout.powerStone?.let { "$it power" }, tuning.takeIf(String::isNotEmpty)).joinToString(", ")
        val petName = pet?.let { entry ->
            entry.level?.let { "Lvl ${it.level} " }.orEmpty() + ProfileText.titleCase(entry.stats.type)
        }
        when {
            petName != null && power.isNotEmpty() -> {
                draw.text(petName, x, cy - 7f, ProfileColors.rarityOrDefault(pet.stats.shownTier), 12f, maxWidth = right - x)
                draw.text(power, x, cy + 8f, UiTheme.muted, 11f, maxWidth = right - x)
            }
            petName != null -> draw.text(petName, x, cy, ProfileColors.rarityOrDefault(pet.stats.shownTier), 12f, maxWidth = right - x)
            else -> draw.text(power.ifEmpty { "No pet or power set" }, x, cy, UiTheme.muted, 11f, maxWidth = right - x)
        }
    }

    private fun drawSet(ctx: ProfilePageContext, x: Float, y: Float, slot: Float, items: List<ItemStack>?, empty: UiIcon) {
        for (i in 0 until 4) {
            val box = UiRect(x + i * (slot + SLOT_GAP), y, slot, slot)
            ProfileDraw.itemSlot(ctx.draw, ctx.overlay, box, items?.get(i) ?: ItemStack.EMPTY, ctx.clip, emptyIcon = empty)
        }
    }
}
