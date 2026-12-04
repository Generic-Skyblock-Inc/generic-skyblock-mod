package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.net.ApiResult
import dev.gsm.core.net.HypixelApi
import dev.gsm.core.net.HypixelKey
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.farming.FarmingWeightLogic.Lookup
import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.features.general.HypixelApiSettings
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import java.text.NumberFormat
import java.util.EnumMap
import java.util.Locale

@GsmFeature
internal object FarmingWeight : Feature(
    "farming_weight", "Farming Weight", "farming weight from your collections", Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val display = hud("farming_weight", "Farming Weight", HudBounds(x = 8f, y = 182f), listOf(
        "farming weight: 12,345.67", "wheat: 1,234.56", "bonus: 410.25", "session: +3.42",
    ))

    private data class Request(val uuid: String, val profile: String?)

    private sealed interface Load {
        val request: Request
        val at: Long

        data class Loading(override val request: Request, override val at: Long) : Load
        data class Ready(override val request: Request, override val at: Long, val weight: FarmingWeightLogic.Weight) : Load
        data class Failed(override val request: Request, override val at: Long, val reason: String) : Load
    }

    private val decimals = NumberFormat.getNumberInstance(Locale.US).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    private val speeds = FarmingStatsLogic.CropSpeeds()
    private val sessionGains = EnumMap<Crop, Long>(Crop::class.java)
    private var heldCrop: Crop? = null
    private var load: Load? = null
    private var ticks = 0

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { GardenProfileStore.observeTab(it.lines) }
        listen<ChatMessageEvent>(GsmMod.events) { if (!it.actionbar) GardenProfileStore.observeChat(it.plain) }
        GsmMod.events.subscribe<WorldChangeEvent> {
            clear()
            GardenProfileStore.worldChanged()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        listen<ClientTickEvent>(GsmMod.events) { if (ticks++ % SCAN_TICKS == 0) tick(it.client) }
        action("refresh", "Refresh Weight") { load = null }
        HudManager.registerLineHud(this, display, preview = ::previewLines, lines = ::lines)
    }

    override fun onDisable() = clear()

    private fun tick(client: Minecraft) {
        val player = client.player ?: return
        val level = client.level ?: return
        val tool = FarmingTool.read(player.mainHandItem, level.overworldClockTime)
        heldCrop = tool.crop
        val gain = speeds.observe(tool, nowMs())
        tool.crop?.takeIf { gain > 0 }?.let { sessionGains[it] = (sessionGains[it] ?: 0L) + gain }
        val api = HypixelApiSettings.api
        if (api.keyState() !is HypixelKey.State.Present) return
        requestIfDue(api, Request(player.uuid.toString().replace("-", ""), GardenProfileStore.profileName))
    }

    private fun requestIfDue(api: HypixelApi, request: Request) {
        val current = load
        val now = nowMs()
        val due = when (current) {
            null -> true
            is Load.Loading -> false
            else -> current.request != request || now - current.at > if (current is Load.Ready) REFRESH_MS else RETRY_MS
        }
        if (!due) return
        val pending = Load.Loading(request, now)
        load = pending
        api.fetch({ profiles(request.uuid) }) { result ->
            if (load !== pending) return@fetch
            load = when (result) {
                is ApiResult.Ok -> when (val lookup = FarmingWeightLogic.lookup(result.value, request.uuid, request.profile)) {
                    is Lookup.Found -> {
                        sessionGains.clear()
                        Load.Ready(request, nowMs(), FarmingWeightLogic.weight(lookup.profile))
                    }
                    Lookup.ProfileMissing -> Load.Failed(request, nowMs(), "profile not found")
                    Lookup.CollectionsHidden -> Load.Failed(request, nowMs(), "collections api is off")
                }
                ApiResult.NoKey -> null
                is ApiResult.Failed -> Load.Failed(request, nowMs(), result.reason)
            }
        }
    }

    private fun lines(): List<HudLine> {
        if (HypixelApiSettings.api.keyState() !is HypixelKey.State.Present) {
            return listOf(HudText.text(HypixelApiSettings.MISSING_KEY_HINT, HudText.BAD))
        }
        val weight = when (val state = load) {
            null, is Load.Loading -> return listOf(weightLine("loading", HudText.WARN))
            is Load.Failed -> return listOf(weightLine(state.reason, HudText.BAD))
            is Load.Ready -> state.weight
        }
        val session = sessionGains.entries.sumOf { (crop, amount) -> amount / FarmingWeightLogic.factor(crop) }
        return buildList {
            add(weightLine(decimals.format(weight.total + session), WEIGHT_COLOR))
            heldCrop?.let { crop ->
                val held = (weight.crops[crop] ?: 0.0) + (sessionGains[crop] ?: 0L) / FarmingWeightLogic.factor(crop)
                add(HudText.line(crop.displayName.lowercase(), decimals.format(held)))
            }
            add(bonusLine(decimals.format(weight.bonus.total)))
            if (session > 0) add(sessionLine(decimals.format(session)))
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        weightLine("12,345.67", WEIGHT_COLOR),
        HudText.line("wheat", "1,234.56"),
        bonusLine("410.25"),
        sessionLine("3.42"),
    )

    private fun weightLine(value: String, color: Int): HudLine = HudText.line("farming weight", value, color)

    private fun bonusLine(value: String): HudLine = HudText.line("bonus", value, HudText.AQUA)

    private fun sessionLine(gain: String): HudLine = HudText.line("session", "+$gain", HudText.GOOD)

    private fun clear() {
        speeds.reset()
        sessionGains.clear()
        heldCrop = null
        load = null
        ticks = 0
    }

    private const val WEIGHT_COLOR = HudText.GREEN
    private const val SCAN_TICKS = 5
    private const val REFRESH_MS = 10 * 60_000L
    private const val RETRY_MS = 60_000L
}
