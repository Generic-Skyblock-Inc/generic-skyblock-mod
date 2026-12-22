package dev.gsm.features.rift

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.rift.RiftLogic.Area
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory
import java.io.IOException

@GsmFeature
internal object RiftInfo : Feature(
    "rift_info", "Rift Info", "rift time, motes, punchcard and crux talisman progress", Category.RIFT,
    setOf(SkyBlockIsland.RIFT), defaultEnabled = true,
) {
    private val riftTimer = group("Rift Timer") { toggle("rift_timer", "Rift Timer", true) }
    private val riftTimerMax = group("Rift Timer") {
        toggle("rift_timer_max", "Show Highest Time Seen", true, visibleWhen = riftTimer::value)
    }
    private val motes = group("Motes & Ubik") { toggle("motes_display", "Motes and Session Gain", true) }
    private val motesOrbs = group("Motes & Ubik") { toggle("motes_orbs", "Motes Orbs", true) }
    private val ubikReminder = group("Motes & Ubik") { toggle("ubik_reminder", "Ubiks Cube Reminder", true) }
    private val punchcard = group("Crux & Punchcard") { toggle("punchcard", "Punchcard Tracker", true) }
    private val cruxDisplay = group("Crux & Punchcard") { toggle("crux_display", "Crux Talisman Progress", true) }
    private val cruxTooltip = group("Crux & Punchcard") { toggle("crux_tooltip", "Crux Talisman Tooltip", true) }
    private val showRiftHud = group("HUDs") { toggle("show_rift_hud", "Rift Info HUD", true) }
    private val riftHud = group("HUDs") {
        hud("rift_hud", "Rift Info", HudBounds(x = 8f, y = 8f), listOf(
            "Rift time: 6m 59s / 8m 0s (87%)", "+30s", "Motes: 137,242", "Session: +12,450 (31,125/h)", "Ubik: 1h 12m",
            "Timite: 1.4s",
        ), toggle = showRiftHud)
    }
    private val showAreaHud = group("HUDs") { toggle("show_area_hud", "Rift Areas HUD", true) }
    private val areaHud = group("HUDs") {
        hud("rift_area_hud", "Rift Areas", HudBounds(x = 8f, y = 76f), listOf(
            "sun gecko 180/250❤", "combo 4/10 x2", "combo timer 3.1s", "back to the arena 1.8s", "punchcard: 7/20",
        ), toggle = showAreaHud)
    }
    private val showProgressHud = group("HUDs") { toggle("show_progress_hud", "Rift Progress HUD", true) }
    private val progressHud = group("HUDs") {
        hud("rift_progress_hud", "Rift Progress", HudBounds(x = -8f, y = 8f, anchor = HudAnchor.TOP_RIGHT), listOf(
            "crux: 3/7 maxed, shy 12 kills to go", "shy 3, 88/100", "living metal suit 62%", "helmet 80%",
        ), toggle = showProgressHud)
    }

    private data class TimeWarning(val thresholdMs: Long, val color: ChatFormatting, val pitch: Float)

    private val lowTimeWarnings = listOf(
        TimeWarning(15_000L, ChatFormatting.RED, 1.8f),
        TimeWarning(30_000L, ChatFormatting.RED, 1.5f),
        TimeWarning(60_000L, ChatFormatting.YELLOW, 1.2f),
    )

    private val logger = LoggerFactory.getLogger("GSM Rift")
    private val particleTap = ParticlePacketTap(logger, "motes orb")
    private val timer = RiftTimerInput()
    private val triggeredWarnings = mutableSetOf<Long>()
    private val motesSession = MotesSession()
    private val orbTracker = MotesOrbTracker()
    private val punchcards = PunchcardTracker()
    private val remindersStore = lazy { RiftRemindersStore(GsmPaths.default.run { resolveFile(riftRemindersFile) }) }
    private var reminders: RiftReminders? = null
    private var inSplitOrSteal = false
    private var ticks = 0

    @Volatile
    private var visibleOrbs = emptyList<MotesOrbTracker.Orb>()

    @Volatile
    private var cruxLines = emptyList<HudLine>()

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) {
                timer.onActionbar(event.plain, nowMs())
                checkLowRiftTime()
            } else onChat(event.plain)
        }
        listen<ScoreboardUpdateEvent>(GsmMod.events) { event ->
            motesSession.onScoreboard(event.lines)
            punchcards.onScoreboard(event.lines)
        }
        listen<TabListUpdateEvent>(GsmMod.events) { motesSession.onTab(it.lines, nowMs()) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<ClientTickEvent> { remindUbik() }
        GsmMod.events.subscribe<TooltipEvent>(enabledCheck = { enabled }, handler = ::tooltip)
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearWorld() }
        HudManager.registerLineHud(this, riftHud, everyFrame = true, preview = ::riftPreviewLines, lines = ::riftHudLines)
        HudManager.registerLineHud(this, areaHud, everyFrame = true, preview = ::areaPreviewLines, lines = ::areaLines)
        HudManager.registerLineHud(this, progressHud, preview = ::progressPreviewLines) {
            if (Area.of(GsmMod.skyBlock.area) == Area.MIRRORVERSE) emptyList() else cruxLines + LivingCave.suitLines()
        }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island != SkyBlockIsland.RIFT) return
        motesSession.onScoreboard(GsmMod.skyBlock.scoreboardLines)
        motesSession.onTab(GsmMod.skyBlock.tabLines, nowMs())
        punchcards.onScoreboard(GsmMod.skyBlock.scoreboardLines)
    }

    override fun onDisable() = clearWorld()

    private fun clearWorld() {
        particleTap.detach()
        orbTracker.reset()
        punchcards.reset()
        visibleOrbs = emptyList()
        cruxLines = emptyList()
        inSplitOrSteal = false
        timer.reset()
        triggeredWarnings.clear()
        motesSession.reset()
        ticks = 0
    }

    private fun onChat(message: String) {
        timer.onRaceEvent(RiftRace.event(message))
        UbikCube.cooldownMs(message)?.let(::setUbikCooldown)
        if (motesOrbs.value && MotesOrbTracker.isPickup(message)) {
            Minecraft.getInstance().player?.let { orbTracker.onPickup(ParticlePoint(it.x, it.y, it.z)) }
        }
        if (punchcard.value) punchcards.onChat(message)
    }

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        if (ticks++ % SCAN_INTERVAL != 0) return
        timer.onExperienceLevel(player.experienceLevel, nowMs())
        checkLowRiftTime()
        readUbikMenu(client.gui.screen())
        if (motesOrbs.value) startParticleTap(client, level) else particleTap.detach()
        visibleOrbs = if (motesOrbs.value) orbTracker.orbs(nowMs()).filter { canSee(level, player, orbCenter(it.point)) } else emptyList()
        if (ticks % SLOW_SCAN_INTERVAL == 1) {
            cruxLines = if (cruxDisplay.value) CruxTalisman.lines(inventoryCruxes(player)) else emptyList()
        }
    }

    private fun startParticleTap(client: Minecraft, level: ClientLevel) {
        particleTap.attach(client) { packet, isCurrent ->
            if (packet.particle.type != ParticleTypes.ENTITY_EFFECT) return@attach
            val point = ParticlePoint(packet.x, packet.y, packet.z)
            client.execute {
                if (client.level !== level || !isCurrent() || !enabled || GsmMod.skyBlock.island != SkyBlockIsland.RIFT) return@execute
                if (motesOrbs.value) orbTracker.onEffectParticle(point, nowMs())
            }
        }
    }

    private fun canSee(level: ClientLevel, player: LocalPlayer, target: Vec3): Boolean {
        val eye = player.eyePosition
        val hit = level.clip(ClipContext(eye, target, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player))
        return hit.type == HitResult.Type.MISS || hit.location.distanceToSqr(eye) >= eye.distanceToSqr(target) - LOS_SLACK_SQ
    }

    private fun orbCenter(point: ParticlePoint) = Vec3(point.x, point.y + ORB_LIFT, point.z)

    private fun inventoryCruxes(player: LocalPlayer): List<CruxTalisman.Crux> = (0 until player.inventory.containerSize)
        .map { player.inventory.getItem(it) }
        .filter { SkyBlockItemUtil.metadata(it).id?.startsWith(CruxTalisman.ID_PREFIX) == true }
        .flatMap { CruxTalisman.cruxes(SkyBlockItemUtil.metadata(it).lore) }

    private fun tooltip(event: TooltipEvent) {
        if (!cruxTooltip.value) return
        val metadata = SkyBlockItemUtil.metadata(event.stack)
        if (metadata.id?.startsWith(CruxTalisman.ID_PREFIX) != true) return
        val summary = CruxTalisman.summary(CruxTalisman.cruxes(metadata.lore)) ?: return
        event.lines.add(Component.literal(summary).withColor(TOOLTIP_COLOR))
    }

    private fun readUbikMenu(screen: Screen?) {
        val open = screen is AbstractContainerScreen<*> && screen.title.string.trim() == UbikCube.MENU
        if (open && !inSplitOrSteal) setUbikCooldown(UbikCube.MENU_COOLDOWN_MS)
        inSplitOrSteal = open
    }

    private fun setUbikCooldown(ms: Long) {
        if (!ubikReminder.value) return
        val next = (loadedReminders() ?: return).copy(ubikReadyAtEpochMs = System.currentTimeMillis() + ms)
        saveReminders(next)
    }

    private fun checkLowRiftTime() {
        if (!riftTimer.value || Area.of(GsmMod.skyBlock.area) == Area.MIRRORVERSE) return
        val current = timer.currentMs ?: return
        if (current <= 0L) return
        triggeredWarnings.removeAll { current > it }
        var fired: TimeWarning? = null
        for (warning in lowTimeWarnings) {
            if (current <= warning.thresholdMs && triggeredWarnings.add(warning.thresholdMs) && fired == null) {
                fired = warning
            }
        }
        val warning = fired ?: return
        ClientFeedback.sendTitle("Rift time low", "${RiftDurations.format(current)} left", warning.color, ChatFormatting.GRAY)
        ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), volume = 1f, pitch = warning.pitch)
    }

    private fun remindUbik() {
        if (!enabled || !ubikReminder.value || !GsmMod.skyBlock.inSkyBlock) return
        val readyAt = loadedReminders()?.ubikReadyAtEpochMs ?: return
        if (System.currentTimeMillis() < readyAt) return
        PopupManager.toast(
            "ubik's cube ready",
            "split or steal available",
            accentColor = RiftHudColors.MOTES,
            sound = SoundEvents.NOTE_BLOCK_PLING.value(),
            tag = "rift_ubik_ready",
        )
        saveReminders(RiftReminders(ubikReadyAtEpochMs = null))
    }

    private fun loadedReminders(): RiftReminders? {
        reminders?.let { return it }
        return try {
            remindersStore.value.load().also { reminders = it }
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read rift reminders", error)
            RiftReminders().also { reminders = it }
        }
    }

    private fun saveReminders(next: RiftReminders) {
        reminders = next
        if (!remindersStore.isInitialized()) return
        try {
            remindersStore.value.save(next)
        } catch (error: IOException) {
            logger.warn("Could not save rift reminders", error)
        }
    }

    private fun riftHudLines(): List<HudLine> {
        val now = nowMs()
        return buildList {
            if (riftTimer.value && Area.of(GsmMod.skyBlock.area) != Area.MIRRORVERSE) addAll(timer.lines(now, riftTimerMax.value))
            if (motes.value) addAll(motesSession.lines(now))
            if (ubikReminder.value) {
                val readyAt = loadedReminders()?.ubikReadyAtEpochMs
                if (readyAt != null) add(ubikLine(readyAt - System.currentTimeMillis()))
            }
            addAll(Mountaintop.timiteLines(now))
            addAll(WestVillage.verminLines())
        }
    }

    private fun ubikLine(leftMs: Long): HudLine =
        if (leftMs > 0) HudText.line("Ubik", RiftDurations.format(leftMs), HudText.WARN) else HudText.line("Ubik", "ready", HudText.GOOD)

    private fun riftPreviewLines(): List<HudLine> = listOf(
        RiftTimer.timeLine(PREVIEW_RIFT_TIME_MS, PREVIEW_RIFT_MAX_MS),
        RiftTimer.changeLine(PREVIEW_RIFT_GAIN_MS),
        MotesSession.motesLine(137_242),
        MotesSession.sessionLine(12_450, 31_125),
        ubikLine(PREVIEW_UBIK_MS),
        Mountaintop.timiteLine(1_400),
    )

    private fun areaPreviewLines(): List<HudLine> = listOf(
        SunGeckoFight.healthLine(180, 250),
        SunGeckoFight.comboLine(4, 10, 2),
        SunGeckoFight.comboTimerLine(3_100),
        Colosseum.killZoneLine(1_800),
        PunchcardTracker.line(7),
    )

    private fun progressPreviewLines(): List<HudLine> {
        val shy = CruxTalisman.Crux("Shy", 3, 88, 100)
        return listOf(
            CruxTalisman.summaryLine(3, 7, shy),
            CruxTalisman.cruxLine(shy),
            LivingMetalSuit.suitLine(62),
            LivingMetalSuit.pieceLine(LivingMetalSuit.Piece("Helmet", 80)),
        )
    }

    private fun areaLines(): List<HudLine> {
        val now = nowMs()
        return buildList {
            addAll(Mountaintop.sunGeckoLines(now))
            addAll(Colosseum.killZoneLines(now))
            if (punchcard.value) addAll(punchcards.lines())
        }
    }

    private fun render(event: WorldRenderEvent) {
        val orbs = visibleOrbs
        if (orbs.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for (orb in orbs) {
                val center = orbCenter(orb.point)
                val color = if (orb.pickedUp) PICKED_COLOR else ORB_COLOR
                WorldRenderUtil.emitBox(this, AABB.ofSize(center, ORB_SIZE, ORB_SIZE, ORB_SIZE), color, ColorUtil.withAlpha(color, 0x50))
                WorldRenderUtil.emitDistanceText(this, camera, center.x, center.y + 0.6, center.z, "motes orb", color)
            }
        }
    }

    private const val SCAN_INTERVAL = 4
    private const val PREVIEW_RIFT_TIME_MS = 419_000L
    private const val PREVIEW_RIFT_MAX_MS = 480_000L
    private const val PREVIEW_RIFT_GAIN_MS = 30_000L
    private const val PREVIEW_UBIK_MS = 72 * 60_000L
    private const val SLOW_SCAN_INTERVAL = 10
    private const val LOS_SLACK_SQ = 0.25
    private const val ORB_LIFT = 0.5
    private const val ORB_SIZE = 0.6
    private const val ORB_COLOR = 0xFFFF55FF.toInt()
    private const val PICKED_COLOR = 0xFFAAAAAA.toInt()
    private const val TOOLTIP_COLOR = 0xAAAAAA
}

internal class RiftTimerInput {
    private val timer = RiftTimer()
    private var raceActive = false

    val currentMs: Long? get() = timer.currentMs

    fun onActionbar(text: String, now: Long) {
        if (!raceActive) timer.onActionbar(text, now)
    }

    fun onExperienceLevel(level: Int, now: Long) {
        if (raceActive && level >= 0) timer.onActionbar("${level}sф Left", now)
    }

    fun onRaceEvent(event: RiftRace.Event?) {
        if (event != null) raceActive = event == RiftRace.Event.START
    }

    fun lines(now: Long, showMax: Boolean): List<HudLine> = timer.lines(now, showMax)

    fun reset() {
        raceActive = false
        timer.reset()
    }
}
