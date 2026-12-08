package dev.gsm.features.farming

import dev.gsm.core.net.ApiResult
import dev.gsm.core.net.GsmApi
import dev.gsm.core.net.HypixelApi
import dev.gsm.features.farming.FarmingWeightLogic.Lookup
import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatDecimal
import dev.gsm.util.nowMs
import net.minecraft.client.player.LocalPlayer
import java.util.EnumMap

internal class FarmingWeightTracker {
    private data class Request(val name: String, val uuid: String, val profile: String?)

    private sealed interface Load {
        val request: Request
        val at: Long

        data class Loading(override val request: Request, override val at: Long) : Load
        data class Ready(override val request: Request, override val at: Long, val weight: FarmingWeightLogic.Weight) : Load
        data class Failed(override val request: Request, override val at: Long, val reason: String) : Load
    }

    private val speeds = FarmingStatsLogic.CropSpeeds()
    private val sessionGains = EnumMap<Crop, Long>(Crop::class.java)
    private var load: Load? = null

    fun observeTool(player: LocalPlayer, tool: HeldFarmingTool, now: Long) {
        val gain = speeds.observe(tool, now)
        tool.crop?.takeIf { gain > 0 }?.let { sessionGains[it] = (sessionGains[it] ?: 0L) + gain }
        requestIfDue(GsmApi.api, Request(player.gameProfile.name(), player.uuid.toString().replace("-", ""), GardenProfileStore.profileName))
    }

    fun refresh() {
        load = null
    }

    fun clear() {
        speeds.reset()
        sessionGains.clear()
        load = null
    }

    fun lines(heldCrop: Crop?): List<HudLine> {
        val weight = when (val state = load) {
            null, is Load.Loading -> return listOf(weightLine("loading", HudText.WARN))
            is Load.Failed -> return listOf(weightLine(state.reason, HudText.BAD))
            is Load.Ready -> state.weight
        }
        val session = sessionGains.entries.sumOf { (crop, amount) -> amount / FarmingWeightLogic.factor(crop) }
        return buildList {
            add(weightLine(formatDecimal(weight.total + session, 2, 2), WEIGHT_COLOR))
            heldCrop?.let { crop ->
                val held = (weight.crops[crop] ?: 0.0) + (sessionGains[crop] ?: 0L) / FarmingWeightLogic.factor(crop)
                add(cropLine(crop.displayName, formatDecimal(held, 2, 2)))
            }
            add(bonusLine(formatDecimal(weight.bonus.total, 2, 2)))
            if (session > 0) add(sessionLine(formatDecimal(session, 2, 2)))
        }
    }

    fun previewLines(): List<HudLine> = listOf(
        weightLine("12,345.67", WEIGHT_COLOR),
        cropLine("Wheat", "1,234.56"),
        bonusLine("410.25"),
        sessionLine("3.42"),
    )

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
        val pvClient = GsmApi.pvClient
        api.fetch({ FarmingWeightLogic.fetch(this, pvClient, request.name, request.uuid, request.profile) }) { result ->
            if (load !== pending) return@fetch
            load = when (result) {
                is ApiResult.Ok -> when (val lookup = result.value) {
                    is Lookup.Found -> {
                        sessionGains.clear()
                        Load.Ready(request, nowMs(), FarmingWeightLogic.weight(lookup.profile))
                    }
                    Lookup.ProfileMissing -> Load.Failed(request, nowMs(), "profile not found")
                    Lookup.CollectionsHidden -> Load.Failed(request, nowMs(), "collections api is off")
                }
                ApiResult.NoKey -> Load.Failed(request, nowMs(), "weight unavailable")
                is ApiResult.Failed -> Load.Failed(request, nowMs(), result.reason)
            }
        }
    }

    private fun weightLine(value: String, color: Int): HudLine = HudText.line("Farming Weight", value, color)

    private fun cropLine(crop: String, weight: String): HudLine = HudText.line("$crop Weight", weight)

    private fun bonusLine(value: String): HudLine = HudText.line("Bonus Weight", value, HudText.AQUA)

    private fun sessionLine(gain: String): HudLine = HudText.line("Session Weight", "+$gain", HudText.GOOD)

    private companion object {
        const val WEIGHT_COLOR = HudText.GREEN
        const val REFRESH_MS = 10 * 60_000L
        const val RETRY_MS = 60_000L
    }
}
