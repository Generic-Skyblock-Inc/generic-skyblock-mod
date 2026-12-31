package dev.gsm.features.inventory

import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.HotbarSlotRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.inventory.ItemBadgeLogic.Kind
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.ItemStack

@GsmFeature
internal object ItemBadges : Feature(
    "item_badges", "Slot Text", "shows item levels, tiers and fuel on slots", Category.INVENTORY,
    defaultEnabled = true,
) {
    private val badgeToggles = arrayOf(
        Kind.PET_LEVEL to toggle("pet_level", "Pet Level", true),
        Kind.STARS to toggle("stars", "Dungeon Stars", true),
        Kind.BOOK_INITIALS to toggle("book_initials", "Book Enchant Initials").describedAs("like S7 for sharpness 7"),
        Kind.BOOK_TIER to toggle("book_tier", "Book and Shard Tier", true),
        Kind.MINION_AND_CAKE to toggle("minion_and_cake", "Minion, Potion, Kuudra, Skull and Cake Tier", true),
        Kind.DRILL_FUEL to toggle("drill_fuel", "Drill Fuel", true),
        Kind.MENU_LEVEL to toggle("menu_level", "Skill and Collection Levels in Menus", true),
        Kind.ACCESSORY_MENU to toggle("accessory_menu", "Tuning Points and Power Stones", true),
        Kind.UPGRADE_MENUS to toggle("upgrade_menus", "Essence Shop and Garden Upgrades", true),
    )
    private val recombIndicator = toggle("recomb_indicator", "Upgrade Indicator")
    private val badgeScale = slider("badge_scale", "Badge Scale", 0.6, 0.45..0.85)
    private val containerCache = ItemBadgeLogic.Cache()
    private val hotbarCache = ItemBadgeLogic.Cache()
    private var badgeSettings = ItemBadgeLogic.Settings(emptySet(), false)

    init {
        listen<ContainerRenderEvent>(GsmMod.events, priority = -100, handler = ::render)
        listen<HotbarSlotRenderEvent.After>(GsmMod.events, priority = -100, handler = ::renderHotbarSlot)
    }

    override fun onDisable() {
        containerCache.clear()
        hotbarCache.clear()
    }

    private fun render(event: ContainerRenderEvent) {
        if (!refreshSettings()) return
        containerCache.prepare(event.screen, badgeSettings, event.screen.title.string)
        val scale = badgeScale.value.toFloat()
        for (slot in event.screen.menu.slots) {
            if (!slot.isActive || !slot.hasItem()) continue
            val stack = slot.item
            val badges = containerCache.badges(slot.index, SkyBlockItemUtil.metadata(stack), slot.container !is Inventory)
            drawBadges(event.graphics, slotScreenX(event.screen, slot), slotScreenY(event.screen, slot), stack, badges, scale)
        }
    }

    private fun renderHotbarSlot(event: HotbarSlotRenderEvent.After) {
        if (!refreshSettings()) return
        hotbarCache.prepare(this, badgeSettings)
        val badges = hotbarCache.badges(event.inventorySlot, SkyBlockItemUtil.metadata(event.stack))
        drawBadges(event.graphics, event.x, event.y, event.stack, badges, badgeScale.value.toFloat())
    }

    private fun refreshSettings(): Boolean {
        val showUpgrade = recombIndicator.value
        val kindsChanged = badgeToggles.any { (kind, toggle) -> toggle.value != (kind in badgeSettings.kinds) }
        if (showUpgrade != badgeSettings.showUpgrade || kindsChanged) {
            val enabled = buildSet {
                for ((kind, toggle) in badgeToggles) if (toggle.value) add(kind)
            }
            badgeSettings = ItemBadgeLogic.Settings(enabled, showUpgrade)
        }
        return badgeSettings.kinds.isNotEmpty() || showUpgrade
    }

    private fun drawBadges(graphics: GuiGraphicsExtractor, x: Int, y: Int, stack: ItemStack, badges: ItemBadgeLogic.SlotBadges, scale: Float) {
        val (badge, indicator) = badges
        if (badge == null && indicator == null) return
        val alignLeft = stack.count <= 1
        if (badge != null && badge.asStackCount) {
            val font = Minecraft.getInstance().font
            graphics.text(font, badge.text, x + 17 - font.width(badge.text), y + 9, badge.color, true)
        } else if (badge != null) {
            val font = Minecraft.getInstance().font
            val reservedWidth = if (indicator != null) font.width(indicator.text) * scale + 1f else 0f
            val fittedScale = minOf(scale, (14f - reservedWidth) / font.width(badge.text))
            drawFittedSlotBadge(graphics, x, y, badge.text, badge.color, fittedScale, topLeft = alignLeft)
        }
        if (indicator != null) {
            drawFittedSlotBadge(graphics, x, y, indicator.text, indicator.color, scale, topLeft = !alignLeft)
        }
    }
}
