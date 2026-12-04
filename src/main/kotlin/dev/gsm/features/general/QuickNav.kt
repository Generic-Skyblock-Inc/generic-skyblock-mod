package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.overlay.StorageOverlay
import dev.gsm.features.overlay.captureOverlayLeftClick
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.containerBounds
import dev.gsm.util.nowMs
import dev.gsm.util.occupiedOverlayBounds
import dev.gsm.util.placeUnoccupiedPanel
import dev.gsm.util.reserveOverlayBounds
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.WeakHashMap

@GsmFeature
internal object QuickNav : Feature(
    "quick_nav", "Quick Nav", "row of command buttons above and below menus", Category.GENERAL,
    defaultEnabled = true,
) {
    private val buttons = List(QuickNavLogic.MAX_BUTTONS) { index ->
        val row = if (index < QuickNavLogic.PER_ROW) "Top Row" else "Bottom Row"
        group(row) { text("button_${index + 1}", "Button ${index + 1}", QuickNavLogic.defaults.getOrElse(index) { "" }) }
            .describedAs("item id then command, like ender_chest /storage")
    }
    private val icons = HashMap<String, ItemStack>()
    private val visible = WeakHashMap<AbstractContainerScreen<*>, List<Pair<QuickNavLogic.Entry, ContainerPanelBounds>>>()
    private var lastCommandAt: Long? = null

    init {
        listen<ContainerRenderEvent>(GsmMod.events, priority = -140, handler = ::render)
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is AbstractContainerScreen<*> || screen is CreativeModeInventoryScreen) return@register
            captureOverlayLeftClick(screen) { x, y ->
                val entry = hitTab(screen, x, y) ?: return@captureOverlayLeftClick false
                run(screen, entry)
                true
            }
        }
    }

    private fun shown(screen: AbstractContainerScreen<*>): Boolean =
        enabled && GsmMod.skyBlock.inSkyBlock && screen !is CreativeModeInventoryScreen && !StorageOverlay.hidesBackground(screen) &&
            Minecraft.getInstance().gui.screen() === screen

    private fun entries(): List<QuickNavLogic.Entry?> = buttons.map { QuickNavLogic.parse(it.value) }

    private fun frame(screen: AbstractContainerScreen<*>): QuickNavLogic.Frame {
        val access = screen as AbstractContainerScreenAccess
        val menu = screen.menu
        val chestRows = (menu as? ChestMenu)?.rowCount
        val height = QuickNavLogic.imageHeight(chestRows, menu.slots.maxOfOrNull { it.y })
        return QuickNavLogic.Frame(access.`gsm$getLeftPos`(), access.`gsm$getTopPos`(), access.`gsm$getImageWidth`(), height, screen.height)
    }

    private fun hitTab(screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int): QuickNavLogic.Entry? {
        if (!shown(screen)) return null
        return visible[screen]?.lastOrNull { (_, bounds) -> bounds.contains(mouseX, mouseY) }?.first
    }

    private fun run(screen: AbstractContainerScreen<*>, entry: QuickNavLogic.Entry) {
        if (QuickNavLogic.isCurrent(entry.command, stripFormatting(screen.title.string).trim())) return
        val now = nowMs()
        if (lastCommandAt?.let { now - it < COMMAND_COOLDOWN_MS } == true) return
        lastCommandAt = now
        ClientFeedback.sendServerCommand(entry.command)
    }

    private fun render(event: ContainerRenderEvent) {
        val screen = event.screen
        visible.remove(screen)
        if (!shown(screen)) return
        val frame = frame(screen)
        val title = stripFormatting(screen.title.string).trim()
        val graphics = event.graphics
        val font = Minecraft.getInstance().font
        val area = ContainerPanelBounds(0, 0, screen.width, screen.height)
        val controls = QuickNavLogic.placeTabs(entries(), frame, area, occupiedOverlayBounds(screen) + containerBounds(screen))
        for ((_, bounds) in controls) reserveOverlayBounds(screen, bounds)
        visible[screen] = controls
        var hovered: QuickNavLogic.Entry? = null
        for ((entry, tab) in controls) {
            val current = QuickNavLogic.isCurrent(entry.command, title)
            val hover = tab.contains(event.mouseX, event.mouseY)
            if (hover) hovered = entry
            RoundedBoxes.outlined(graphics, tab.x, tab.y, tab.x + tab.width, tab.y + tab.height, if (hover) UiTheme.hover else UiTheme.raised,
                if (current) UiTheme.accent else UiTheme.outline, RoundedBoxes.CONTROL_RADIUS)
            val inset = (tab.width - 16) / 2
            graphics.item(icon(entry.itemId), tab.x + inset, tab.y + inset)
        }
        hovered?.let { graphics.setTooltipForNextFrame(font, Component.literal("/${it.command}"), event.mouseX, event.mouseY) }
    }

    private fun icon(itemId: String): ItemStack = icons.getOrPut(itemId) {
        val item = Identifier.tryParse(itemId)?.let { BuiltInRegistries.ITEM.getOptional(it).orElse(null) }
        ItemStack(item?.takeUnless { it == Items.AIR } ?: Items.BARRIER)
    }

    private const val COMMAND_COOLDOWN_MS = 400L
}

