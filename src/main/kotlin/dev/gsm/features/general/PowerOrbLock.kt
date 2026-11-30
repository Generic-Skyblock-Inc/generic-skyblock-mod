package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.BlockInteractEvent
import dev.gsm.core.event.ItemUseEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.AABB

internal object PowerOrbLock : Feature(
    "power_orb_lock", "Power Orb Lock", "stops placing a power orb while a same or better one covers you", Category.GENERAL,
) {
    private val minSeconds = slider("min_seconds", "allow replacing below seconds", 10.0, 0.0..60.0)
        .describedAs("sneak to place anyway")
    private var lastFeedbackAt: Long? = null

    init {
        listen<BlockInteractEvent>(GsmMod.events) { event -> if (blocks(event.player, event.hand)) event.cancel() }
        listen<ItemUseEvent>(GsmMod.events) { event -> if (blocks(event.player, event.hand)) event.cancel() }
    }

    private fun blocks(player: Player, hand: InteractionHand): Boolean {
        if (!GsmMod.skyBlock.inSkyBlock || player.isShiftKeyDown) return false
        val held = PowerOrbLockLogic.orbForItem(SkyBlockItemUtil.metadata(player.getItemInHand(hand)).id) ?: return false
        val stands = player.level().getEntitiesOfClass(ArmorStand::class.java,
            AABB.ofSize(player.position(), SCAN_SIZE, SCAN_SIZE, SCAN_SIZE)) { it.isAlive && it.customName != null }
        val active = stands.mapNotNull { stand ->
            val timed = DeployablesLogic.timedName(stripFormatting(stand.customName?.string.orEmpty())) ?: return@mapNotNull null
            DeployableSighting(timed.kind, timed.seconds, stand.position().distanceTo(player.position()))
        }
        val covering = PowerOrbLockLogic.covering(held, active, minSeconds.value.toInt()) ?: return false
        val now = nowMs()
        if (lastFeedbackAt.let { it == null || now - it >= FEEDBACK_INTERVAL_MS }) {
            lastFeedbackAt = now
            ClientFeedback.sendActionbar("${covering.kind.label.lowercase()} active for ${covering.secondsLeft}s, sneak to place anyway")
            ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_BASS.value(), volume = 0.35f, pitch = 0.9f)
        }
        return true
    }

    private const val SCAN_SIZE = 44.0
    private const val FEEDBACK_INTERVAL_MS = 1_000L
}

internal object PowerOrbLockLogic {
    private val orbItems = mapOf(
        "RADIANT_POWER_ORB" to DeployableKind.RADIANT,
        "MANA_FLUX_POWER_ORB" to DeployableKind.MANA_FLUX,
        "OVERFLUX_POWER_ORB" to DeployableKind.OVERFLUX,
        "PLASMAFLUX_POWER_ORB" to DeployableKind.PLASMAFLUX,
    )

    fun orbForItem(id: String?): DeployableKind? = id?.let(orbItems::get)

    fun covering(held: DeployableKind, active: List<DeployableSighting>, minSeconds: Int): DeployableSighting? = active
        .filter { it.kind.group == DeployableGroup.POWER_ORB && it.kind.tier >= held.tier }
        .filter { it.secondsLeft >= minSeconds && it.distance <= it.kind.range }
        .maxByOrNull { it.secondsLeft }
}
