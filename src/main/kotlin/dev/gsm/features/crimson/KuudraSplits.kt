package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.crimson.KuudraTracker.Phase
import dev.gsm.features.crimson.KuudraTracker.SupplyPile
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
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

    private val hudPosition = hud(
        "splits_position", "Kuudra Splits", HudBounds(x = 8f, y = 8f),
        listOf("Phase: Build, 00:08.4", "Elapsed: 00:32.1", "Supplies: 6/6", "Build: 72%, 3 building", "FRESH 8.2s, 2 active"),
    )
    private val phaseAlerts = group("Alerts") { toggle("phase_alerts", "Phase Alerts", true) }
    private val freshTimer = group("Alerts") { toggle("fresh_timer", "Fresh Tools Timer", true) }
    private val supplyTimes = group("Alerts") { toggle("supply_times", "Supply Pickup Times in Chat", true) }
    private val announceFresh = group("Party") { toggle("announce_fresh", "Share Fresh Tools in Party") }
    private val announceSupplyTime = group("Party") { toggle("announce_supply_time", "Share Your Supply Time in Party") }

    private val tracker get() = KuudraRunState.tracker
    private var scanDelay = 0
    private var bossHealth: Int? = null

    init {
        KuudraRunState.onUpdate(::onUpdate)
        KuudraRunState.onReset(::clear)
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (scanDelay-- <= 0) {
                scanArena(event.client)
                scanDelay = 4
            }
        }
        HudManager.registerTextHud(this, hudPosition, title = "Kuudra", everyFrame = true, linesProvider = ::hudLines)
    }

    override fun onDisable() = clear()

    private fun onUpdate(update: KuudraTracker.Update) {
        if (!enabled) return
        val phase = update.entered
        if (phase != null) {
            scanDelay = 0
            bossHealth = null
            if (phaseAlerts.value) {
                val title = when (phase) {
                    Phase.STUN -> "Kuudra stun"
                    Phase.DPS -> "Kuudra stunned, DPS ready"
                    Phase.COMPLETE -> "Kuudra down"
                    else -> phase.label
                }
                val detail = update.previousSplit?.let { "${it.phase.label}, ${splitTime(it.durationMs)}" }.orEmpty()
                PopupManager.banner(title, detail, tag = "kuudra_phase_${phase.name.lowercase()}")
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
            Phase.DPS, Phase.KUUDRA_LAIR -> {
                bossHealth = level.getEntitiesOfClass(MagmaCube::class.java, area) {
                    it.isAlive && (it.size == KUUDRA_SIZE || it.customName?.string == "Kuudra")
                }.minByOrNull { it.distanceToSqr(origin) }?.let { tracker.bossHealthPercent(it.health, it.maxHealth) }
            }
            else -> Unit
        }
    }

    private fun hudLines(): List<String> {
        if (tracker.phase == Phase.NONE) return emptyList()
        val now = nowMs()
        return buildList {
            val phase = tracker.phase.label
            val split = tracker.phaseElapsedMs(now)
            add(if (split == null) "Phase: $phase" else "Phase: $phase, ${splitTime(split)}")
            tracker.elapsedMs(now)?.let { add("Elapsed: ${splitTime(it)}") }
            if (tracker.phase in Phase.SUPPLIES..Phase.BUILD) {
                add("Supplies: ${tracker.suppliesRecovered}/${SupplyPile.entries.size}")
            }
            if (tracker.phase == Phase.BUILD) {
                val builders = tracker.builders
                add(if (builders > 0) "Build: ${tracker.buildPercent}%, $builders building" else "Build: ${tracker.buildPercent}%")
            }
            if (freshTimer.value) {
                val remaining = tracker.freshRemainingMs(now)
                val freshers = tracker.activeFreshCount(now)
                if (remaining > 0) add("FRESH ${seconds(remaining)}s, $freshers active")
                else if (freshers > 0) add("Fresh Tools: $freshers active")
            }
            bossHealth?.let {
                val label = if (tracker.phase == Phase.KUUDRA_LAIR) "Lair HP" else "Kuudra HP"
                add("$label: $it%")
            }
            for (finished in tracker.splits) add("${finished.phase.label}: ${splitTime(finished.durationMs)}")
        }
    }

    private fun clear() {
        scanDelay = 0
        bossHealth = null
    }

    private fun splitTime(ms: Long): String = "${formatDuration(ms)}.${ms / 100 % 10}"

    private fun seconds(ms: Long): String {
        val tenths = (ms + 99) / 100
        return "${tenths / 10}.${tenths % 10}"
    }
}
