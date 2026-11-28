package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.chestSlots
import dev.gsm.util.nowMs
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

internal object TerminalTimes : Feature(
    "terminal_times", "Terminal Times", "times f7 terminals and tracks pbs", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val solveTimes = group("Times") { toggle("solve_times", "Terminal solve times", true) }
    private val sectionSplits = group("Times") { toggle("section_splits", "Section splits in chat", true) }
    private val splitsHud = group("Times") {
        hud("splits_hud", "Terminal splits", HudBounds(x = 8f, y = 120f, anchor = HudAnchor.CENTER_LEFT),
            listOf("Section 3: 8.42s", "Phase: 31.70s", "S1: 11.20s", "S2: 12.08s"))
    }

    init {
        group("Times") {
            action("reset_bests", "Reset terminal PBs") {
                if (!loadBests()) {
                    ClientFeedback.sendClientMessage("Could not read terminal PBs, nothing reset")
                    return@action
                }
                bests.clear()
                saveBests()
                ClientFeedback.sendClientMessage("Terminal PBs reset")
            }
        }
    }

    private val melodyAnnounce = group("Melody") { toggle("melody_announce", "Announce melody in party chat") }
    private val melodyMessage = group("Melody") { text("melody_message", "Melody message", "Melody") }
    private val melodyProgress = group("Melody") { toggle("melody_progress", "Announce melody progress") }

    private val logger = LoggerFactory.getLogger(TerminalTimes::class.java)
    private val bestsPath: Path by lazy { FabricLoader.getInstance().configDir.resolve("gsm/terminal-pbs.json") }
    private val bests by lazy { TerminalBestsStore(bestsPath) }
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
        HudManager.registerTextHud(this, splitsHud, ::hudLines)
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
        return floor == DungeonFloor.F7 || floor == DungeonFloor.M7
    }

    private fun observeScreen(screen: Screen?) {
        if (screen === currentScreen) return
        currentScreen = screen
        val type = (screen as? AbstractContainerScreen<*>)?.title?.string?.let(TerminalType::fromTitle)
        if (!openTerminal.observe(type) || type == null || !inWitherFloor()) return
        timer.opened(type, nowMs())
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
        val now = nowMs()
        val player = Minecraft.getInstance().player
        if (player != null && TerminalChat.terminalSolver(line) == player.gameProfile.name()) {
            openTerminal.end()
            timer.solved(now)?.let(::recordSolve)
        }
        when (val message = DungeonBossParser.parse(line)) {
            is DungeonBossMessage.PhaseStarted -> if (message.phase == DungeonBossPhase.GOLDOR && inWitherFloor()) {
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
            previous == null -> "(first PB)"
            result.newBest -> "(new PB, was ${formatTerminalSeconds(previous)})"
            else -> "(PB ${formatTerminalSeconds(previous)})"
        }
        ClientFeedback.sendClientMessage("${solve.type.label} solved in $time $suffix")
    }

    private fun announceSection(done: GoldorSectionEvent.SectionDone) {
        if (sectionSplits.value) ClientFeedback.sendClientMessage("Section ${done.section}: ${formatTerminalSeconds(done.millis)}")
    }

    private fun announcePhase(done: GoldorSectionEvent.PhaseDone) {
        if (!sectionSplits.value) return
        val times = done.sections.joinToString(" | ") { formatTerminalSeconds(it) }
        ClientFeedback.sendClientMessage("Terminals: $times, total ${formatTerminalSeconds(done.totalMillis)}")
    }

    private fun hudLines(): List<String> {
        val now = nowMs()
        val phase = sections.phaseElapsed(now) ?: return emptyList()
        return buildList {
            sections.sectionElapsed(now)?.let { add("Section ${sections.sections.size + 1}: ${formatTerminalSeconds(it)}") }
            add("Phase: ${formatTerminalSeconds(phase)}")
            sections.sections.forEachIndexed { index, millis -> add("S${index + 1}: ${formatTerminalSeconds(millis)}") }
        }
    }

    private fun loadBests(): Boolean {
        val error = bests.load()
        if (error != null) {
            if (bests.readable) logger.warn("Terminal PBs were corrupt, starting fresh", error)
            else logger.warn("Could not read terminal PBs, not saving them until they load", error)
        }
        return bests.readable
    }

    private fun saveBests() {
        try {
            bests.save()
        } catch (error: IOException) {
            logger.warn("Could not save terminal PBs", error)
        }
    }
}
