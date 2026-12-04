package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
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
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import org.slf4j.LoggerFactory
import java.io.IOException

@GsmFeature
internal object TerminalTimes : Feature(
    "terminal_times", "Terminal Times", "times f7 terminals and tracks pbs", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val solveTimes = group("Times") { toggle("solve_times", "Terminal Solve Times", true) }
    private val sectionSplits = group("Times") { toggle("section_splits", "Section Splits in Chat", true) }
    private val splitsHud = group("Times") {
        hud("splits_hud", "Terminal Splits", HudBounds(x = 8f, y = 160f),
            listOf("Section 3: 8.42s", "Phase: 31.70s", "S1: 11.20s", "S2: 12.08s"))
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
    private val melodyMessage = group("Melody") { text("melody_message", "Melody Message", "Melody") }
    private val melodyProgress = group("Melody") { toggle("melody_progress", "Announce Melody Progress") }

    private val logger = LoggerFactory.getLogger(TerminalTimes::class.java)
    private val bests = TerminalBestsStore { with(GsmPaths.default) { resolveFile(terminalPbsFile) } }
    private val timer = TerminalTimer()
    private val sections = GoldorSections()
    private val melody = MelodyProgress()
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
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, splitsHud, everyFrame = true, preview = ::previewLines, lines = ::hudLines)
    }

    override fun onDisable() = clear()

    private fun clear() {
        timer.clear()
        sections.clear()
        melody.clear()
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
        val type = (screen as? AbstractContainerScreen<*>)?.title?.string?.let(TerminalType::fromTitle)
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
            ClientFeedback.sendPartyChat(melodyMessage.value.trim().ifEmpty { "Melody" })
        }
    }

    private fun trackMelody(client: Minecraft) {
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        val slots = screen.chestSlots().mapNotNull { slot ->
            val item = slot.item
            if (item.isEmpty) null else TerminalSlot(slot.index, itemPath(item))
        }
        val percent = melody.observe(slots) ?: return
        ClientFeedback.sendPartyChat("Melody $percent%")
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
        if (stripFormatting(line).trim() == GoldorTaskChat.STORM_DEFEATED && sections.phaseElapsed(now) == null) sections.start(now)
        val player = Minecraft.getInstance().player
        if (player != null && TerminalChat.terminalSolver(line) == player.gameProfile.name()) {
            openTerminal.end()
            timer.solved(now)?.let(::recordSolve)
        }
        when (message) {
            is DungeonBossMessage.PhaseStarted -> if (message.phase == DungeonBossPhase.GOLDOR && sections.phaseElapsed(now) == null) {
                sections.start(now)
                melody.clear()
            }
            is DungeonBossMessage.Terminal -> sections.terminal(message.completed, message.total, now)?.let(::announceSection)
            DungeonBossMessage.GateDestroyed -> sections.gateDestroyed(now)?.let(::announceSection)
            DungeonBossMessage.CoreOpening -> sections.coreOpened(now)?.let(::announcePhase)
            else -> Unit
        }
    }

    private fun recordSolve(solve: TerminalSolve) {
        loadBests()
        val result = bests.record(solve)
        if (result.newBest) saveBests()
        if (!solveTimes.value) return
        val time = formatTerminalSeconds(solve.millis)
        val previous = result.previousBest
        val suffix = when {
            previous == null -> ", first pb"
            result.newBest -> ", new pb, was ${formatTerminalSeconds(previous)}"
            else -> ", pb ${formatTerminalSeconds(previous)}"
        }
        ClientFeedback.sendClientMessage("${solve.type.label.lowercase()} solved in $time$suffix")
    }

    private fun announceSection(done: GoldorSectionEvent.SectionDone) {
        if (sectionSplits.value) ClientFeedback.sendClientMessage("section ${done.section}: ${formatTerminalSeconds(done.millis)}")
    }

    private fun announcePhase(done: GoldorSectionEvent.PhaseDone) {
        if (!sectionSplits.value) return
        val times = done.sections.joinToString(" | ") { formatTerminalSeconds(it) }
        ClientFeedback.sendClientMessage("terminals: $times, total ${formatTerminalSeconds(done.totalMillis)}")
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

    private fun runningSectionLine(number: Int, millis: Long): HudLine =
        HudText.line("Section $number", formatTerminalSeconds(millis), HudText.WARN)

    private fun phaseLine(millis: Long): HudLine = HudText.line("Phase", formatTerminalSeconds(millis), HudText.AQUA)

    private fun splitLine(number: Int, millis: Long): HudLine = HudText.line("S$number", formatTerminalSeconds(millis))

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
