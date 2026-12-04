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
import dev.gsm.core.net.ApiFailure
import dev.gsm.core.net.ApiResult
import dev.gsm.core.net.HypixelApi
import dev.gsm.core.net.HypixelKey
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.general.HypixelApiSettings
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback

@GsmFeature
internal object PlayerSecrets : Feature(
    "player_secrets_tracker", "Player Secrets Tracker", "secrets each teammate found this run",
    Category.DUNGEONS, islands = setOf(SkyBlockIsland.CATACOMBS),
) {
    private const val KEY_REJECTED_MESSAGE = "hypixel rejected your api key, set a new one in gsm settings"

    private val display = hud(
        "hud", "Player Secrets", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT),
        listOf("Steve 12", "Alex 9", "Notch 4"),
    )
    private val sendChat = toggle("send_chat", "Chat Summary at Run End", true)
    private val partyChat = toggle("party_chat", "Send Summary in Party Chat")

    private var run: SecretRun? = null
    private var keyHint: String? = null
    private var notifiedRejectedKey: String? = null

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
            keyHint = null
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, display, title = "Secrets", preview = ::previewLines, lines = ::hudLines)
    }

    override fun onDisable() = clear()

    private fun startRun() {
        val api = HypixelApiSettings.api
        if (api.keyState() == HypixelKey.State.Missing) {
            keyHint = HypixelApiSettings.MISSING_KEY_HINT
            run = null
            return
        }
        keyHint = null
        val names = PlayerSecretsLogic.roster(DungeonState.teammates.keys)
        if (names.isEmpty()) return
        val tracked = SecretRun(names)
        run = tracked
        api.fetch({ PlayerSecretsLogic.counts(this, names, maxAgeMs = 0) }) { result ->
            if (run !== tracked) return@fetch
            when (result) {
                is ApiResult.Ok -> if (tracked.startCounted(result.value)) countEnd(api, tracked)
                ApiResult.NoKey -> keyHint = HypixelApiSettings.MISSING_KEY_HINT
                is ApiResult.Failed -> fail(api, tracked, result)
            }
        }
    }

    private fun endRun() {
        val tracked = run ?: return
        if (tracked.end()) countEnd(HypixelApiSettings.api, tracked)
    }

    private fun countEnd(api: HypixelApi, tracked: SecretRun) {
        api.fetch({ PlayerSecretsLogic.counts(this, tracked.names, maxAgeMs = 0) }) { result ->
            if (run !== tracked) return@fetch
            when (result) {
                is ApiResult.Ok -> {
                    val results = tracked.endCounted(result.value)
                    val summary = PlayerSecretsLogic.chatLine(results)
                    if (sendChat.value) ClientFeedback.sendClientMessage(summary, results.map { it.name })
                    if (partyChat.value) ClientFeedback.sendPartyChat(summary)
                }
                ApiResult.NoKey -> tracked.fail(HypixelApiSettings.MISSING_KEY_HINT)
                is ApiResult.Failed -> fail(api, tracked, result)
            }
        }
    }

    private fun fail(api: HypixelApi, tracked: SecretRun, failure: ApiResult.Failed) {
        tracked.fail(failure.reason)
        if (failure.kind != ApiFailure.KEY_REJECTED) return
        val key = (api.keyState() as? HypixelKey.State.Present)?.value
        if (key == notifiedRejectedKey) return
        notifiedRejectedKey = key
        ClientFeedback.sendClientError(KEY_REJECTED_MESSAGE)
    }

    private fun hudLines(): List<HudLine> {
        keyHint?.let { return listOf(HudText.text(it, HudText.BAD)) }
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
        keyHint = null
    }
}
