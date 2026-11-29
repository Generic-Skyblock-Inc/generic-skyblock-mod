package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB
import java.util.UUID

internal object BarnTimer : Feature(
    "barn_timer", "Barn Timer", "times nearby sea creatures", Category.FISHING,
) {
    private val warning = slider("warning_seconds", "Despawn warning (s)", 10.0, 0.0..60.0)
    private val display = hud("timer", "Barn timer", HudBounds(x = 0f, y = 16f, anchor = HudAnchor.TOP_CENTER), listOf("Time left: 04:32", "Caught: 10", "Nearby: 2"))
    private data class Catch(val name: String, val at: Long)
    private data class Seen(var first: Long, var last: Long, var confirmed: Boolean, var warned: Boolean = false)

    internal const val lifetime = 360_000L
    private val pending = mutableListOf<Catch>()
    private val seen = mutableMapOf<UUID, Seen>()
    private var nearby = emptyList<Seen>()
    private var nextScan: Long? = null

    init {
        listen<FishingCatch>(GsmMod.events) { catch ->
            repeat(catch.quantity) { pending += Catch(catch.creature, catch.time) }
        }
        listen<ClientTickEvent>(GsmMod.events, handler = ::scan)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        HudManager.registerTextHud(this, display) {
            val confirmed = nearby.count(Seen::confirmed) + pending.size
            val observed = nearby.size - nearby.count(Seen::confirmed)
            val oldestCaught = listOfNotNull(
                nearby.asSequence().filter(Seen::confirmed).minOfOrNull(Seen::first),
                pending.minOfOrNull(Catch::at),
            ).minOrNull()
            val time = if (oldestCaught != null) {
                "Time left: ${formatDuration(oldestCaught + lifetime - nowMs() + 999)}"
            } else {
                val firstSeen = nearby.minOfOrNull(Seen::first) ?: return@registerTextHud emptyList()
                "Seen for: ${formatDuration(nowMs() - firstSeen)}"
            }
            listOf(time, "Caught: $confirmed", "Nearby: $observed")
        }
    }

    private fun scan(event: ClientTickEvent) {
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
        val due = visible.filter { it.confirmed && !it.warned && it.first + lifetime - now <= warning.value * 1000 }
        if (due.isNotEmpty()) {
            due.forEach { it.warned = true }
            ClientFeedback.sendTitle("Sea creatures despawning")
            ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
        }
    }

    override fun onDisable() = clear()

    private fun clear() {
        pending.clear()
        seen.clear()
        nearby = emptyList()
        nextScan = null
    }
}
