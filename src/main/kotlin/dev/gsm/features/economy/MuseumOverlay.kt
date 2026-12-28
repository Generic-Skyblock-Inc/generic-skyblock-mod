package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.net.ApiResult
import dev.gsm.core.net.GsmApi
import dev.gsm.core.net.HypixelApi
import dev.gsm.core.net.then
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.inventory.StorageOverlay
import dev.gsm.features.inventory.StorageProfileSelector
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.util.chestSlots
import dev.gsm.util.containerBounds
import dev.gsm.util.highlightSlot
import dev.gsm.util.occupiedOverlayBounds
import dev.gsm.util.reserveOverlayBounds
import dev.gsm.util.formatCoins
import dev.gsm.util.nowMs
import kotlinx.coroutines.Job
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import kotlin.math.floor
import kotlin.math.sign

@GsmFeature
internal object MuseumOverlay : Feature(
    "museum_overlay", "Museum Overlay", "lists undonated items you carry and the cheapest missing ones", Category.ECONOMY,
    islands = setOf(SkyBlockIsland.HUB), defaultEnabled = true,
) {
    private const val PANEL_BORDER = 0xFFB08A3E.toInt()
    private const val PANEL_PADDING = 4
    private const val MAX_PANEL_WIDTH = 220
    private const val FAILED_RETRY_MS = 60_000L

    private val cheapestCount = slider("cheapest_count", "Cheapest Missing Items Shown", 5.0, 1.0..15.0)
    private val donatedTooltip = toggle("donated_tooltip", "Museum Status in Tooltips", true)
        .describedAs("after opening your museum once")
    private val armorPieceHighlight = toggle("armor_piece_highlight", "Highlight Armor Set Pieces", true)
        .describedAs("marks donated and missing slots inside museum menus")

    private data class Request(val uuid: String, val profile: String?)

    private data class MuseumData(val catalog: MuseumCatalog, val donations: MuseumDonations, val syncedFromApi: Boolean)

    private sealed interface Load {
        val request: Request
        val at: Long

        data class Loading(override val request: Request, override val at: Long) : Load
        data class Ready(override val request: Request, override val at: Long, val data: MuseumData) : Load
        data class Failed(override val request: Request, override val at: Long, val reason: String) : Load
    }

    private data class Inputs(val load: Load?, val owned: Set<String>, val donated: Set<String>, val prices: Long, val limit: Int)

    private val profiles = StorageProfileSelector()
    private val store by lazy { MuseumDonationStore(GsmPaths.default.economyDir.resolve("museum.json")) }
    private var profile: String? = null
    private var lastUuid: String? = null
    private var cachedCatalog: MuseumCatalog? = null
    private var load: Load? = null
    private var loadJob: Job? = null
    private var currentScreen: AbstractContainerScreen<*>? = null
    private var inputs: Inputs? = null
    private data class Row(val name: Component, val price: String = "")

    private var lines: List<Row> = emptyList()
    private var preferredWidth = 0
    private var offset = 0
    private var shown: MuseumOverlayLogic.Panel? = null

    init {
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is AbstractContainerScreen<*> || !MuseumOverlayLogic.isMuseumMenu(screen.title.string)) return@register
            ScreenMouseEvents.allowMouseScroll(screen).register { _, x, y, _, dy ->
                val panel = shown ?: return@register true
                if (!enabled || screen !== currentScreen || !panel.scrollable) return@register true
                if (!panel.bounds.contains(floor(x).toInt(), floor(y).toInt())) return@register true
                offset = (offset - sign(dy).toInt()).coerceIn(0, lines.size - panel.count)
                false
            }
        }
        GsmMod.events.subscribe<ChatMessageEvent> { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let(::changeProfile)
        }
        GsmMod.events.subscribe<TabListUpdateEvent> { event ->
            if (GsmMod.skyBlock.inSkyBlock) profiles.tab(event.lines)?.let(::changeProfile)
        }
        GsmMod.events.subscribe<TooltipEvent>(enabledCheck = { enabled && donatedTooltip.value }) { event ->
            donationLine(event.stack)?.let(event.lines::add)
        }
        listen<ClientTickEvent>(GsmMod.events) { event -> update(event.client) }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            if (event.screen === currentScreen) {
                if (armorPieceHighlight.value) highlightArmorSlots(event)
                if (lines.isNotEmpty()) draw(event)
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            profiles.worldChanged()
            clearScreen()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            profiles.worldChanged()
            profile = null
            clearLoad()
            clearScreen()
        }
    }

    override fun onDisable() {
        clearLoad()
        clearScreen()
    }

    private fun changeProfile(name: String) {
        if (profile == name) return
        profile = name
        clearLoad()
    }

    private fun update(client: Minecraft) {
        val screen = client.gui.screen() as? AbstractContainerScreen<*>
        val player = client.player
        if (screen == null || player == null || !MuseumOverlayLogic.isMuseumMenu(screen.title.string)) {
            clearScreen()
            return
        }
        if (currentScreen !== screen) clearScreen()
        currentScreen = screen
        val uuid = player.uuid.toString().replace("-", "")
        lastUuid = uuid
        val api = GsmApi.api
        val request = Request(uuid, profile)
        requestIfDue(api, request)
        val catalog = (load as? Load.Ready)?.data?.catalog ?: cachedCatalog
        if (catalog != null && MuseumMenuScanner.isCategoryMenu(screen.title.string)) {
            scanCategoryMenu(screen, catalog, uuid, profile)
        }
        val donated = currentDonations(uuid, profile)
        val owned = buildSet {
            for (slot in screen.menu.slots) {
                if (slot.container is Inventory && slot.hasItem()) {
                    SkyBlockItemUtil.metadata(slot.item).id?.let(::add)
                }
            }
            for (stack in StorageOverlay.cachedItems()) {
                if (!stack.isEmpty) SkyBlockItemUtil.metadata(stack).id?.let(::add)
            }
        }
        val next = Inputs(load, owned, donated, GsmMod.prices.snapshotVersion, cheapestCount.value.toInt())
        if (next == inputs) return
        inputs = next
        lines = render(next)
        val font = client.font
        val widest = lines.maxOf { font.width(it.name) + if (it.price.isEmpty()) 0 else 4 + font.width(it.price) }
        preferredWidth = minOf(MAX_PANEL_WIDTH, widest + 2 * PANEL_PADDING + 1)
        shown = null
    }

    private fun scanCategoryMenu(
        screen: AbstractContainerScreen<*>,
        catalog: MuseumCatalog,
        uuid: String,
        profileName: String?,
    ) {
        val slots = screen.menu.slots
        val containerSize = slots.count { it.container !is Inventory }
        val discovered = linkedSetOf<String>()
        for (slot in slots) {
            if (slot.container is Inventory || !slot.hasItem()) continue
            if (!MuseumMenuScanner.isInnerSlot(slot.index, containerSize)) continue
            val stack = slot.item
            val metadata = SkyBlockItemUtil.metadata(stack)
            val entries = MuseumMenuScanner.donatedEntriesFromSlot(
                catalog = catalog,
                itemId = metadata.id,
                displayName = stack.hoverName.string,
                lore = metadata.lore,
                isGrayDye = stack.`is`(Items.DYE.gray()),
            )
            discovered.addAll(entries)
        }
        if (discovered.isNotEmpty()) store.merge(uuid, profileName, discovered)
    }

    private fun currentDonations(uuid: String, profileName: String?): Set<String> {
        val fromLoad = ((load as? Load.Ready)?.data?.donations as? MuseumDonations.Known)?.ids.orEmpty()
        val stored = store.get(uuid, profileName)
        return if (fromLoad.isEmpty()) stored else stored + fromLoad
    }

    private fun requestIfDue(api: HypixelApi, request: Request) {
        val current = load
        val now = nowMs()
        val due = when {
            current == null || current.request != request -> true
            current is Load.Loading -> false
            current is Load.Ready -> false
            else -> now - current.at > FAILED_RETRY_MS
        }
        if (!due) return
        val loading = Load.Loading(request, now)
        loadJob?.cancel()
        load = loading
        loadJob = api.fetch({ fetchMuseum(request) }) { result ->
            if (load !== loading) return@fetch
            loadJob = null
            load = when (result) {
                is ApiResult.Ok -> {
                    cachedCatalog = result.value.catalog
                    Load.Ready(request, nowMs(), result.value)
                }
                ApiResult.NoKey -> null
                is ApiResult.Failed -> Load.Failed(request, nowMs(), result.reason)
            }
        }
        if (loadJob == null) load = Load.Failed(request, now, "museum request unavailable")
    }

    private suspend fun HypixelApi.fetchMuseum(request: Request): ApiResult<MuseumData> =
        publicSkyBlockItems().then { items ->
            val catalog = MuseumParser.catalog(items)
            if (catalog.entries.isEmpty()) return@then ApiResult.Failed("no museum items in Hypixel resources")
            val local = store.get(request.uuid, request.profile)
            ApiResult.Ok(MuseumData(catalog, MuseumDonations.Known(local), syncedFromApi = false))
        }

    private fun render(inputs: Inputs): List<Row> {
        val header = Row(Component.literal("Museum").withStyle(ChatFormatting.GOLD))
        val data = when (val state = inputs.load) {
            null, is Load.Loading -> return listOf(header, gray("loading catalog"))
            is Load.Failed -> return listOf(header, Row(Component.literal(state.reason).withStyle(ChatFormatting.RED)))
            is Load.Ready -> state.data
        }
        if (data.donations is MuseumDonations.Hidden && inputs.donated.isEmpty()) {
            return listOf(header, gray("museum api is off, browse pages to sync"))
        }
        val donated = inputs.donated
        val prices = GsmMod.prices.currentSnapshot()
        val summary = MuseumOverlayLogic.summarize(data.catalog, donated, inputs.owned, prices::unitPrice, inputs.limit)
        return buildList {
            add(Row(header.name.copy().append(Component.literal(" ${summary.missing} missing").withStyle(ChatFormatting.GRAY))))
            if (!data.syncedFromApi && donated.isEmpty()) add(gray("browse museum pages to sync"))
            if (summary.owned.isNotEmpty()) {
                add(Row(Component.literal("Undonated items owned").withStyle(ChatFormatting.GREEN)))
                summary.owned.forEach { add(pickLine(it)) }
            }
            if (summary.cheapest.isNotEmpty()) {
                add(Row(Component.literal("Cheapest missing").withStyle(ChatFormatting.YELLOW)))
                summary.cheapest.forEach { add(pickLine(it)) }
            }
            if (summary.remaining.isNotEmpty()) {
                add(Row(Component.literal("Other missing items").withStyle(ChatFormatting.YELLOW)))
                summary.remaining.forEach { add(pickLine(it)) }
            }
        }
    }

    private fun pickLine(pick: MuseumOverlayLogic.Pick): Row =
        Row(HudItems.component(pick.entry.name, pick.entry.id), pick.price?.let(::formatCoins) ?: "")

    private fun donationLine(stack: ItemStack): Component? {
        if (!GsmMod.skyBlock.inSkyBlock) return null
        val catalog = (load as? Load.Ready)?.data?.catalog ?: cachedCatalog ?: return null
        val uuid = lastUuid ?: Minecraft.getInstance().player?.uuid?.toString()?.replace("-", "") ?: return null
        val donated = currentDonations(uuid, profile)
        if (donated.isEmpty() && (load as? Load.Ready)?.data?.syncedFromApi != true) return null
        val id = SkyBlockItemUtil.metadata(stack).id ?: return null
        return when (MuseumOverlayLogic.donationStatus(catalog, donated, id)) {
            true -> Component.literal("Museum: donated").withStyle(ChatFormatting.GREEN)
            false -> Component.literal("Museum: not donated").withStyle(ChatFormatting.RED)
            null -> null
        }
    }

    private fun clearLoad() {
        loadJob?.cancel()
        loadJob = null
        load = null
    }

    private fun gray(text: String) = Row(Component.literal(text).withStyle(ChatFormatting.GRAY))

    private fun draw(event: ContainerRenderEvent) {
        val font = Minecraft.getInstance().font
        val screen = event.screen
        val graphics = event.graphics
        val rowHeight = font.lineHeight + 2
        val panel = MuseumOverlayLogic.panel(containerBounds(screen), screen.width, screen.height, preferredWidth, rowHeight,
            lines.size, offset, occupiedOverlayBounds(screen))
        shown = panel
        if (panel == null) return
        offset = panel.first
        val bounds = panel.bounds
        reserveOverlayBounds(screen, bounds)
        val (x, y, width, height) = bounds
        RoundedBoxes.outlined(graphics, x, y, x + width, y + height, 0xE6171C20.toInt(), PANEL_BORDER)
        val right = x + width - PANEL_PADDING
        for (i in 0 until panel.count) {
            val row = lines[panel.first + i]
            val top = y + PANEL_PADDING + i * rowHeight
            val priceWidth = font.width(row.price)
            val nameWidth = MuseumOverlayLogic.nameWidth(bounds.textWidth, priceWidth)
            val label = font.plainSubstrByWidth(row.name.string, nameWidth)
            graphics.text(font, label, x + PANEL_PADDING, top, row.name.style.color?.value?.or(0xFF000000.toInt()) ?: -1, false)
            val price = font.plainSubstrByWidth(row.price, bounds.textWidth)
            graphics.text(font, price, right - font.width(price), top, 0xFFFFAA00.toInt(), false)
            if (label != row.name.string && event.mouseX in x until right && event.mouseY in top until top + rowHeight) {
                graphics.setTooltipForNextFrame(font, row.name, event.mouseX, event.mouseY)
            }
        }
        if (panel.scrollable) {
            val range = "${offset + 1}-${offset + panel.count}/${lines.size}"
            val hint = if (font.width("Scroll $range") <= bounds.textWidth) "Scroll $range" else range
            graphics.text(font, font.plainSubstrByWidth(hint, bounds.textWidth), x + PANEL_PADDING, y + height - PANEL_PADDING - rowHeight, 0xFFBBBBBB.toInt(), false)
        }
    }

    private fun highlightArmorSlots(event: ContainerRenderEvent) {
        if (!MuseumMenuScanner.isCategoryMenu(event.screen.title.string)) return
        val catalog = (load as? Load.Ready)?.data?.catalog ?: cachedCatalog ?: return
        val uuid = lastUuid ?: return
        val donated = currentDonations(uuid, profile)
        val slots = event.screen.chestSlots()
        val containerSize = slots.size
        for (slot in slots) {
            if (!slot.hasItem() || !MuseumMenuScanner.isInnerSlot(slot.index, containerSize)) continue
            val stack = slot.item
            if (stack.`is`(Items.DYE.gray())) {
                event.highlightSlot(slot, HudText.RED, fillAlpha = 0x38)
                continue
            }
            val meta = SkyBlockItemUtil.metadata(stack)
            val status = meta.id?.let { MuseumOverlayLogic.donationStatus(catalog, donated, it) }
                ?: catalog.entriesForName(stack.hoverName.string).takeIf { it.isNotEmpty() }?.any { catalog.isDonated(it, donated) }
                ?: continue
            event.highlightSlot(slot, if (status) HudText.GREEN else HudText.RED, fillAlpha = 0x38)
        }
    }

    private fun clearScreen() {
        offset = 0
        shown = null
        currentScreen = null
        inputs = null
        lines = emptyList()
    }
}