internal object QuickNavLogic {
    const val PER_ROW = 7
    const val MAX_BUTTONS = PER_ROW * 2
    const val TAB_SIZE = 22
    private const val TAB_PITCH = 25
    private const val TAB_GAP = 2
    private const val CHEST_FRAME_HEIGHT = 114
    private const val SLOT_ROW = 18
    private const val BELOW_LAST_SLOT = 24

    val defaults = listOf(
        "nether_star /sbmenu",
        "diamond_sword /skills",
        "painting /collection",
        "bone /pets",
        "leather_chestplate /wardrobe",
        "armor_stand /eq",
        "ender_chest /storage",
        "gold_block /ah",
        "emerald /bz",
        "crafting_table /craft",
        "bundle /sacks",
        "player_head /loadout",
    )

    data class Entry(val itemId: String, val command: String)

    data class Frame(val left: Int, val top: Int, val width: Int, val height: Int, val screenHeight: Int)

    data class Tab(val x: Int, val y: Int, val size: Int) {
        fun contains(px: Int, py: Int): Boolean = px in x until x + size && py in y until y + size
    }

    private val auctionTitle = "Auctions Browser|Co-op Auction House|Auction House|Manage Auctions|Your Bids|BIN Auction View|Auction View|Auctions:.*"
    private val menuTitles = mapOf(
        "sbmenu" to "SkyBlock Menu",
        "skills" to "Your Skills",
        "collection" to "Collections",
        "pets" to PetExtrasLogic.PETS_MENU_TITLE,
        "storage" to """(?:Rift )?Storage(?: \(\d+/\d+\))?""",
        "sacks" to "Sack of Sacks",
        "accessories" to """(?:\(\d+/\d+\) )?Accessory Bag(?: \(\d+/\d+\))?""",
        "ah" to auctionTitle,
        "bz" to "(?:Co-op )?Bazaar .*",
        "craft" to "Craft Item",
    ).mapValues { Regex(it.value) }

    fun parse(text: String): Entry? {
        val trimmed = text.trim()
        val split = trimmed.indexOfFirst(Char::isWhitespace)
        if (split <= 0) return null
        val itemId = trimmed.substring(0, split).lowercase()
        val command = trimmed.substring(split).trim().trimStart('/').trim()
        if (command.isEmpty() || Identifier.tryParse(itemId) == null) return null
        return Entry(itemId, command)
    }

    fun isCurrent(command: String, title: String): Boolean {
        return when (val name = command.lowercase()) {
            "wardrobe", "armor" -> WardrobeLogic.menu(title) == WardrobeMenu.ARMOR
            "eq", "equipment" -> WardrobeLogic.menu(title) == WardrobeMenu.EQUIPMENT
            "loadout", "loadouts" -> WardrobeLogic.menu(title) == WardrobeMenu.LOADOUTS
            else -> menuTitles[name]?.matches(title) == true
        }
    }

    fun imageHeight(chestRows: Int?, lowestSlotY: Int?): Int = when {
        chestRows != null -> CHEST_FRAME_HEIGHT + chestRows * SLOT_ROW
        lowestSlotY != null -> lowestSlotY + BELOW_LAST_SLOT
        else -> 0
    }

    fun tab(index: Int, frame: Frame): Tab? {
        if (index !in 0 until MAX_BUTTONS) return null
        val tab = preferredTab(index, frame)
        return tab.takeIf { it.y >= 0 && it.y + TAB_SIZE <= frame.screenHeight }
    }

    fun placeTabs(entries: List<Entry?>, frame: Frame, area: ContainerPanelBounds, occupied: List<ContainerPanelBounds>): List<Pair<Entry, ContainerPanelBounds>> {
        val taken = occupied.toMutableList()
        return entries.mapIndexedNotNull { index, entry ->
            if (entry == null) return@mapIndexedNotNull null
            val tab = preferredTab(index, frame)
            val bounds = placeUnoccupiedPanel(ContainerPanelBounds(tab.x, tab.y, tab.size, tab.size), area, taken) ?: return@mapIndexedNotNull null
            taken += bounds
            entry to bounds
        }
    }

    private fun preferredTab(index: Int, frame: Frame): Tab {
        val column = index % PER_ROW
        val rowWidth = PER_ROW * TAB_PITCH - (TAB_PITCH - TAB_SIZE)
        val x = frame.left + (frame.width - rowWidth) / 2 + column * TAB_PITCH
        val y = if (index < PER_ROW) frame.top - TAB_SIZE - TAB_GAP else frame.top + frame.height + TAB_GAP
        return Tab(x, y, TAB_SIZE)
    }
}
