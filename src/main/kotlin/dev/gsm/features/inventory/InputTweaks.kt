package dev.gsm.features.inventory

import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.ContainerOverlays
import dev.gsm.util.cleanText
import dev.gsm.util.nowMs
import java.util.Optional
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.ContainerScreen
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack

@GsmFeature
internal object InputTweaks : Feature(
    "input_tweaks", "Input Tweaks", "cursor memory, scrollable tooltips, middle click and page scroll", Category.INVENTORY,
) {
    private val saveCursor = group("Cursor & Scrolling") { toggle("save_cursor", "Keep Cursor Between Menus", true) }
    private val cursorWindow = group("Cursor & Scrolling") {
        slider("cursor_window", "Cursor Memory (ms)", 500.0, 100.0..3000.0, visibleWhen = { saveCursor.value })
    }
    private val scrollTooltips = group("Cursor & Scrolling") { toggle("scroll_tooltips", "Scrollable Tooltips", true) }
    private val tooltipScale = group("Cursor & Scrolling") { slider("tooltip_scale", "Tooltip Scale", 1.0, 0.5..1.5) }
    private val noHotbarWrap = group("Cursor & Scrolling") {
        toggle("no_hotbar_wrap", "No Hotbar Scroll Wrap").describedAs("stops at the first and last slot")
    }
    private val middleClick = group("Shortcuts") { toggle("middle_click_fix", "Middle Click in SkyBlock Menus", true) }
    private val pageScroll = group("Shortcuts") { toggle("page_scroll", "Scroll to Change Page").describedAs("in skyblock menus") }
    private val invertPageScroll = group("Shortcuts") { toggle("invert_page_scroll", "Invert Page Scroll", visibleWhen = { pageScroll.value }) }
    private val cursor = CursorMemory()
    private val tooltip = TooltipScroll()
    private val pageGate = PageScrollGate()
    private val green = TextColor.fromLegacyFormat(ChatFormatting.GREEN)
    private var closingContainer = false

    init {
        GsmMod.events.subscribe<ContainerRenderEvent>(enabledCheck = { enabled }) { event ->
            val slot = (event.screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`()
            tooltip.hover(slot?.takeIf { it.hasItem() }?.let { it.index to it.item.hoverName.string })
        }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is AbstractContainerScreen<*>) return@register
            tooltip.reset()
            ScreenMouseEvents.allowMouseScroll(screen).register { _, _, _, _, vertical ->
                !(enabled && scrollTooltips.value && tooltip.scroll(vertical, nowMs(), scrollsAnyTooltip(screen)))
            }
            ScreenMouseEvents.afterMouseScroll(screen).register { _, _, _, _, vertical, consumed ->
                !consumed && enabled && pageScroll.value && scrollPage(screen, vertical)
            }
        }
    }

    private fun scrollsAnyTooltip(screen: AbstractContainerScreen<*>): Boolean =
        !ContainerOverlays.isCovered(screen) && (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`()?.hasItem() == true &&
            !(pageScroll.value && canTurnPage(screen))

    private fun canTurnPage(screen: AbstractContainerScreen<*>): Boolean =
        screen is ContainerScreen && GsmMod.skyBlock.inSkyBlock && PageButtons.isPagedMenu(screen.title.string) &&
            PageDirection.entries.any { pageButton(screen, it) != null }

    private fun pageButton(screen: AbstractContainerScreen<*>, direction: PageDirection): Slot? {
        val inventory = Minecraft.getInstance().player?.inventory
        return screen.menu.slots.firstOrNull {
            it.isActive && it.container !== inventory && it.hasItem() && isPageButton(it.item, direction)
        }
    }

    private fun scrollPage(screen: AbstractContainerScreen<*>, vertical: Double): Boolean {
        if (screen !is ContainerScreen || !GsmMod.skyBlock.inSkyBlock || !PageButtons.isPagedMenu(screen.title.string)) return false
        val direction = PageButtons.direction(vertical, invertPageScroll.value) ?: return false
        val client = Minecraft.getInstance()
        val player = client.player ?: return false
        val gameMode = client.gameMode ?: return false
        val menu = screen.menu
        if (menu !== player.containerMenu || !menu.carried.isEmpty) return false
        val button = pageButton(screen, direction) ?: return false
        if (pageGate.claim(menu.containerId, nowMs())) {
            gameMode.handleContainerInput(menu.containerId, button.index, 0, ContainerInput.PICKUP, player)
        }
        return true
    }

    private fun isPageButton(stack: ItemStack, direction: PageDirection): Boolean {
        val name = stack.hoverName
        if (!PageButtons.matches(cleanText(name.string), direction)) return false
        val firstPart = name.visit<Pair<Style, String>>({ style, text ->
            if (text.isBlank()) Optional.empty() else Optional.of(style to text)
        }, Style.EMPTY)
        return firstPart.map { (style, text) -> style.color == green || text.trimStart().startsWith("§a") }.orElse(false)
    }

    @JvmStatic
    fun onScreenChangeStart(outgoing: Screen?) {
        closingContainer = outgoing.keepsCursor()
    }

    @JvmStatic
    fun onScreenChangeEnd() {
        closingContainer = false
    }

    override fun onDisable() {
        cursor.forget()
        tooltip.reset()
    }

    private fun Screen?.keepsCursor(): Boolean = this is AbstractContainerScreen<*> || this is StorageBrowserScreen

    fun onMenuRequested() = cursor.menuRequested(nowMs())

    @JvmStatic
    fun onMouseGrab(x: Double, y: Double, windowWidth: Int, windowHeight: Int): Boolean {
        val keeps = enabled && saveCursor.value && closingContainer
        if (keeps) cursor.grabbed(x, y, windowWidth, windowHeight, nowMs()) else cursor.forget()
        return keeps
    }

    @JvmStatic
    fun restoreCursor(incoming: Screen?, windowWidth: Int, windowHeight: Int): DoubleArray? {
        val saved = cursor.released(windowWidth, windowHeight, nowMs(), cursorWindow.value.toLong(), incoming.keepsCursor()) ?: return null
        if (!enabled || !saveCursor.value) return null
        return doubleArrayOf(saved.first, saved.second)
    }

    @JvmStatic
    fun allowMiddleClick(screen: AbstractContainerScreen<*>): Boolean =
        enabled && middleClick.value && GsmMod.skyBlock.inSkyBlock && screen !is CreativeModeInventoryScreen &&
            screen.menu.carried.isEmpty

    @JvmStatic
    fun tooltipScale(): Float = if (enabled) tooltipScale.value.toFloat() else 1f

    @JvmStatic
    fun tooltipOffset(top: Int, height: Int, screenHeight: Int): Float {
        if (!enabled || !scrollTooltips.value || Minecraft.getInstance().gui.screen() !is AbstractContainerScreen<*>) return 0f
        val scale = tooltipScale()
        return tooltip.rendered(top, height, scale, screenHeight, nowMs()) / scale
    }

    @JvmStatic
    fun hotbarSelection(amount: Double, selected: Int, size: Int, vanilla: Int): Int =
        if (enabled && noHotbarWrap.value) HotbarScroll.withoutWrap(amount, selected, size) else vanilla
}
