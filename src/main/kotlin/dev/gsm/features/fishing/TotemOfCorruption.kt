package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticleSpawnCheck
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.fishing.FishingHelpersLogic.Totem
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.sqrt

@GsmFeature
internal object TotemOfCorruption : Feature(
    "totem_of_corruption", "Totem of Corruption", "totem timer, range and expiry warning", Category.FISHING,
) {
    private val overlay = group("HUD & Alerts") { toggle("totem_overlay", "Totem Overlay", true) }
    private val display = group("HUD & Alerts") {
        hud("totem_hud", "Totem of Corruption", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT),
            listOf("totem: 02:30, Steve"), toggle = overlay)
    }
    private val ownOnly = group("HUD & Alerts") { toggle("totem_own_only", "Only Your Totems") }
    private val maxDistance = group("HUD & Alerts") { slider("totem_max_distance", "Overlay Distance", 16.0, 1.0..100.0) }
    private val warningSeconds = group("HUD & Alerts") { slider("totem_warning_seconds", "Expiry Warning (s)", 10.0, 0.0..60.0) }
    private val range = group("Range & Visuals") { toggle("totem_range", "Show Totem Range", true) }
    private val rangeColor = group("Range & Visuals") { color("totem_color", "Totem Range Color", 0xC0AA00AA.toInt(), { range.value }) }
    private val hideParticles = group("Range & Visuals") { toggle("totem_hide_particles", "Hide Totem Particles") }

    private val warnings = FishingHelpersLogic.TotemWarnings()
    private var totems = emptyList<TotemSighting>()
    private var ticks = 0

    private data class TotemSighting(val totem: Totem, val stand: ArmorStand, val expiresAt: Long) {
        val center: Vec3 get() = stand.position().add(0.0, 1.0, 0.0)

        fun active(now: Long): Boolean = stand.isAlive && expiresAt > now
    }

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        listen<ParticleSpawnCheck>(GsmMod.events, handler = ::hideParticle)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, display, preview = { listOf(totemLine(150_000L, "Steve")) }, lines = ::lines)
    }

    override fun onDisable() = clear()

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        if (++ticks % SCAN_TICKS == 0) scan(level, player.position(), player.gameProfile.name(), nowMs())
    }

    private fun scan(level: ClientLevel, position: Vec3, playerName: String, now: Long) {
        val warnMillis = (warningSeconds.value * 1_000).toLong()
        if (!overlay.value && !range.value && !hideParticles.value && warnMillis <= 0) {
            totems = emptyList()
            warnings.clear()
            return
        }
        val stands = level.getEntitiesOfClass(ArmorStand::class.java,
            AABB.ofSize(position, SCAN_SIZE, SCAN_SIZE, SCAN_SIZE)) { it.isAlive && it.hasCustomName() }
        val labels = stands.mapNotNull { stand -> stand.customName?.string?.let { stand to it } }
        val previous = totems.associateBy { it.totem.id }
        val sightings = labels.filter { (_, name) -> FishingHelpersLogic.isTotem(name) }.mapNotNull { (stand, _) ->
            val nearby = labels.filter { (other, _) -> other.distanceTo(stand) <= FishingHelpersLogic.TOTEM_LABEL_RANGE }
            val remaining = nearby.firstNotNullOfOrNull { FishingHelpersLogic.totemRemainingMillis(it.second) } ?: return@mapNotNull null
            val owner = nearby.firstNotNullOfOrNull { FishingHelpersLogic.totemOwner(it.second) } ?: return@mapNotNull null
            val distance = stand.position().distanceTo(position)
            if (distance > FishingHelpersLogic.TOTEM_SCAN_RANGE) return@mapNotNull null
            val unchanged = previous[stand.uuid]?.takeIf { it.totem.remainingMillis == remaining }
            val expiresAt = unchanged?.expiresAt ?: (now + remaining)
            TotemSighting(Totem(stand.uuid, distance, remaining, owner), stand, expiresAt)
        }.filter { !ownOnly.value || it.totem.owner.equals(playerName, true) }
        totems = sightings
        val due = warnings.due(sightings.map(TotemSighting::totem), warnMillis, maxDistance.value)
        if (due.isNotEmpty()) {
            ClientFeedback.sendTitle("Totem expiring", "", ChatFormatting.RED)
            ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
        }
    }

    private fun lines(): List<HudLine> {
        if (!overlay.value) return emptyList()
        val playerName = Minecraft.getInstance().player?.gameProfile?.name()
        val now = nowMs()
        val active = totems.filter { it.active(now) }.map { it.totem.copy(remainingMillis = it.expiresAt - now) }
        val totem = FishingHelpersLogic.shownTotem(active, playerName, maxDistance.value) ?: return emptyList()
        return listOf(totemLine(totem.remainingMillis, totem.owner))
    }

    private fun totemLine(remainingMs: Long, owner: String): HudLine {
        val warnMs = (warningSeconds.value * 1_000).toLong()
        val color = if (warnMs > 0 && remainingMs <= warnMs) HudText.BAD else HudText.AQUA
        return HudLine(HudText.line("totem", formatDuration(remainingMs + 999), color).spans + HudSpan(", $owner", HudText.MUTED))
    }

    private fun render(event: WorldRenderEvent) {
        if (!range.value) return
        val now = nowMs()
        val ranges = totems.filter { it.active(now) }
        if (ranges.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context) {
            val color = rangeColor.value
            for (sighting in ranges) {
                val center = sighting.center
                for (height in RING_HEIGHTS) {
                    val radius = sqrt(FishingHelpersLogic.TOTEM_RADIUS * FishingHelpersLogic.TOTEM_RADIUS - height * height)
                    WorldRenderUtil.emitCircle(this, center.x, center.y + height, center.z, radius, RING_SEGMENTS, color)
                }
            }
        }
    }

    private fun hideParticle(check: ParticleSpawnCheck) {
        if (!hideParticles.value || check.particle.type != ParticleTypes.WITCH || totems.isEmpty()) return
        val position = Vec3(check.x, check.y, check.z)
        val now = nowMs()
        if (totems.any { it.active(now) && it.center.closerThan(position, PARTICLE_RANGE) }) check.cancel()
    }

    private fun clear() {
        warnings.clear()
        totems = emptyList()
        ticks = 0
    }

    private const val SCAN_TICKS = 20
    private const val SCAN_SIZE = FishingHelpersLogic.TOTEM_SCAN_RANGE * 2
    private const val PARTICLE_RANGE = 4.5
    private const val RING_SEGMENTS = 48
    private val RING_HEIGHTS = listOf(-12.0, -6.0, 0.0, 6.0, 12.0)
}
