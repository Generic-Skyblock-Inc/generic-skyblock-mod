package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatDecorateEvent
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.chestSlots
import dev.gsm.util.formatSecondsHundredths
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.ChestMenu
import org.slf4j.LoggerFactory
import java.io.IOException

@GsmFeature
internal object TerminalTimes : Feature(
    "terminal_times", "Terminal Times", "times f7 terminals and tracks pbs", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val solveTimes = group("Times") { toggle("solve_times", "Terminal Solve Times", true) }
    private val sectionSplits = group("Times") { toggle("section_splits", "Section Splits in Chat", true) }
    private val terminalTimestamps = group("Times") {
        toggle("terminal_timestamps", "Terminal Timestamps in Chat", true)
            .describedAs("appends phase and section time to terminal completion messages")
    }
    private val showSplitsHud = group("Times") { toggle("show_splits_hud", "Terminal Splits HUD", true) }
    private val splitsHud = group("Times") {
        hud("splits_hud", "Terminal Splits", HudBounds(x = 8f, y = 172f),
            listOf("Section 3: 8.42s", "Phase: 31.70s", "S1: 11.20s", "S2: 12.08s"), toggle = showSplitsHud)
    }

    init {
        group("Times") {
            action("reset_bests", "Reset Terminal PBs") {
                if (!loadBests()) {
                    ClientFeedback.sendClientError("couldnt read terminal pbs, nothing reset")
                    return@action
                }
                bests.clear()
                val saved = saveBests()
                if (saved) ClientFeedback.sendClientMessage("terminal pbs reset") else ClientFeedback.sendClientError("couldnt save terminal pbs")
            }
        }
    }

    private val melodyAnnounce = group("Melody") { toggle("melody_announce", "Announce Melody in Party Chat") }
    private val melodyMessage = group("Melody") {
        text("melody_message", "Melody Start Message", "Melody", visibleWhen = { melodyAnnounce.value })
    }
    private val melodyProgress = group("Melody") { toggle("melody_progress", "Announce Melody Progress") }
    private val melody33Message = group("Melody") {
        text("melody_33_message", "Melody 33% Message", "Melody 33%", visibleWhen = { melodyProgress.value })
    }
    private val melody67Message = group("Melody") {
        text("melody_67_message", "Melody 67% Message", "Melody 67%", visibleWhen = { melodyProgress.value })
    }
    private val showMelodyHud = group("Melody") { toggle("show_melody_hud", "Melody HUD", true) }
    private val melodyHud = group("Melody") {
        hud("melody_hud", "Team Melody", HudBounds(x = 8f, y = 228f), listOf("Melody: Alex (67%)"), toggle = showMelodyHud)
    }

    private data class PendingTimestamp(val clean: String, val suffix: String)

    private val logger = LoggerFactory.getLogger(TerminalTimes::class.java)
    private val bests = TerminalBestsStore { with(GsmPaths.default) { resolveFile(terminalPbsFile) } }
    private val timer = TerminalTimer()
    private val sections = GoldorSections()
    private val melody = MelodyProgress()
    private val teamMelody = TeamMelodyTracker()
    private var pendingTimestamp: PendingTimestamp? = null
    private var currentScreen: Screen? = null
    private val openTerminal = OpenTerminalTracker()
    private var run = -1

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            syncRun()
            observeScreen(event.client.gui.screen())
            if (openTerminal.current == TerminalType.MELODY && sections.active && melodyProgress.value) trackMelody(event.client)
        }
        listen<ContainerRenderEvent>(GsmMod.events) { observeScreen(it.screen) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) onChat(event.plain)
        }
        listen<ChatDecorateEvent>(GsmMod.events) { event ->
            val pending = pendingTimestamp ?: return@listen
            if (event.clean.trim() != pending.clean) return@listen
            pendingTimestamp = null
            event.component = event.component.copy().append(Component.literal(pending.suffix).withStyle(ChatFormatting.DARK_GRAY))
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, splitsHud, everyFrame = true, preview = ::previewLines, lines = ::hudLines)
        HudManager.registerLineHud(this, melodyHud, preview = ::melodyPreviewLines, lines = ::melodyHudLines)
    }

    override fun onDisable() = clear()

    private fun clear() {
        timer.clear()
        sections.clear()
        melody.clear()
        teamMelody.clear()
        pendingTimestamp = null
        currentScreen = null
        openTerminal.end()
    }

    private fun syncRun() {
        if (run == DungeonState.run) return
        run = DungeonState.run
        clear()
    }

    private fun inWitherFloor(): Boolean {
        val floor = DungeonState.progress?.floor
        return !DungeonState.runFinished && (floor == DungeonFloor.F7 || floor == DungeonFloor.M7)
    }

    private fun observeScreen(screen: Screen?) {
        syncRun()
        if (screen === currentScreen) return
        currentScreen = screen
        val container = screen as? AbstractContainerScreen<*>
        val menu = container?.menu as? ChestMenu
        val type = container?.title?.string?.let(TerminalType::fromTitle)
            ?.takeIf { menu != null && it.matchesWindow(menu.rowCount, menu.slots.size, container.chestSlots().size) }
        openTerminal.observe(type)
        if (!inWitherFloor()) return
        val now = nowMs()
        if (type == null) {
            timer.closed(now)
            return
        }
        timer.opened(type, now)
        melody.clear()
        if (type == TerminalType.MELODY && sections.active && melodyAnnounce.value) {
            val startMsg = melodyMessage.value.trim()
            if (startMsg.isNotEmpty()) ClientFeedback.sendPartyChat(startMsg)
        }
    }

    private fun trackMelody(client: Minecraft) {
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        val chest = screen.chestSlots()
        if (chest.size != TerminalType.MELODY.chestSize) return
        val slots = chest.mapNotNull { slot ->
            val item = slot.item
            if (item.isEmpty) null else TerminalSlot(slot.index, itemPath(item))
        }
        val percent = melody.observe(slots) ?: return
        val message = MelodyProgress.stageMessage(percent, melody33Message.value, melody67Message.value) ?: return
        ClientFeedback.sendPartyChat(message)
    }

    private fun onChat(line: String) {
        syncRun()
        val message = DungeonBossParser.parse(line)
        if (DungeonState.runFinished || DungeonBossParser.isDefeat(line) ||
            message == DungeonBossMessage.RunCompleted
        ) {
            clear()
            return
        }
        if (!inWitherFloor()) return
        val now = nowMs()
        val clean = stripFormatting(line).trim()
        if (clean == GoldorTaskChat.STORM_DEFEATED && sections.phaseElapsed(now) == null) sections.start(now)
        val player = Minecraft.getInstance().player
        val solverName = TerminalChat.terminalSolver(line)
        if (solverName != null) teamMelody.onTerminalComplete(solverName)
        teamMelody.onPartyChat(clean, now, player?.gameProfile?.name())
        if (player != null && solverName == player.gameProfile.name()) {
            openTerminal.end()
            timer.solved(now)?.let(::recordSolve)
        }
        val shouldStamp = terminalTimestamps.value && sections.active && (
            message is DungeonBossMessage.Terminal ||
                message == DungeonBossMessage.GateDestroyed ||
                message == DungeonBossMessage.CoreOpening
            )
        if (shouldStamp) {
            val phase = sections.phaseElapsed(now)
            if (phase != null) {
                pendingTimestamp = PendingTimestamp(clean, formatTerminalTimestamp(phase, sections.sectionElapsed(now)))
            }
        }
        when (message) {
            is DungeonBossMessage.PhaseStarted -> if (message.phase == DungeonBossPhase.GOLDOR && sections.phaseElapsed(now) == null) {
                sections.start(now)
                melody.clear()
                teamMelody.clear()
            }
            is DungeonBossMessage.Terminal -> sections.terminal(message.completed, message.total, now)?.let {
                teamMelody.clear()
                announceSection(it)
            }
            DungeonBossMessage.GateDestroyed -> sections.gateDestroyed(now)?.let {
                teamMelody.clear()
                announceSection(it)
            }
            DungeonBossMessage.CoreOpening -> sections.coreOpened(now)?.let {
                teamMelody.clear()
                announcePhase(it)
            }
            else -> Unit
        }
    }

    private fun recordSolve(solve: TerminalSolve) {
        loadBests()
        val result = bests.record(solve)
        if (result.newBest) saveBests()
        if (!solveTimes.value) return
        val time = formatSecondsHundredths(solve.millis)
        val previous = result.previousBest
        val suffix = when {
            previous == null -> ", first pb"
            result.newBest -> ", new pb, was ${formatSecondsHundredths(previous)}"
            else -> ", pb ${formatSecondsHundredths(previous)}"
        }
        ClientFeedback.sendClientMessage("${solve.type.label.lowercase()} solved in $time$suffix")
    }

    private fun announceSection(done: GoldorSectionEvent.SectionDone) {
        if (sectionSplits.value) ClientFeedback.sendClientMessage("section ${done.section}: ${formatSecondsHundredths(done.millis)}")
    }

    private fun announcePhase(done: GoldorSectionEvent.PhaseDone) {
        if (!sectionSplits.value) return
        val times = done.sections.joinToString(" | ") { formatSecondsHundredths(it) }
        ClientFeedback.sendClientMessage("terminals: $times, total ${formatSecondsHundredths(done.totalMillis)}")
    }

    private fun hudLines(): List<HudLine> {
        val now = nowMs()
        val phase = sections.phaseElapsed(now) ?: return emptyList()
        return buildList {
            sections.sectionElapsed(now)?.let { add(runningSectionLine(sections.sections.size + 1, it)) }
            add(phaseLine(phase))
            sections.sections.forEachIndexed { index, millis -> add(splitLine(index + 1, millis)) }
        }
    }

    private fun previewLines(): List<HudLine> =
        listOf(runningSectionLine(3, 8_420), phaseLine(31_700), splitLine(1, 11_200), splitLine(2, 12_080))

    private fun melodyHudLines(): List<HudLine> {
        if (!sections.active) return emptyList()
        return teamMelody.entries(nowMs()).map { entry ->
            val pct = if (entry.percent > 0) " (${entry.percent}%)" else ""
            HudText.line("Melody", "${entry.player}$pct", DungeonState.classColor(entry.player, HudText.AQUA))
        }
    }

    private fun melodyPreviewLines(): List<HudLine> = listOf(HudText.line("Melody", "Alex (67%)", HudText.AQUA))

    private fun runningSectionLine(number: Int, millis: Long): HudLine =
        HudText.line("Section $number", formatSecondsHundredths(millis), HudText.WARN)

    private fun phaseLine(millis: Long): HudLine = HudText.line("Phase", formatSecondsHundredths(millis), HudText.AQUA)

    private fun splitLine(number: Int, millis: Long): HudLine = HudText.line("S$number", formatSecondsHundredths(millis))

    private fun loadBests(): Boolean {
        val error = bests.load()
        if (error != null) {
            if (bests.readable) logger.warn("Terminal PBs were corrupt, starting fresh", error)
            else logger.warn("Could not read terminal PBs, not saving them until they load", error)
        }
        return bests.readable
    }

    private fun saveBests(): Boolean = try {
        bests.save()
    } catch (error: IOException) {
        logger.warn("could not save terminal pbs", error)
        false
    }
}
