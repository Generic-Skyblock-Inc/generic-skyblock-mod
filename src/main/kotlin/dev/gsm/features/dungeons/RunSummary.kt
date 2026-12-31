package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.net.ApiResult
import dev.gsm.core.net.GsmApi
import dev.gsm.core.net.HypixelApi
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.run.RunSummaryBlock
import dev.gsm.features.dungeons.run.RunSummaryParser
import dev.gsm.features.dungeons.run.RunSummaryPart
import dev.gsm.features.dungeons.run.SummaryLine
import dev.gsm.features.dungeons.tracker.RunChat
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import kotlinx.coroutines.delay

@GsmFeature
internal object RunSummary : Feature(
    "run_summary", "Run Summary", "one chat block at the end of a run", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val parts = group("Summary") {
        multiSelect(
            "parts", "Included Parts", RunSummaryPart.entries.map(RunSummaryPart::label),
            setOf(RunSummaryPart.SCORE.label, RunSummaryPart.RUN_TIME.label, RunSummaryPart.PLAYER_SECRETS.label),
        ).describedAs("run time, phase times and room splits need their own feature on, secrets need tracking on")
    }
    private val hideHypixelSummary = group("Summary") { toggle("hide_hypixel_summary", "Hide Hypixel Summary") }
    private val trackSecrets = group("Player Secrets") { toggle("player_secrets", "Track Teammate Secrets") }
    private val showSecretsHud = group("Player Secrets") {
        toggle("show_secrets_hud", "Player Secrets HUD", true, visibleWhen = { trackSecrets.value })
    }
    private val secretsHud = group("Player Secrets") {
        hud(
            "secrets_hud", "Player Secrets", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT),
            listOf("Steve 12", "Alex 9", "Notch 4"), toggle = showSecretsHud, visibleWhen = { trackSecrets.value },
        )
    }
    private val secretsPartyChat = group("Player Secrets") {
        toggle("secrets_party_chat", "Send Secrets in Party Chat", visibleWhen = { trackSecrets.value })
    }

    private val parser = RunSummaryParser()
    private val block = RunSummaryBlock(MAX_WAIT_MS)
    private var run = -1
    private var summarized = false
    private var secretRun: SecretRun? = null
    private var lastEndCounts: Map<String, SecretCount> = emptyMap()
    private var lastEndAtMs: Long = Long.MIN_VALUE

    init {
        listen<ChatMessageEvent>(GsmMod.events, priority = AFTER_OTHER_FEATURES) { event ->
            if (!event.actionbar) onChat(event.plain)
        }
        listen<ChatReceiveCheck>(GsmMod.events) { check ->
            if (!check.message.actionbar && hideHypixelSummary.value && RunSummaryParser.isHypixelSummary(check.message.plain)) check.hide()
        }
        listen<ClientTickEvent>(GsmMod.events) {
            if (!trackSecrets.value && secretRun != null) clearSecrets()
            print(block.takeWhenReady(nowMs()))
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            print(block.take())
            parser.clear()
            secretRun = secretRun?.takeIf { it.keptOnWorldChange }
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            clear()
            clearSecrets()
        }
        HudManager.registerLineHud(this, secretsHud, title = "Secrets", preview = ::previewSecretLines, lines = ::secretLines)
    }

    override fun onDisable() {
        clear()
        clearSecrets()
    }

    internal fun includes(part: RunSummaryPart): Boolean = enabled && part.label in parts.value

    private val tracksSecrets: Boolean get() = enabled && trackSecrets.value

    private fun clear() {
        parser.clear()
        block.clear()
    }

    private fun onChat(line: String) {
        if (run != DungeonState.run) {
            run = DungeonState.run
            summarized = false
            clear()
        }
        if (tracksSecrets) {
            when {
                PlayerSecretsLogic.isRunStart(line) -> startSecrets()
                PlayerSecretsLogic.isRunEnd(line) -> endSecrets()
            }
        }
        if (!summarized && DungeonBossParser.completesRun(line)) openBlock()
        if (RunChat.parse(line) == RunChat.Line.ExtraStats && includes(RunSummaryPart.RUN_TIME)) {
            print(block.offer(RunSummaryPart.RUN_TIME, listOfNotNull(RunTimer.finishedRunLine()).map { SummaryLine(it) }))
        }
        val scoreLine = parser.observe(line) ?: return
        if (includes(RunSummaryPart.SCORE)) print(block.offer(RunSummaryPart.SCORE, listOf(SummaryLine(scoreLine))))
    }

    private fun openBlock() {
        summarized = true
        val awaited = buildSet {
            if (includes(RunSummaryPart.SCORE)) add(RunSummaryPart.SCORE)
            if (includes(RunSummaryPart.RUN_TIME)) add(RunSummaryPart.RUN_TIME)
            if (includes(RunSummaryPart.PLAYER_SECRETS) && tracksSecrets && secretRun?.phase == SecretPhase.Counting) {
                add(RunSummaryPart.PLAYER_SECRETS)
            }
        }
        block.open(nowMs(), awaited)
        offer(RunSummaryPart.PHASE_TIMES) { listOfNotNull(DungeonBoss.phaseTimesLine()) }
        offer(RunSummaryPart.ROOM_SPLITS, RoomInfo::roomSplitLines)
    }

    private fun offer(part: RunSummaryPart, lines: () -> List<String>) {
        if (includes(part)) block.offer(part, lines().map { SummaryLine(it) })
    }

    private fun print(lines: List<SummaryLine>) {
        lines.forEach { ClientFeedback.sendClientMessage(it.text, it.names) }
    }

    private fun secretsCounted(line: SummaryLine) {
        if (includes(RunSummaryPart.PLAYER_SECRETS)) print(block.offer(RunSummaryPart.PLAYER_SECRETS, listOf(line)))
    }

    private fun startSecrets() {
        val names = PlayerSecretsLogic.roster(DungeonState.teammates.keys)
        if (names.isEmpty()) return
        val tracked = SecretRun(names)
        secretRun = tracked
        val reusable = if (lastEndAtMs != Long.MIN_VALUE && nowMs() - lastEndAtMs <= BASELINE_TTL_MS) lastEndCounts else emptyMap()
        if (names.all { reusable[it]?.total != null }) {
            val startMap = names.associateWith { reusable.getValue(it) }
            if (tracked.startCounted(startMap)) countEnd(GsmApi.api, tracked)
            return
        }
        val api = GsmApi.api
        val pvClient = GsmApi.pvClient
        api.fetch({ PlayerSecretsLogic.counts(pvClient, names, cached = reusable) }) { result ->
            if (secretRun !== tracked || !tracksSecrets) return@fetch
            when (result) {
                is ApiResult.Ok -> if (tracked.startCounted(result.value)) countEnd(api, tracked)
                ApiResult.NoKey -> failSecrets(tracked, "secrets unavailable")
                is ApiResult.Failed -> failSecrets(tracked, result.reason)
            }
        }
    }

    private fun endSecrets() {
        val tracked = secretRun ?: return
        if (tracked.end()) countEnd(GsmApi.api, tracked)
    }

    private fun countEnd(api: HypixelApi, tracked: SecretRun) {
        val pvClient = GsmApi.pvClient
        api.fetch({
            delay(END_FLUSH_DELAY_MS)
            PlayerSecretsLogic.counts(pvClient, tracked.names)
        }) { result ->
            if (secretRun !== tracked || !tracksSecrets) return@fetch
            when (result) {
                is ApiResult.Ok -> {
                    lastEndCounts = result.value
                    lastEndAtMs = nowMs()
                    val results = tracked.endCounted(result.value)
                    val summary = PlayerSecretsLogic.chatLine(results)
                    secretsCounted(SummaryLine(summary, results.map { it.name }))
                    if (secretsPartyChat.value) ClientFeedback.sendPartyChat(summary)
                }
                ApiResult.NoKey -> failSecrets(tracked, "secrets unavailable")
                is ApiResult.Failed -> failSecrets(tracked, result.reason)
            }
        }
    }

    private fun failSecrets(tracked: SecretRun, reason: String) {
        tracked.fail(reason)
        secretsCounted(SummaryLine(PlayerSecretsLogic.failureLine(reason)))
    }

    private fun secretLines(): List<HudLine> {
        val tracked = secretRun ?: return emptyList()
        return when (val phase = tracked.phase) {
            SecretPhase.Tracking -> listOf(HudText.text("tracking ${tracked.names.size} players", HudText.AQUA))
            SecretPhase.Counting -> listOf(HudText.text("counting secrets...", HudText.WARN))
            is SecretPhase.Done -> phase.results.map(::secretResultLine)
            is SecretPhase.Failed -> listOf(HudText.text(phase.reason, HudText.BAD))
        }
    }

    private fun previewSecretLines(): List<HudLine> =
        listOf(SecretResult("Steve", 12), SecretResult("Alex", 9), SecretResult("Notch", 4)).map(::secretResultLine)

    private fun secretResultLine(result: SecretResult): HudLine {
        val found = result.found
        val count = when {
            found == null -> HudSpan("?", HudText.MUTED)
            found > 0 -> HudSpan(found.toString(), HudText.GOOD)
            else -> HudSpan(found.toString(), HudText.BAD)
        }
        return HudLine(listOf(HudSpan("${result.name} ", DungeonState.classColor(result.name, HudText.VALUE)), count))
    }

    private fun clearSecrets() {
        secretRun = null
        lastEndCounts = emptyMap()
        lastEndAtMs = Long.MIN_VALUE
    }

    private const val MAX_WAIT_MS = 10_000L
    private const val AFTER_OTHER_FEATURES = -100
    private const val BASELINE_TTL_MS = 300_000L
    private const val END_FLUSH_DELAY_MS = 1_500L
}
