package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.item.Items
import net.minecraft.world.phys.AABB
import java.util.UUID

@GsmFeature
internal object BarnTimer : Feature(
    "barn_timer", "Barn Timer", "sea creature despawn timer and caps", Category.FISHING,
) {
    private val warning = slider("warning_seconds", "Despawn Warning (s)", 10.0, 0.0..60.0).describedAs("0 turns off the warning")
    private val personalCapAlert = toggle("personal_cap_alert", "Personal Cap Alert")
        .describedAs("${SeaCreatureCapWatch.PERSONAL_CAP} of your sea creatures nearby")
    private val globalCapAlert = toggle("global_cap_alert", "Sea Creature Count Alert")
        .describedAs("alerts when nearby sea creatures reach the island threshold")
    private val thresholdHub = group("Count Thresholds") { slider("threshold_hub", "Hub Threshold", 50.0, 5.0..60.0) }
    private val thresholdCrimsonIsle = group("Count Thresholds") { slider("threshold_crimson_isle", "Crimson Isle Threshold", 20.0, 5.0..60.0) }
    private val thresholdCrystalHollows = group("Count Thresholds") { slider("threshold_crystal_hollows", "Crystal Hollows Threshold", 20.0, 5.0..60.0) }
    private val thresholdGalatea = group("Count Thresholds") { slider("threshold_galatea", "Galatea Threshold", 30.0, 5.0..60.0) }
    private val thresholdOther = group("Count Thresholds") { slider("threshold_other", "Other Islands Threshold", 50.0, 5.0..60.0) }
    private val showHud = toggle("show_hud", "Barn Timer HUD", true)
    private val display = hud("timer", "Barn Timer", HudBounds(x = -8f, y = -8f, anchor = HudAnchor.BOTTOM_RIGHT), listOf("despawn in: 04:32", "yours: 10, others nearby: 2"), toggle = showHud)
    private data class Catch(val name: String, val at: Long)
    private data class Seen(var first: Long, var last: Long, var confirmed: Boolean, var warned: Boolean = false)

    internal const val lifetime = 360_000L
    private val pending = mutableListOf<Catch>()
    private val seen = mutableMapOf<UUID, Seen>()
    private var nearby = emptyList<Seen>()
    private var nextScan: Long? = null
    private val caps = SeaCreatureCapWatch()

    init {
        listen<FishingCatch>(GsmMod.events) { catch ->
            repeat(catch.quantity) { pending += Catch(catch.creature, catch.time) }
        }
        listen<ClientTickEvent>(GsmMod.events, handler = ::scan)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        HudManager.registerLineHud(this, display, preview = ::previewLines, lines = ::lines)
    }

    private fun lines(): List<HudLine> {
        if (!showHud.value || !GsmMod.skyBlock.inSkyBlock) return emptyList()
        val now = nowMs()
        val confirmed = nearby.count(Seen::confirmed)
        val observed = nearby.size - confirmed
        val yours = confirmed + pending.size
        val player = Minecraft.getInstance().player
        if (yours == 0 && (player == null || !hasRodInHotbar(player))) return emptyList()
        val oldestCaught = listOfNotNull(
            nearby.asSequence().filter(Seen::confirmed).minOfOrNull(Seen::first),
            pending.minOfOrNull(Catch::at),
        ).minOrNull()
        val time = if (oldestCaught != null) {
            despawnLine((oldestCaught + lifetime - now).coerceAtLeast(0))
        } else {
            val firstSeen = nearby.minOfOrNull(Seen::first) ?: return emptyList()
            HudText.line("seen for", formatDuration(now - firstSeen), HudText.AQUA)
        }
        return listOf(time, countsLine(yours, observed))
    }

    private fun previewLines(): List<HudLine> = listOf(despawnLine(272_000L), countsLine(10, 2))

    private fun despawnLine(remainingMs: Long): HudLine {
        val warningMs = (warning.value * 1_000).toLong()
        val color = if (warningMs > 0 && remainingMs <= warningMs) HudText.BAD else HudText.AQUA
        return HudText.line("despawn in", formatDuration(remainingMs + 999), color)
    }

    private fun countsLine(yours: Int, others: Int): HudLine {
        val threshold = currentThreshold()
        val othersColor = if (yours + others >= threshold) HudText.BAD else HudText.VALUE
        return HudLine(
            HudText.line("yours", yours.toString(), HudText.progressColor(yours, SeaCreatureCapWatch.PERSONAL_CAP)).spans +
                HudText.line(", others nearby", others.toString(), othersColor).spans,
        )
    }

    private fun currentThreshold(): Int = SeaCreatureCapWatch.thresholdFor(
        GsmMod.skyBlock.island,
        hub = thresholdHub.value.toInt(),
        crimsonIsle = thresholdCrimsonIsle.value.toInt(),
        crystalHollows = thresholdCrystalHollows.value.toInt(),
        galatea = thresholdGalatea.value.toInt(),
        other = thresholdOther.value.toInt(),
    )

    private fun hasRodInHotbar(player: LocalPlayer): Boolean =
        (0 until 9).any { player.inventory.getItem(it).`is`(Items.FISHING_ROD) }

    private fun scan(event: ClientTickEvent) {
        if (!GsmMod.skyBlock.inSkyBlock) {
            if (nearby.isNotEmpty() || pending.isNotEmpty() || seen.isNotEmpty()) clear()
            return
        }
        val now = nowMs()
        if (nextScan?.let { now < it } == true) return
        nextScan = now + 250
        val player = event.client.player ?: return
        val level = event.client.level ?: return
        val searchArea = AABB.ofSize(player.position(), 64.0, 64.0, 64.0)
        val entities = level.getEntitiesOfClass(LivingEntity::class.java, searchArea)
        val creatures = entities.mapNotNull { entity ->
            val name = entity.customName?.string ?: return@mapNotNull null
            val stand = entity is ArmorStand
            if (!entity.isAlive || entity.distanceToSqr(player) > 1024.0) return@mapNotNull null
            FishingParsers.creatureName(name, requireHealth = stand)?.let { Triple(entity, it, stand) }
        }
        pending.removeAll { now - it.at > 3_000 }
        seen.entries.removeAll { now - it.value.last > lifetime }
        val namedMobs = creatures.filterNot { it.third }
        val visible = creatures.mapNotNull { (entity, name, stand) ->
            val duplicatesMob = stand && namedMobs.any { (mob, mobName) ->
                name == mobName && entity.distanceToSqr(mob) <= 9.0
            }
            if (duplicatesMob) return@mapNotNull null
            val entry = seen.getOrPut(entity.uuid) { Seen(now, now, confirmed = false) }
            if (!entry.confirmed && now - entry.first <= 1_000) {
                val catchIndex = pending.indexOfFirst { it.name == name && it.at >= entry.first - 3_000 }
                if (catchIndex >= 0) {
                    entry.first = pending.removeAt(catchIndex).at
                    entry.confirmed = true
                }
            }
            entry.last = now
            entry
        }
        nearby = visible
        val threshold = currentThreshold()
        val hasRod = hasRodInHotbar(player)
        val reached = caps.update(visible.count(Seen::confirmed), visible.size, globalCap = threshold, nowMs = now, canGlobalAlert = hasRod)
        if (personalCapAlert.value && SeaCreatureCapWatch.Cap.PERSONAL in reached) capAlert("personal cap reached")
        else if (globalCapAlert.value && SeaCreatureCapWatch.Cap.GLOBAL in reached) capAlert("kill sea creatures", "${threshold}+ mobs")
        val warningMs = (warning.value * 1_000).toLong()
        if (warningMs <= 0) return
        val due = visible.filter { it.confirmed && !it.warned && it.first + lifetime - now in 1..warningMs }
        if (due.isNotEmpty()) {
            due.forEach { it.warned = true }
            ClientFeedback.sendTitle("Sea creatures despawning", "", ChatFormatting.RED)
            ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
        }
    }

    private fun capAlert(text: String, subtitle: String = "") {
        ClientFeedback.sendTitle(text.replaceFirstChar(Char::uppercaseChar), subtitle, ChatFormatting.YELLOW)
        ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value())
    }

    override fun onDisable() = clear()

    private fun clear() {
        caps.clear()
        pending.clear()
        seen.clear()
        nearby = emptyList()
        nextScan = null
    }
}

