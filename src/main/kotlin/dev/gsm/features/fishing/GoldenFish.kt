package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.SkullTextures
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.fishing.FishingHelpersLogic.GoldenFishStatus
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.formatDuration
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.roundToInt

@GsmFeature
internal object GoldenFish : Feature(
    "golden_fish", "Golden Fish", "golden fish timer, highlight and alerts", Category.FISHING,
) {
    private val timer = toggle("golden_fish_timer", "Golden Fish Timer", true)
    private val highlight = toggle("golden_fish_highlight", "Highlight Golden Fish", true)
    private val goldfinLevel = slider("goldfin_level", "Goldfin Level", 0.0, 0.0..10.0)
    private val spawnAlert = toggle("golden_fish_spawn_alert", "Spawn Alert", true)
    private val throwWarning = toggle("throw_warning", "Recast Warning", true)
    private val throwWarningSeconds = slider("throw_warning_seconds", "Recast Warning (s)", 20.0, 0.0..60.0)
    private val display = hud("golden_fish_hud", "Golden Fish Timer", HudBounds(x = -8f, y = 94f, anchor = HudAnchor.TOP_RIGHT), listOf(
        "Can spawn in: 03:20", "Last throw: 00:40 (02:20 left)", "Last Golden Fish: 09:12 ago",
    ))

    private val goldenFish = FishingHelpersLogic.GoldenFishTimer()
    private val sighting = GoldenFishSighting()
    private var entity: ArmorStand? = null
    private var lavaHookId: Int? = null
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || !onCrimsonIsle()) return@listen
            val message = FishingHelpersLogic.goldenFishMessage(event.plain) ?: return@listen
            goldenFish.message(message, nowMs())
            if (message == FishingHelpersLogic.GoldenFishMessage.SPAWN && spawnAlert.value) {
                ClientFeedback.sendTitle("Golden Fish", "spawned")
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            }
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerTextHud(this, display, "Golden Fish", ::lines)
    }

    override fun onDisable() = clear()

    private fun onCrimsonIsle() = GsmMod.skyBlock.island == SkyBlockIsland.CRIMSON_ISLE

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        val now = nowMs()
        val scan = ticks++ % SCAN_TICKS == 0
        if (!onCrimsonIsle() || !(timer.value || highlight.value || throwWarning.value)) return
        val hook = player.fishing?.takeIf { it.isAlive }
        if (hook == null) lavaHookId = null
        if (hook != null && hook.isInLava && hook.id != lavaHookId) {
            lavaHookId = hook.id
            goldenFish.rodInLava(now)
        }
        goldenFish.tick(now)
        if (scan) track(level, player.position(), now)
        if (throwWarning.value && goldenFish.throwWarningDue(now, (throwWarningSeconds.value * 1_000).toLong())) {
            ClientFeedback.sendTitle("cast your rod again")
            ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
        }
    }

    private fun track(level: ClientLevel, position: Vec3, now: Long) {
        val skulls = if (highlight.value) SkyHanniRepo.skulls.value else null
        if (skulls == null) {
            sighting.clear()
            entity = null
            return
        }
        val candidates = level.getEntitiesOfClass(ArmorStand::class.java, AABB.ofSize(position, SCAN_SIZE, SCAN_SIZE, SCAN_SIZE)) { stand ->
            stand.isAlive && skulls.matches(SKULL, SkullTextures.headTextureHash(stand))
        }
        val spawnedAt = goldenFish.lastSpawnAt.takeIf { goldenFish.status(now, 0) is GoldenFishStatus.Spawned }
        val id = sighting.observe(candidates.map { it.id }, now, spawnedAt)
        entity = candidates.firstOrNull { it.id == id }
    }

    private fun lines(): List<String> {
        if (!timer.value || !onCrimsonIsle()) return emptyList()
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
                    val pull = if (status.interactions >= FishingHelpersLogic.GOLDEN_FISH_MAX_INTERACTIONS) ", PULL" else ""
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

    private fun render(event: WorldRenderEvent) {
        val fish = entity?.takeIf { it.isAlive && highlight.value && onCrimsonIsle() } ?: return
        val status = goldenFish.status(nowMs(), 0) as? GoldenFishStatus.Spawned ?: return
        val camera = WorldRenderUtil.cameraPos(event.context)
        val box = fish.interpolatedBox(event.tickDelta, inflate = 0.1)
        val pull = status.interactions >= FishingHelpersLogic.GOLDEN_FISH_MAX_INTERACTIONS
        val color = if (pull) PULL_COLOR else COLOR
        val label = "Golden Fish ${status.interactions}/${FishingHelpersLogic.GOLDEN_FISH_MAX_INTERACTIONS}" +
            (if (pull) " PULL" else "") + ", ${formatDuration(status.despawnMillis + 999)}"
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitBox(this, box, color, ColorUtil.withAlpha(color, 0x40))
            WorldRenderUtil.emitDistanceText(this, camera, (box.minX + box.maxX) / 2, box.maxY + 0.5, (box.minZ + box.maxZ) / 2,
                label, color, maxDistanceSq = LABEL_RANGE * LABEL_RANGE)
        }
    }

    private fun clear() {
        lavaHookId = null
        goldenFish.reset()
        sighting.clear()
        entity = null
        ticks = 0
    }

    private const val SCAN_TICKS = 5
    private const val SCAN_SIZE = 64.0
    private const val LABEL_RANGE = 24.0
    private const val SKULL = "GOLDEN_FISH"
    private const val COLOR = 0xFFFFAA00.toInt()
    private const val PULL_COLOR = 0xFF55FF55.toInt()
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
