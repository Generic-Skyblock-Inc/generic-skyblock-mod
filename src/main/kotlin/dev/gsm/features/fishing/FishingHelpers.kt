package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticleSpawnCheck
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.repo.SkullTextures
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.fishing.FishingHelpersLogic.GoldenFishStatus
import dev.gsm.features.fishing.FishingHelpersLogic.Totem
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal object FishingHelpers : Feature(
    "fishing_helpers", "Fishing Helpers", "small fishing helpers", Category.FISHING,
) {
    private val geyserBox = group("Geyser") {
        toggle("geyser_box", "Geyser box", true).describedAs("marks the geyser on crimson isle")
    }
    private val geyserOnlyFishing = group("Geyser") { toggle("geyser_only_fishing", "Only while fishing") }
    private val geyserColor = group("Geyser") { color("geyser_color", "Geyser box color", 0x60FF5500) }
    private val hideGeyserParticles = group("Geyser") {
        toggle("hide_geyser_particles", "Hide geyser particles").describedAs("hides the clouds while your bobber is in the geyser")
    }

    private val goldenFishTimer = group("Golden Fish") { toggle("golden_fish_timer", "Golden Fish timer", true) }
    private val goldenFishHighlight = group("Golden Fish") {
        toggle("golden_fish_highlight", "Highlight Golden Fish", true).describedAs("boxes the fish with its catch progress")
    }
    private val goldfinLevel = group("Golden Fish") { slider("goldfin_level", "Goldfin attribute level", 0.0, 0.0..10.0) }
    private val throwWarning = group("Golden Fish") { toggle("throw_warning", "Throw rod warning", true) }
    private val throwWarningSeconds = group("Golden Fish") { slider("throw_warning_seconds", "Warn before timeout (s)", 20.0, 0.0..60.0) }
    private val goldenFishHud = group("Golden Fish") {
        hud("golden_fish_hud", "Golden Fish timer", HudBounds(x = 8f, y = 120f), listOf(
            "Can spawn in: 03:20", "Last throw: 00:40 (02:20 left)", "Last Golden Fish: 09:12 ago",
        ))
    }

    private val totemOverlay = group("Totem of Corruption") { toggle("totem_overlay", "Totem overlay", true) }
    private val totemOwnOnly = group("Totem of Corruption") { toggle("totem_own_only", "Only own totems") }
    private val totemMaxDistance = group("Totem of Corruption") { slider("totem_max_distance", "Overlay distance", 16.0, 1.0..100.0) }
    private val totemRange = group("Totem of Corruption") { toggle("totem_range", "Show totem range", true) }
    private val totemColor = group("Totem of Corruption") { color("totem_color", "Totem range color", 0xC0AA00AA.toInt()) }
    private val totemWarningSeconds = group("Totem of Corruption") { slider("totem_warning_seconds", "Expiry warning (s)", 10.0, 0.0..60.0) }
    private val totemHud = group("Totem of Corruption") {
        hud("totem_hud", "Totem of Corruption", HudBounds(x = 8f, y = 160f), listOf("Remaining: 02:30", "Owner: Steve"))
    }

    private val logger = LoggerFactory.getLogger("GSM Fishing Helpers")
    private val particleTap = ParticlePacketTap(logger, "geyser")
    private val goldenFish = FishingHelpersLogic.GoldenFishTimer()
    private val goldenFishSighting = GoldenFishSighting()
    private var goldenFishEntity: ArmorStand? = null
    private val totemWarnings = FishingHelpersLogic.TotemWarnings()
    private var geyser: Vec3? = null
    private var lavaHookId: Int? = null
    private var totems = emptyList<TotemSighting>()
    private var ticks = 0

    private data class TotemSighting(val totem: Totem, val center: Vec3)

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || GsmMod.skyBlock.island != SkyBlockIsland.CRIMSON_ISLE) return@listen
            FishingHelpersLogic.goldenFishMessage(event.plain)?.let { goldenFish.message(it, nowMs()) }
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        listen<ParticleSpawnCheck>(GsmMod.events, handler = ::hideGeyserParticle)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerTextHud(this, goldenFishHud, "Golden Fish", ::goldenFishLines)
        HudManager.registerTextHud(this, totemHud, "Totem of Corruption", ::totemLines)
    }

    override fun onDisable() = clear()

    private fun onCrimsonIsle() = GsmMod.skyBlock.island == SkyBlockIsland.CRIMSON_ISLE

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        val now = nowMs()
        if ((geyserBox.value || hideGeyserParticles.value) && onCrimsonIsle()) startParticleTap(client, level) else stopParticleTap()
        if (goldenFishTimer.value && onCrimsonIsle()) {
            val hook = player.fishing
            if (hook != null && hook.isInLava && hook.id != lavaHookId) {
                lavaHookId = hook.id
                goldenFish.rodInLava(now)
            }
            goldenFish.tick(now)
            if (ticks % GOLDEN_FISH_SCAN_TICKS == 0) trackGoldenFish(level, player.position(), now)
            if (throwWarning.value && goldenFish.throwWarningDue(now, (throwWarningSeconds.value * 1_000).toLong())) {
                ClientFeedback.sendTitle("Throw your rod!")
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            }
        }
        if (++ticks % TOTEM_SCAN_TICKS == 0) scanTotems(level, player.position(), player.gameProfile.name())
    }

    private fun trackGoldenFish(level: ClientLevel, position: Vec3, now: Long) {
        val skulls = if (goldenFishHighlight.value) SkyHanniRepo.skulls.value else null
        if (skulls == null) {
            goldenFishSighting.clear()
            goldenFishEntity = null
            return
        }
        val candidates = level.getEntitiesOfClass(ArmorStand::class.java, AABB.ofSize(position, GOLDEN_FISH_SCAN_SIZE,
            GOLDEN_FISH_SCAN_SIZE, GOLDEN_FISH_SCAN_SIZE)) { stand ->
            stand.isAlive && skulls.matches(GOLDEN_FISH_SKULL, SkullTextures.headTextureHash(stand))
        }
        val spawnedAt = goldenFish.lastSpawnAt.takeIf { goldenFish.status(now, 0) is GoldenFishStatus.Spawned }
        val id = goldenFishSighting.observe(candidates.map { it.id }, now, spawnedAt)
        goldenFishEntity = candidates.firstOrNull { it.id == id }
    }

    private fun scanTotems(level: ClientLevel, position: Vec3, playerName: String) {
        if (!totemOverlay.value && !totemRange.value) {
            totems = emptyList()
            return
        }
        val stands = level.getEntitiesOfClass(ArmorStand::class.java,
            AABB.ofSize(position, SCAN_SIZE, SCAN_SIZE, SCAN_SIZE))
        val labels = stands.mapNotNull { stand -> stand.customName?.string?.let { stand to it } }
        val sightings = labels.filter { (_, name) -> FishingHelpersLogic.isTotem(name) }.mapNotNull { (stand, _) ->
            val nearby = labels.filter { (other, _) -> other.distanceTo(stand) <= FishingHelpersLogic.TOTEM_LABEL_RANGE }
            val remaining = nearby.firstNotNullOfOrNull { FishingHelpersLogic.totemRemainingMillis(it.second) } ?: return@mapNotNull null
            val owner = nearby.firstNotNullOfOrNull { FishingHelpersLogic.totemOwner(it.second) } ?: return@mapNotNull null
            val distance = stand.position().distanceTo(position)
            if (distance > FishingHelpersLogic.TOTEM_SCAN_RANGE) return@mapNotNull null
            TotemSighting(Totem(stand.uuid, distance, remaining, owner), stand.position().add(0.0, 1.0, 0.0))
        }.filter { !totemOwnOnly.value || it.totem.owner.equals(playerName, true) }
        totems = sightings
        val warnMillis = (totemWarningSeconds.value * 1_000).toLong()
        val due = totemWarnings.due(sightings.map(TotemSighting::totem), warnMillis, totemMaxDistance.value)
        if (totemOverlay.value && due.isNotEmpty()) {
            ClientFeedback.sendTitle("Totem of Corruption", "About to expire")
            ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
        }
    }

    private fun goldenFishLines(): List<String> {
        if (!goldenFishTimer.value || !onCrimsonIsle()) return emptyList()
        val now = nowMs()
        val status = goldenFish.status(now, goldfinLevel.value.roundToInt())
        if (status == GoldenFishStatus.NotFishing && Minecraft.getInstance().player?.fishing == null) return emptyList()
        return buildList {
            when (status) {
                GoldenFishStatus.NotFishing -> add("Cast into lava to start")
                is GoldenFishStatus.Cooldown -> add("Can spawn in: ${formatDuration(status.remainingMillis + 999)}")
                is GoldenFishStatus.Possible -> {
                    add("Can spawn since: ${formatDuration(status.sinceMillis)}")
                    add("Chance: ${(status.chance * 100).roundToInt()}%")
                }
                is GoldenFishStatus.Spawned -> {
                    val pull = if (status.interactions >= FishingHelpersLogic.GOLDEN_FISH_MAX_INTERACTIONS) " · PULL" else ""
                    add("Spawned: ${status.interactions}/${FishingHelpersLogic.GOLDEN_FISH_MAX_INTERACTIONS}$pull")
                    add("Despawns in: ${formatDuration(status.despawnMillis + 999)}")
                }
            }
            val thrown = goldenFish.lastThrowAt
            val expires = goldenFish.throwExpiresInMillis(now)
            if (thrown != null && expires != null) {
                add("Last throw: ${formatDuration(now - thrown)} (${formatDuration(expires + 999)} left)")
            }
            goldenFish.lastSpawnAt?.let { add("Last Golden Fish: ${formatDuration(now - it)} ago") }
        }
    }

    private fun totemLines(): List<String> {
        if (!totemOverlay.value) return emptyList()
        val playerName = Minecraft.getInstance().player?.gameProfile?.name()
        val totem = FishingHelpersLogic.shownTotem(totems.map(TotemSighting::totem), playerName, totemMaxDistance.value)
            ?: return emptyList()
        return listOf("Remaining: ${formatDuration(totem.remainingMillis)}", "Owner: ${totem.owner}")
    }

    private fun render(event: WorldRenderEvent) {
        val camera = WorldRenderUtil.cameraPos(event.context)
        val geyserCenter = geyser?.takeIf { geyserBox.value && onCrimsonIsle() && showGeyser(camera) }
        val ranges = if (totemRange.value) totems else emptyList()
        renderGoldenFish(event, camera)
        if (geyserCenter == null && ranges.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context, throughWalls = false) {
            if (geyserCenter != null) {
                val color = geyserColor.value
                val half = FishingHelpersLogic.GEYSER_HALF_WIDTH
                val surface = FishingHelpersLogic.GEYSER_SURFACE_Y
                val box = AABB(geyserCenter.x - half, surface - 0.1, geyserCenter.z - half,
                    geyserCenter.x + half, surface - 0.09, geyserCenter.z + half)
                WorldRenderUtil.emitBox(this, box, color or OPAQUE, color)
            }
            val color = totemColor.value
            for (sighting in ranges) {
                val center = sighting.center
                for (height in RING_HEIGHTS) {
                    val radius = sqrt(FishingHelpersLogic.TOTEM_RADIUS * FishingHelpersLogic.TOTEM_RADIUS - height * height)
                    WorldRenderUtil.emitCircle(this, center.x, center.y + height, center.z, radius, RING_SEGMENTS, color)
                }
            }
        }
    }

    private fun renderGoldenFish(event: WorldRenderEvent, camera: Vec3) {
        val fish = goldenFishEntity?.takeIf { it.isAlive && goldenFishHighlight.value && onCrimsonIsle() } ?: return
        val status = goldenFish.status(nowMs(), 0) as? GoldenFishStatus.Spawned ?: return
        val box = fish.interpolatedBox(event.tickDelta, inflate = 0.1)
        val pull = status.interactions >= FishingHelpersLogic.GOLDEN_FISH_MAX_INTERACTIONS
        val color = if (pull) GOLDEN_FISH_PULL_COLOR else GOLDEN_FISH_COLOR
        val label = "Golden Fish ${status.interactions}/${FishingHelpersLogic.GOLDEN_FISH_MAX_INTERACTIONS}" +
            (if (pull) " PULL" else "") + " · ${formatDuration(status.despawnMillis + 999)}"
        WorldRenderUtil.drawGizmos(event.context, throughWalls = true) {
            WorldRenderUtil.emitBox(this, box, color, ColorUtil.withAlpha(color, 0x40))
            WorldRenderUtil.emitDistanceText(this, camera, (box.minX + box.maxX) / 2, box.maxY + 0.5, (box.minZ + box.maxZ) / 2,
                label, color, maxDistanceSq = GOLDEN_FISH_LABEL_RANGE * GOLDEN_FISH_LABEL_RANGE)
        }
    }

    private fun hideGeyserParticle(check: ParticleSpawnCheck) {
        if (!hideGeyserParticles.value || check.particle.type != ParticleTypes.CLOUD) return
        if (!onCrimsonIsle() || GsmMod.skyBlock.area != FishingHelpersLogic.GEYSER_AREA) return
        val center = geyser ?: return
        val bobber = Minecraft.getInstance().player?.fishing?.position() ?: return
        if (FishingHelpersLogic.hidesGeyserParticle(center, bobber, Vec3(check.x, check.y, check.z))) check.cancel()
    }

    private fun showGeyser(camera: Vec3): Boolean {
        val center = geyser ?: return false
        val dx = center.x - camera.x
        val dz = center.z - camera.z
        if (dx * dx + dz * dz > FishingHelpersLogic.GEYSER_RENDER_RANGE * FishingHelpersLogic.GEYSER_RENDER_RANGE) return false
        return !geyserOnlyFishing.value || Minecraft.getInstance().player?.fishing != null
    }

    private fun startParticleTap(client: Minecraft, level: ClientLevel) {
        particleTap.attach(client) { packet, isCurrent ->
            //? if >=26.3 {
            /*val speed = packet.xMaxSpeed
            *///?} else {
            val speed = packet.maxSpeed
            //?}
            if (packet.particle.type == ParticleTypes.CLOUD &&
                FishingHelpersLogic.isGeyserParticle(packet.count, speed, packet.xDist, packet.yDist, packet.zDist)
            ) {
                val position = Vec3(packet.x, packet.y, packet.z)
                client.execute {
                    if (client.level === level && isCurrent() && GsmMod.skyBlock.area == FishingHelpersLogic.GEYSER_AREA) geyser = position
                }
            }
        }
    }

    private fun stopParticleTap() = particleTap.detach()

    private fun clear() {
        stopParticleTap()
        geyser = null
        lavaHookId = null
        goldenFish.reset()
        goldenFishSighting.clear()
        goldenFishEntity = null
        totemWarnings.clear()
        totems = emptyList()
        ticks = 0
    }

    private const val TOTEM_SCAN_TICKS = 20
    private const val GOLDEN_FISH_SCAN_TICKS = 5
    private const val GOLDEN_FISH_SCAN_SIZE = 64.0
    private const val GOLDEN_FISH_LABEL_RANGE = 24.0
    private const val GOLDEN_FISH_SKULL = "GOLDEN_FISH"
    private const val GOLDEN_FISH_COLOR = 0xFFFFAA00.toInt()
    private const val GOLDEN_FISH_PULL_COLOR = 0xFF55FF55.toInt()
    private const val SCAN_SIZE = FishingHelpersLogic.TOTEM_SCAN_RANGE * 2
    private const val RING_SEGMENTS = 48
    private const val OPAQUE = 0xFF000000.toInt()
    private val RING_HEIGHTS = listOf(-12.0, -6.0, 0.0, 6.0, 12.0)
}

internal class GoldenFishSighting {
    private val firstSeen = mutableMapOf<Int, Long>()
    private var tracked: Int? = null

    fun observe(candidates: Collection<Int>, now: Long, spawnedAt: Long?): Int? {
        firstSeen.keys.retainAll(candidates.toSet())
        for (id in candidates) firstSeen.putIfAbsent(id, now)
        if (spawnedAt == null) {
            tracked = null
            return null
        }
        tracked = tracked?.takeIf { it in firstSeen } ?: firstSeen.entries
            .filter { (_, seenAt) -> abs(seenAt - spawnedAt) <= MATCH_WINDOW_MILLIS }
            .maxByOrNull { (_, seenAt) -> seenAt }?.key
        return tracked
    }

    fun clear() {
        firstSeen.clear()
        tracked = null
    }

    private companion object {
        const val MATCH_WINDOW_MILLIS = 10_000L
    }
}