internal class SeaCreatureCapWatch {
    enum class Cap { PERSONAL, GLOBAL }

    private var personalReached = false
    private var globalReached = false
    private var lastGlobalAlertAt: Long? = null

    fun update(
        own: Int,
        total: Int,
        globalCap: Int = GLOBAL_CAP,
        nowMs: Long? = null,
        canGlobalAlert: Boolean = true,
    ): Set<Cap> {
        val personal = own >= PERSONAL_CAP
        val global = total >= globalCap
        val globalCooldownElapsed = nowMs == null || lastGlobalAlertAt == null || nowMs - lastGlobalAlertAt!! >= RE_ALERT_MS
        val fireGlobal = canGlobalAlert && global && (!globalReached || (nowMs != null && globalCooldownElapsed))
        val reached = buildSet {
            if (personal && !personalReached) add(Cap.PERSONAL)
            if (fireGlobal) add(Cap.GLOBAL)
        }
        personalReached = personal
        globalReached = global
        if (fireGlobal && nowMs != null) lastGlobalAlertAt = nowMs
        if (!global) lastGlobalAlertAt = null
        return reached
    }

    fun clear() {
        personalReached = false
        globalReached = false
        lastGlobalAlertAt = null
    }

    companion object {
        const val PERSONAL_CAP = 10
        const val GLOBAL_CAP = 60
        const val RE_ALERT_MS = 5_000L

        fun thresholdFor(
            island: SkyBlockIsland,
            hub: Int = 50,
            crimsonIsle: Int = 20,
            crystalHollows: Int = 20,
            galatea: Int = 30,
            other: Int = 50,
        ): Int = when (island) {
            SkyBlockIsland.HUB -> hub
            SkyBlockIsland.CRIMSON_ISLE -> crimsonIsle
            SkyBlockIsland.CRYSTAL_HOLLOWS -> crystalHollows
            SkyBlockIsland.GALATEA -> galatea
            else -> other
        }.coerceIn(5, 60)
    }
}
