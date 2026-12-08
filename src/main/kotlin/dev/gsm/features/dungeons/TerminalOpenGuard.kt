package dev.gsm.features.dungeons

import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.level.Level

internal class TerminalOpenGuard(private val timeoutMs: Long = TIMEOUT_MS) {
    private var waitingFor: GoldorWaypoint? = null
    private var clickedAt = 0L

    fun blocksClick(terminal: GoldorWaypoint, nowMs: Long): Boolean {
        if (waitingFor == terminal && nowMs - clickedAt < timeoutMs) return true
        waitingFor = terminal
        clickedAt = nowMs
        return false
    }

    fun release() {
        waitingFor = null
    }

    companion object {
        const val TIMEOUT_MS = 1500L
        private val refusals = setOf(
            "This Terminal has already been completed!",
            "This Terminal doesn't seem to be responsive at the moment.",
        )
        private val terminals = GoldorWaypoints.all.filter { it.kind == GoldorTaskKind.TERMINAL }

        fun isRefusal(plain: String): Boolean = plain.trim() in refusals

        fun pendingTerminal(level: Level, entity: Entity): GoldorWaypoint? {
            if (entity !is ArmorStand) return null
            val terminal = GoldorWaypoints.nearest(terminals, entity.x, entity.y, entity.z) ?: return null
            val names = level.getEntitiesOfClass(ArmorStand::class.java, terminal.labelArea) { it.hasCustomName() }
                .map { it.customName?.string.orEmpty() }
            return terminal.takeIf { isPending(names) }
        }

        fun isPending(labels: List<String>): Boolean =
            labels.any { GoldorWaypoints.labelState(GoldorTaskKind.TERMINAL, it) == GoldorLabelState.PENDING }
    }
}
