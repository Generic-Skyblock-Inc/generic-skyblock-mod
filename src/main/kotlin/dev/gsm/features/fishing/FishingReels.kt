package dev.gsm.features.fishing

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.projectile.FishingHook

internal object OwnBobber {
    private const val TAG_RANGE = 1.5

    fun cue(level: ClientLevel, player: LocalPlayer, hook: FishingHook): BobberCue? =
        level.getEntitiesOfClass(ArmorStand::class.java, hook.boundingBox.inflate(TAG_RANGE)) { it.isAlive && it.hasCustomName() }
            .mapNotNull { stand -> stand.customName?.string?.let(BobberCue::parse)?.let { stand to it } }
            .filter { (stand, _) -> player.hasLineOfSight(stand) }
            .minByOrNull { (stand, _) -> stand.distanceToSqr(hook) }?.second

    fun inLiquid(hook: FishingHook?): Boolean = hook != null && hook.isAlive && (hook.isInWater || hook.isInLava)
}

internal class ReelWatch {
    private var hookId: Int? = null
    private var biteAt: Long? = null

    fun update(hook: Int?, bite: Boolean, now: Long): Boolean {
        if (hook != null && hook == hookId) {
            if (bite) biteAt = now
            return false
        }
        val reeled = hookId != null && biteAt?.let { now - it <= REEL_WINDOW_MS } == true
        hookId = hook
        biteAt = if (hook != null && bite) now else null
        return reeled
    }

    fun clear() {
        hookId = null
        biteAt = null
    }

    private companion object {
        const val REEL_WINDOW_MS = 1_500L
    }
}

internal sealed interface ReelResult {
    data class Treasure(val tier: TreasureTier) : ReelResult
    data object Other : ReelResult
}

internal class ReelClassifier {
    private val reels = ArrayDeque<Long>()
    private var treasure: Pair<Long, TreasureTier>? = null

    fun treasure(tier: TreasureTier, now: Long) {
        treasure = now to tier
    }

    fun reeled(now: Long) {
        reels.addLast(now)
    }

    fun resolve(now: Long): List<ReelResult> = buildList {
        while (reels.isNotEmpty() && now - reels.first() >= SETTLE_MS) {
            val reelAt = reels.removeFirst()
            val match = treasure?.takeIf { (at, _) -> at - reelAt in -MATCH_BEFORE_MS..SETTLE_MS }
            if (match != null) {
                treasure = null
                add(ReelResult.Treasure(match.second))
            } else {
                add(ReelResult.Other)
            }
        }
    }

    fun clear() {
        reels.clear()
        treasure = null
    }

    private companion object {
        const val SETTLE_MS = 500L
        const val MATCH_BEFORE_MS = 1_500L
    }
}
