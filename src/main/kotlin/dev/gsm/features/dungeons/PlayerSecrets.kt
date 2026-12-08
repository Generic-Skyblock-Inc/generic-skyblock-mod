package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.net.ApiResult
import dev.gsm.core.net.GsmApi
import dev.gsm.core.net.HypixelApi
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.run.SummaryLine
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import kotlinx.coroutines.delay

@GsmFeature
internal object PlayerSecrets : Feature(
    "player_secrets", "Player Secrets Tracker", "secrets each teammate found this run",
    Category.DUNGEONS, islands = setOf(SkyBlockIsland.CATACOMBS),
) {
    private const val BASELINE_TTL_MS = 300_000L
    private const val END_FLUSH_DELAY_MS = 1_500L

    private val display = hud(
        "hud", "Player Secrets", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT),
        listOf("Steve 12", "Alex 9", "Notch 4"),
    )
    private val partyChat = toggle("party_chat", "Send Summary in Party Chat")

    private var run: SecretRun? = null
    private var lastEndCounts: Map<String, SecretCount> = emptyMap()
    private var lastEndAtMs: Long = Long.MIN_VALUE

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            when {
                PlayerSecretsLogic.isRunStart(event.plain) -> startRun()
                PlayerSecretsLogic.isRunEnd(event.plain) -> endRun()
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            run = run?.takeIf { it.keptOnWorldChange }
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, display, title = "Secrets", preview = ::previewLines, lines = ::hudLines)
    }

    override fun onDisable() = clear()

    internal val countingSecrets: Boolean get() = run?.phase == SecretPhase.Counting

    private fun startRun() {
        val names = PlayerSecretsLogic.roster(DungeonState.teammates.keys)
        if (names.isEmpty()) return
        val tracked = SecretRun(names)
        run = tracked
        val reusable = if (lastEndAtMs != Long.MIN_VALUE && nowMs() - lastEndAtMs <= BASELINE_TTL_MS) lastEndCounts else emptyMap()
        if (names.all { reusable[it]?.total != null }) {
            val startMap = names.associateWith { reusable.getValue(it) }
            if (tracked.startCounted(startMap)) countEnd(GsmApi.api, tracked)
            return
        }
        val api = GsmApi.api
        val pvClient = GsmApi.pvClient
        api.fetch({ PlayerSecretsLogic.counts(pvClient, names, cached = reusable) }) { result ->
            if (run !== tracked) return@fetch
            when (result) {
                is ApiResult.Ok -> if (tracked.startCounted(result.value)) countEnd(api, tracked)
                ApiResult.NoKey -> fail(tracked, "secrets unavailable")
                is ApiResult.Failed -> fail(tracked, result.reason)
            }
        }
    }

    private fun endRun() {
        val tracked = run ?: return
        if (tracked.end()) countEnd(GsmApi.api, tracked)
    }

    private fun countEnd(api: HypixelApi, tracked: SecretRun) {
        val pvClient = GsmApi.pvClient
        api.fetch({
            delay(END_FLUSH_DELAY_MS)
            PlayerSecretsLogic.counts(pvClient, tracked.names)
        }) { result ->
            if (run !== tracked) return@fetch
            when (result) {
                is ApiResult.Ok -> {
                    lastEndCounts = result.value
                    lastEndAtMs = nowMs()
                    val results = tracked.endCounted(result.value)
                    val summary = PlayerSecretsLogic.chatLine(results)
                    RunSummary.secretsCounted(SummaryLine(summary, results.map { it.name }))
                    if (partyChat.value) ClientFeedback.sendPartyChat(summary)
                }
                ApiResult.NoKey -> fail(tracked, "secrets unavailable")
                is ApiResult.Failed -> fail(tracked, result.reason)
            }
        }
    }

    private fun fail(tracked: SecretRun, reason: String) {
        tracked.fail(reason)
        RunSummary.secretsCounted(null)
    }

    private fun hudLines(): List<HudLine> {
        val tracked = run ?: return emptyList()
        return when (val phase = tracked.phase) {
            SecretPhase.Tracking -> listOf(HudText.text("tracking ${tracked.names.size} players", HudText.AQUA))
            SecretPhase.Counting -> listOf(HudText.text("counting secrets...", HudText.WARN))
            is SecretPhase.Done -> phase.results.map(::resultLine)
            is SecretPhase.Failed -> listOf(HudText.text(phase.reason, HudText.BAD))
        }
    }

    private fun previewLines(): List<HudLine> =
        listOf(SecretResult("Steve", 12), SecretResult("Alex", 9), SecretResult("Notch", 4)).map(::resultLine)

    private fun resultLine(result: SecretResult): HudLine {
        val found = result.found
        val count = when {
            found == null -> HudSpan("?", HudText.MUTED)
            found > 0 -> HudSpan(found.toString(), HudText.GOOD)
            else -> HudSpan(found.toString(), HudText.BAD)
        }
        return HudLine(listOf(HudSpan("${result.name} ", HudText.VALUE), count))
    }

    private fun clear() {
        run = null
        lastEndCounts = emptyMap()
        lastEndAtMs = Long.MIN_VALUE
    }
}
