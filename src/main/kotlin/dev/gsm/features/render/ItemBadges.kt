package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.render.ItemBadgeLogic.Kind
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.minecraft.client.Minecraft

internal object ItemBadges : Feature(
    "item_badges", "Item Slot Badges", "shows item levels, tiers and fuel on slots", Category.RENDER,
    defaultEnabled = true,
) {
    private val badgeToggles = arrayOf(
        Kind.PET_LEVEL to toggle("pet_level", "Pet level", true),
        Kind.STARS to toggle("stars", "Dungeon stars", true),
        Kind.BOOK_INITIALS to toggle("book_initials", "book enchant initials").describedAs("like S7 for sharpness 7"),
        Kind.BOOK_TIER to toggle("book_tier", "Book and shard tier", true),
        Kind.MINION_AND_CAKE to toggle("minion_and_cake", "minion, potion, kuudra, skull and cake tier", true),
        Kind.DRILL_FUEL to toggle("drill_fuel", "Drill fuel", true),
        Kind.MENU_LEVEL to toggle("menu_level", "skill and collection levels in menus"),
    )
    private val recombIndicator = toggle("recomb_indicator", "Upgrade indicator")
    private val badgeScale = slider("badge_scale", "Badge scale", 0.6, 0.45..0.85)
    private val cache = ItemBadgeLogic.Cache()
    private var badgeSettings = ItemBadgeLogic.Settings(emptySet(), false)

    init {
        listen<ContainerRenderEvent>(GsmMod.events, priority = -100, handler = ::render)
    }

    private fun render(event: ContainerRenderEvent) {
        val showUpgrade = recombIndicator.value
        val kindsChanged = badgeToggles.any { (kind, toggle) -> toggle.value != (kind in badgeSettings.kinds) }
        if (showUpgrade != badgeSettings.showUpgrade || kindsChanged) {
            val enabled = buildSet {
                for ((kind, toggle) in badgeToggles) if (toggle.value) add(kind)
            }
            badgeSettings = ItemBadgeLogic.Settings(enabled, showUpgrade)
        }
        if (badgeSettings.kinds.isEmpty() && !showUpgrade) return
        cache.prepare(event.screen, badgeSettings)
        val font = Minecraft.getInstance().font
        val scale = badgeScale.value.toFloat()
        val slots = event.screen.menu.slots
        for (index in slots.indices) {
            val slot = slots[index]
            if (!slot.isActive || !slot.hasItem()) continue
            val stack = slot.item
            val (badge, indicator) = cache.badges(slot.index, SkyBlockItemUtil.metadata(stack))
            if (badge == null && indicator == null) continue
            val x = slotScreenX(event.screen, slot)
            val y = slotScreenY(event.screen, slot)
            val alignLeft = stack.count <= 1
            if (badge != null) {
                val reservedWidth = if (indicator != null) font.width(indicator.text) * scale + 1f else 0f
                val fittedScale = minOf(scale, (14f - reservedWidth) / font.width(badge.text))
                drawFittedSlotBadge(event.graphics, x, y, badge.text, badge.color, fittedScale, topLeft = alignLeft)
            }
            if (indicator != null) {
                drawFittedSlotBadge(event.graphics, x, y, indicator.text, indicator.color, scale, topLeft = !alignLeft)
            }
        }
    }
}
