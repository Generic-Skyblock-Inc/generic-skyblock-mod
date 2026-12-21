package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.EntityRenderCheck
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.GizmoDepth
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.gizmos.TextGizmo
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

@GsmFeature
internal object TerminalProgressHud : Feature(
    "terminal_progress", "Terminal Progress", "which f7 terminals and devices are done",
    Category.DUNGEONS, setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private const val LABEL_SCAN_TICKS = 4L
    private val waypointKindLabels = GoldorTaskKind.entries.map { it.label.lowercase() }
    private val showHud = toggle("show_hud", "Progress HUD", true)
    private val progressHud = hud(
        "terminal_progress", "Terminal Progress", HudBounds(x = 0f, y = 28f, anchor = HudAnchor.TOP_CENTER),
        listOf("Section 2/4, 4/8", "Terminals 3/5: Alice, Bob", "Device 0/1", "Levers 1/2: Carl", "Gate: closed"),
        toggle = showHud,
    )
    private val customTitles = group("Titles") { toggle("custom_titles", "Custom Terminal Titles") }
    private val ownTitlesOnly = group("Titles") { toggle("own_titles_only", "Only My Titles", visibleWhen = { customTitles.value }) }
    private val replacedKinds = group("Titles") {
        multiSelect(
            "replaced_kinds", "Replace Titles For", TerminalTitles.kinds, TerminalTitles.kinds.toSet(),
            visibleWhen = { customTitles.value },
        )
    }
    private val titleFormat = group("Titles") {
        text("title_format", "Title Format", TerminalTitles.DEFAULT_FORMAT, visibleWhen = { customTitles.value })
            .describedAs("{name} {action} {type} {current} {total}, & for colors")
    }
    private val inactiveWaypoints = group("Waypoints") { toggle("inactive_waypoints", "Inactive Waypoints") }
    private val waypointKinds = group("Waypoints") {
        multiSelect(
            "waypoint_kinds", "Show Waypoints For", waypointKindLabels, waypointKindLabels.toSet(),
            visibleWhen = { inactiveWaypoints.value },
        )
    }
    private val waypointColor = group("Waypoints") {
        color("waypoint_color", "Waypoint Color", 0xFFFFFF55.toInt(), visibleWhen = { inactiveWaypoints.value })
    }
    private val gateHighlight = group("Waypoints") { toggle("gate_highlight", "Highlight Closed Gate", true) }
    private val gateColor = group("Waypoints") { color("gate_color", "Gate Color", 0xFFFF5555.toInt(), visibleWhen = { gateHighlight.value }) }
    private val hideHypixelLabels = group("Waypoints") { toggle("hide_hypixel_labels", "Hide Hypixel Labels") }
    private val goldorGates = mapOf(
        1 to AABB(90.0, 115.0, 118.0, 92.0, 124.0, 122.0),
        2 to AABB(18.0, 115.0, 119.0, 22.0, 124.0, 121.0),
        3 to AABB(17.0, 115.0, 50.0, 21.0, 124.0, 52.0),
    )
    private val tracker = GoldorTaskTracker()
    private val waypoints = GoldorWaypointTracker()
    private var run = -1
    private var ticks = 0L

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || !inWitherFloor()) return@listen
            syncRun()
            onChat(event.plain)
        }
        listen<ClientTickEvent>(GsmMod.events) { event ->
            syncRun()
            if (DungeonState.runFinished) {
                if (tracker.active) clear()
                return@listen
            }
            val level = event.client.level
            if (inactiveWaypoints.value && level != null && ++ticks % LABEL_SCAN_TICKS == 0L) scanLabels(level)
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderWaypoints)
        listen<EntityRenderCheck>(GsmMod.events) { check ->
            val stand = check.entity as? ArmorStand ?: return@listen
            if (hideHypixelLabels.value && tracker.current != null && stand.isInvisible &&
                GoldorWaypoints.isHypixelLabel(stand.customName?.string.orEmpty())
            ) check.hide()
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, progressHud, title = "Goldor Tasks", preview = ::previewLines) {
            tracker.current?.let(TerminalProgressFormat::lines).orEmpty()
        }
    }

    override fun onDisable() = clear()

    private fun previewLines(): List<HudLine> = listOf(
        TerminalProgressFormat.sectionLine(2, 4, 8),
        TerminalProgressFormat.taskLine(GoldorTaskKind.TERMINAL, 3, 5, listOf("Alice", "Bob")),
        TerminalProgressFormat.taskLine(GoldorTaskKind.DEVICE, 0, 1, emptyList()),
        TerminalProgressFormat.taskLine(GoldorTaskKind.LEVER, 1, 2, listOf("Carl")),
        TerminalProgressFormat.gateLine(open = false),
    )

    private fun clear() {
        tracker.clear()
        waypoints.clear()
        ticks = 0
    }

    fun replaceTitle(text: Component): Component? {
        if (!enabled || !customTitles.value || !inWitherFloor()) return null
        val title = TerminalTitles.parse(text.string)?.takeIf { it.kind in replacedKinds.value } ?: return null
        if (ownTitlesOnly.value && title.player != Minecraft.getInstance().player?.gameProfile?.name()) return null
        return Component.literal(TerminalTitles.format(titleFormat.value, title))
    }

    private fun syncRun() {
        if (run == DungeonState.run) return
        run = DungeonState.run
        clear()
    }

    private fun shownWaypoints(): List<GoldorWaypoint> {
        val section = tracker.current?.number ?: return emptyList()
        val kinds = waypointKinds.value
        return waypoints.pending(section).filter { kindLabel(it.kind) in kinds }
    }

    private fun scanLabels(level: ClientLevel) {
        val section = tracker.current?.number ?: return
        for (waypoint in GoldorWaypoints.all.filter { it.section == section }) {
            val position = waypoint.position
            if (!level.hasChunk(position.x shr 4, position.z shr 4)) continue
            val names = level.getEntitiesOfClass(ArmorStand::class.java, waypoint.labelArea) { it.hasCustomName() }
                .map { it.customName?.string.orEmpty() }
            waypoints.observeLabels(waypoint, names)
        }
    }

    private fun renderWaypoints(event: WorldRenderEvent) {
        if (!inWitherFloor()) return
        val shown = if (inactiveWaypoints.value) shownWaypoints() else emptyList()
        val currentSection = tracker.current
        val closedGate = if (gateHighlight.value && currentSection != null && !currentSection.gateOpen) {
            goldorGates[currentSection.number]
        } else null
        if (shown.isEmpty() && closedGate == null) return
        val color = waypointColor.value
        val gColor = gateColor.value
        WorldRenderUtil.drawGizmos(event.context, GizmoDepth.THROUGH_WALLS) {
            for (waypoint in shown) {
                val position = waypoint.position
                WorldRenderUtil.emitBlockBox(this, position.x, position.y, position.z, color)
                addText(
                    Vec3(position.x + 0.5, position.y + 1.6, position.z + 0.5), kindName(waypoint.kind),
                    TextGizmo.Style.forColorAndCentered(color).withScale(1f),
                )
            }
        }
        if (closedGate != null) {
            WorldRenderUtil.drawGizmos(event.context) {
                WorldRenderUtil.emitBox(this, closedGate, gColor, (gColor and 0x00FFFFFF) or 0x38000000, lineWidth = 2.5f)
            }
        }
    }

    private fun recordWaypoint(section: Int, task: GoldorTask) {
        val completer = Minecraft.getInstance().level?.players()?.firstOrNull { it.gameProfile.name() == task.player }
        waypoints.completed(section, task.kind, completer?.x, completer?.y, completer?.z)
    }

    private fun kindLabel(kind: GoldorTaskKind): String = kind.label.lowercase()

    private fun kindName(kind: GoldorTaskKind): String = when (kind) {
        GoldorTaskKind.TERMINAL -> "terminal"
        GoldorTaskKind.DEVICE -> "device"
        GoldorTaskKind.LEVER -> "lever"
    }

    private fun inWitherFloor(): Boolean {
        val floor = DungeonState.progress?.floor
        return floor == DungeonFloor.F7 || floor == DungeonFloor.M7
    }

    private fun onChat(raw: String) {
        if (DungeonState.runFinished || DungeonBossParser.isDefeat(raw)) {
            clear()
            return
        }
        if (stripFormatting(raw).trim() == GoldorTaskChat.STORM_DEFEATED) {
            tracker.start()
            return
        }
        GoldorTaskChat.parse(raw)?.let {
            tracker.observeCompletion(it)?.let { section -> recordWaypoint(section, it) }
            return
        }
        when (val message = DungeonBossParser.parse(raw)) {
            is DungeonBossMessage.PhaseStarted -> when {
                message.phase == DungeonBossPhase.GOLDOR -> tracker.start()
                message.phase > DungeonBossPhase.GOLDOR -> tracker.coreOpened()
                else -> Unit
            }
            DungeonBossMessage.GateDestroyed -> tracker.gateDestroyed()
            DungeonBossMessage.CoreOpening -> tracker.coreOpened()
            else -> Unit
        }
    }
}
