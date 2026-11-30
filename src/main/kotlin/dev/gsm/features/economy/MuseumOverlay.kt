package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.net.ApiResult
import dev.gsm.core.net.HypixelApi
import dev.gsm.core.net.HypixelKey
import dev.gsm.core.net.then
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.general.HypixelApiSettings
import dev.gsm.features.overlay.StorageProfileSelector
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.drawOverlayPanel
import dev.gsm.util.formatCoins
import dev.gsm.util.nowMs
import kotlinx.coroutines.Job
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.ItemStack

internal object MuseumOverlay : Feature(
    "museum_overlay", "Museum Overlay", "lists undonated items you carry and the cheapest missing ones", Category.ECONOMY,
    islands = setOf(SkyBlockIsland.HUB),
) {
    private const val PANEL_BORDER = 0xFFB08A3E.toInt()
    private const val PANEL_GAP = 4
    private const val PANEL_PADDING = 9
    private const val MAX_PANEL_WIDTH = 220
    private const val MAX_OWNED_LINES = 10
    private const val FAILED_RETRY_MS = 60_000L

    private val cheapestCount = slider("cheapest_count", "cheapest missing items shown", 5.0, 1.0..15.0)
    private val donatedTooltip = toggle("donated_tooltip", "museum status in tooltips", true)
        .describedAs("after opening your museum once")

    private data class Request(val uuid: String, val profile: String?)

    private data class MuseumData(val catalog: MuseumCatalog, val donations: MuseumDonations)

    private sealed interface Load {
        val request: Request
        val at: Long

        data class Loading(override val request: Request, override val at: Long) : Load
        data class Ready(override val request: Request, override val at: Long, val data: MuseumData) : Load
        data class Failed(override val request: Request, override val at: Long, val reason: String) : Load
    }

    private data class Inputs(val load: Load?, val owned: Set<String>, val prices: Long, val limit: Int, val keyIssue: String?)

    private val profiles = StorageProfileSelector()
    private var profile: String? = null
    private var load: Load? = null
    private var observedKey: HypixelKey.State? = null
    private var loadJob: Job? = null
    private var currentScreen: AbstractContainerScreen<*>? = null
    private var inputs: Inputs? = null
    private var lines: List<Component> = emptyList()

    init {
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
            if (event.screen === currentScreen && lines.isNotEmpty()) draw(event)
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
        currentScreen = screen
        val api = HypixelApiSettings.api
        val key = api.keyState()
        if (observedKey != key) {
            clearLoad()
            observedKey = key
        }
        val keyIssue = when (key) {
            HypixelKey.State.Missing -> HypixelApiSettings.MISSING_KEY_HINT
            HypixelKey.State.Malformed -> "invalid api key"
            is HypixelKey.State.Present -> null
        }
        if (keyIssue == null) requestIfDue(api, Request(player.uuid.toString().replace("-", ""), profile))
        val owned = screen.menu.slots.asSequence()
            .filter { it.container is Inventory && it.hasItem() }
            .mapNotNull { SkyBlockItemUtil.metadata(it.item).id }
            .toSet()
        val next = Inputs(load, owned, GsmMod.prices.snapshotVersion, cheapestCount.value.toInt(), keyIssue)
        if (next == inputs) return
        inputs = next
        lines = render(next)
    }

    private fun requestIfDue(api: HypixelApi, request: Request) {
        val current = load
        val now = nowMs()
        val due = when {
            current == null || current.request != request -> true
            current is Load.Loading -> false
            current is Load.Ready -> now - current.at > HypixelApi.PROFILE_TTL_MS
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
                is ApiResult.Ok -> Load.Ready(request, nowMs(), result.value)
                ApiResult.NoKey -> null
                is ApiResult.Failed -> Load.Failed(request, nowMs(), result.reason)
            }
        }
        if (loadJob == null) load = Load.Failed(request, now, "museum request unavailable")
    }

    private suspend fun HypixelApi.fetchMuseum(request: Request): ApiResult<MuseumData> =
        skyBlockItems().then { items ->
            val catalog = MuseumParser.catalog(items)
            if (catalog.entries.isEmpty()) return@then ApiResult.Failed("no museum items in Hypixel resources")
            profiles(request.uuid).then { profileList ->
                val profileId = MuseumParser.profileId(profileList, request.profile)
                    ?: return@then ApiResult.Failed("profile ${request.profile ?: "?"} not found")
                museum(profileId).then { museum ->
                    ApiResult.Ok(MuseumData(catalog, MuseumParser.donations(museum, request.uuid, catalog)))
                }
            }
        }

    private fun render(inputs: Inputs): List<Component> {
        val header = Component.literal("museum").withStyle(ChatFormatting.GOLD)
        inputs.keyIssue?.let { return listOf(header, gray(it)) }
        val data = when (val state = inputs.load) {
            null, is Load.Loading -> return listOf(header, gray("loading donations"))
            is Load.Failed -> return listOf(header, Component.literal(state.reason).withStyle(ChatFormatting.RED))
            is Load.Ready -> state.data
        }
        val donated = when (val donations = data.donations) {
            MuseumDonations.Hidden -> return listOf(header, gray("museum API is off for this profile"))
            is MuseumDonations.Known -> donations.ids
        }
        val prices = GsmMod.prices.currentSnapshot()
        val summary = MuseumOverlayLogic.summarize(data.catalog, donated, inputs.owned, prices::unitPrice, inputs.limit)
        return buildList {
            add(header.copy().append(Component.literal(" ${summary.missing} missing").withStyle(ChatFormatting.DARK_GRAY)))
            if (summary.owned.isNotEmpty()) {
                add(Component.literal("undonated items in inventory").withStyle(ChatFormatting.GREEN))
                summary.owned.take(MAX_OWNED_LINES).forEach { add(pickLine(it)) }
                if (summary.owned.size > MAX_OWNED_LINES) add(gray("+${summary.owned.size - MAX_OWNED_LINES} more"))
            }
            if (summary.cheapest.isNotEmpty()) {
                add(Component.literal("cheapest missing").withStyle(ChatFormatting.YELLOW))
                summary.cheapest.forEach { add(pickLine(it)) }
            }
        }
    }

    private fun pickLine(pick: MuseumOverlayLogic.Pick): Component {
        val line = Component.literal(" ${pick.entry.name}").withStyle(ChatFormatting.WHITE)
        val price = pick.price ?: return line
        return line.append(Component.literal(" ${formatCoins(price)}").withStyle(ChatFormatting.GOLD))
    }

    private fun donationLine(stack: ItemStack): Component? {
        if (!GsmMod.skyBlock.inSkyBlock) return null
        val api = HypixelApiSettings.api
        if (observedKey != api.keyState()) {
            clearLoad()
            return null
        }
        val data = (load as? Load.Ready)?.data ?: return null
        val donated = (data.donations as? MuseumDonations.Known)?.ids ?: return null
        val id = SkyBlockItemUtil.metadata(stack).id ?: return null
        return when (MuseumOverlayLogic.donationStatus(data.catalog, donated, id)) {
            true -> Component.literal("museum: donated").withStyle(ChatFormatting.GREEN)
            false -> Component.literal("museum: not donated").withStyle(ChatFormatting.RED)
            null -> null
        }
    }

    private fun clearLoad() {
        loadJob?.cancel()
        loadJob = null
        observedKey = null
        load = null
    }

    private fun gray(text: String): Component = Component.literal(text).withStyle(ChatFormatting.GRAY)

    private fun draw(event: ContainerRenderEvent) {
        val font = Minecraft.getInstance().font
        val bounds = event.screen as AbstractContainerScreenAccess
        val width = minOf(MAX_PANEL_WIDTH, lines.maxOf(font::width) + PANEL_PADDING)
        val x = bounds.`gsm$getLeftPos`() + bounds.`gsm$getImageWidth`() + PANEL_GAP
        drawOverlayPanel(event.graphics, x, bounds.`gsm$getTopPos`(), width, lines, PANEL_BORDER, 0xE6)
    }

    private fun clearScreen() {
        currentScreen = null
        inputs = null
        lines = emptyList()
    }
}
