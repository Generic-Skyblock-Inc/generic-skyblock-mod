package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.crimson.KuudraTracker.Phase
import dev.gsm.features.crimson.KuudraTracker.SupplyPile
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.cubemob.MagmaCube
import net.minecraft.world.phys.AABB

@GsmFeature
internal object KuudraSplits : Feature(
    "kuudra_splits", "Kuudra Splits", "phase splits hud, alerts, fresh timer and supply times", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.KUUDRA), defaultEnabled = true,
) {
    private const val ARENA_SCAN_RANGE = 80.0
    private const val KUUDRA_SIZE = 30
    private const val BUILD_DONE_PERCENT = 100
    private const val BOSS_HEALTH_COLOR = HudText.RED

    private val showHud = toggle("show_hud", "Splits HUD", true)
    private val hudPosition = hud(
        "splits_position", "Kuudra Splits", HudBounds(x = -8f, y = 0f, anchor = HudAnchor.CENTER_RIGHT),
        listOf("Phase: Build, 00:08.4", "Elapsed: 00:32.1", "Supplies: 6/6", "Build: 72%, 3 building", "FRESH 8.2s, 2 active"),
        toggle = showHud,
    )
    private val phaseAlerts = group("Alerts") { toggle("phase_alerts", "Phase Alerts", true) }
    private val freshTimer = group("Alerts") { toggle("fresh_timer", "Fresh Tools Timer", true) }
    private val supplyTimes = group("Alerts") { toggle("supply_times", "Supply Pickup Times in Chat", true) }
    private val announceFresh = group("Party") { toggle("announce_fresh", "Share Fresh Tools in Party") }
    private val announceSupplyTime = group("Party") { toggle("announce_supply_time", "Share Your Supply Time in Party") }

    private data class BossHealth(val percent: Int, val hp: Double)

    private val tracker get() = KuudraRunState.tracker
    private var scanDelay = 0
    private var bossHealth: BossHealth? = null
    private var lastLairDirection: String? = null

    init {
        KuudraRunState.onUpdate(::onUpdate)
        KuudraRunState.onReset(::clear)
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (scanDelay-- <= 0) {
                scanArena(event.client)
                scanDelay = 4
            }
        }
        HudManager.registerLineHud(this, hudPosition, title = "Kuudra", everyFrame = true, preview = ::previewLines, lines = ::hudLines)
    }

    override fun onDisable() = clear()

    private fun onUpdate(update: KuudraTracker.Update) {
        if (!enabled) return
        val phase = update.entered
        if (phase != null) {
            scanDelay = 0
            bossHealth = null
            lastLairDirection = null
            if (phaseAlerts.value) {
                val title = when (phase) {
                    Phase.STUN -> "Kuudra stun"
                    Phase.DPS -> "Kuudra stunned, DPS ready"
                    Phase.COMPLETE -> "Kuudra down"
                    else -> phase.label
                }
                val detail = update.previousSplit?.let { "${it.phase.label}, ${splitTime(it.durationMs)}" }.orEmpty()
                PopupManager.banner(
                    title, detail,
                    sound = SoundEvents.EXPERIENCE_ORB_PICKUP,
                    tag = "kuudra_phase_${phase.name.lowercase()}",
                )
            }
        }
        update.supply?.let(::onSupplyPickup)
        if (update.freshActivated) {
            if (freshTimer.value) PopupManager.toast("Fresh Tools", "10 seconds of double build speed", tag = "kuudra_fresh")
            if (announceFresh.value) ClientFeedback.sendPartyChat("FRESH")
        }
    }

    private fun onSupplyPickup(pickup: KuudraTracker.SupplyPickup) {
        val time = splitTime(pickup.elapsedMs)
        if (supplyTimes.value) ClientFeedback.sendClientMessage(KuudraSupplyTimes.chatLine(pickup, time), listOf(pickup.player))
        if (announceSupplyTime.value && pickup.own) ClientFeedback.sendPartyChat(KuudraSupplyTimes.partyLine(pickup, time))
    }

    private fun scanArena(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        val origin = player.position()
        val area = AABB.ofSize(origin, 2 * ARENA_SCAN_RANGE, 2 * ARENA_SCAN_RANGE, 2 * ARENA_SCAN_RANGE)
        when (tracker.phase) {
            Phase.BUILD -> {
                val stands = level.getEntitiesOfClass(ArmorStand::class.java, area) { it.isAlive && it.hasCustomName() }
                for (stand in stands) stand.customName?.string?.let(tracker::observeBuildProgress)
            }
            Phase.DPS, Phase.CANNONS, Phase.KUUDRA_LAIR -> {
                val boss = level.getEntitiesOfClass(MagmaCube::class.java, area) {
                    it.isAlive && (it.size == KUUDRA_SIZE || it.customName?.string == "Kuudra")
                }.minByOrNull { it.distanceToSqr(origin) }
                bossHealth = boss?.let {
                    val percent = tracker.bossHealthPercent(it.health, it.maxHealth) ?: return@let null
                    val hp = tracker.bossDisplayHealth(it.health, it.maxHealth) ?: return@let null
                    BossHealth(percent, hp)
                }
                if (tracker.phase == Phase.KUUDRA_LAIR && boss != null) {
                    val dir = KuudraTracker.lairDirection(boss.x, boss.z)
                    if (dir != null && dir != lastLairDirection) {
                        lastLairDirection = dir
                        if (phaseAlerts.value) {
                            ClientFeedback.sendTitle("KUUDRA $dir", "", ChatFormatting.GOLD)
                            ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), pitch = 1.5f)
                        }
                    } else if (dir == null) {
                        lastLairDirection = null
                    }
                }
            }
            else -> Unit
        }
    }

    private fun hudLines(): List<HudLine> {
        if (tracker.phase == Phase.NONE) return emptyList()
        val now = nowMs()
        return buildList {
            add(phaseLine(tracker.phase.label, tracker.phaseElapsedMs(now)?.let(::splitTime)))
            tracker.elapsedMs(now)?.let { add(HudText.line("Elapsed", splitTime(it))) }
            if (tracker.phase in Phase.SUPPLIES..Phase.BUILD) add(suppliesLine(tracker.suppliesRecovered))
            if (tracker.phase == Phase.BUILD) add(buildLine(tracker.buildPercent, tracker.builders))
            if (freshTimer.value) {
                val remaining = tracker.freshRemainingMs(now)
                val freshers = tracker.activeFreshCount(now)
                if (remaining > 0) add(freshLine(seconds(remaining), freshers))
                else if (freshers > 0) add(HudText.line("Fresh Tools", "$freshers active", HudText.GOOD))
            }
            bossHealth?.let {
                val label = if (tracker.phase == Phase.KUUDRA_LAIR) "Lair HP" else "Kuudra HP"
                add(HudText.line(label, "${formatCoins(it.hp)} (${it.percent}%)", BOSS_HEALTH_COLOR))
            }
            for (finished in tracker.splits) add(splitLine(finished.phase.label, splitTime(finished.durationMs)))
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        phaseLine(Phase.BUILD.label, "00:08.4"),
        HudText.line("Elapsed", "00:32.1"),
        suppliesLine(SupplyPile.entries.size),
        buildLine(72, 3),
        freshLine("8.2", 2),
    )

    private fun phaseLine(phase: String, split: String?): HudLine = HudLine(buildList {
        addAll(HudText.line("Phase", phase, HudText.AQUA).spans)
        split?.let { add(HudSpan(", $it", HudText.VALUE)) }
    })

    private fun suppliesLine(recovered: Int): HudLine {
        val total = SupplyPile.entries.size
        return HudText.line("Supplies", "$recovered/$total", HudText.progressColor(recovered, total))
    }

    private fun buildLine(percent: Int, builders: Int): HudLine = HudLine(buildList {
        addAll(HudText.line("Build", "$percent%", HudText.progressColor(percent, BUILD_DONE_PERCENT)).spans)
        if (builders > 0) add(HudSpan(", $builders building", HudText.MUTED))
    })

    private fun freshLine(remaining: String, freshers: Int): HudLine = HudLine(listOf(
        HudSpan("FRESH ", HudText.GOOD),
        HudSpan("${remaining}s", HudText.AQUA),
        HudSpan(", $freshers active", HudText.MUTED),
    ))

    private fun splitLine(phase: String, time: String): HudLine = HudText.line(phase, time, HudText.AQUA)

    private fun clear() {
        scanDelay = 0
        bossHealth = null
        lastLairDirection = null
    }

    private fun splitTime(ms: Long): String = "${formatDuration(ms)}.${ms / 100 % 10}"

    private fun seconds(ms: Long): String {
        val tenths = (ms + 99) / 100
        return "${tenths / 10}.${tenths % 10}"
    }
}
