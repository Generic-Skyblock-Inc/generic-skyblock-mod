package dev.gsm.features.crimson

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
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB

@GsmFeature
internal object Ashfang : Feature(
    "ashfang", "Ashfang", "freeze and reset timers, soul and orb highlights", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.CRIMSON_ISLE), defaultEnabled = true,
) {
    private const val SCAN_RANGE = 64.0
    private const val SCAN_INTERVAL = 5
    private const val SOUL_HEAD_HEIGHT = 1.6
    private const val SOUL_SIZE = 0.7
    private const val ORB_RADIUS = 3.5
    private const val ORB_SEGMENTS = 40
    private const val LABEL_HEIGHT = 2.6
    private const val LABEL_RANGE = 15.0
    private val ORB_RING_HEIGHTS = listOf(-2.0, 2.5)

    private val freezeTimer = toggle("ashfang_freeze", "Freeze Timer", true).describedAs("cryogenic blast freeze countdown")
    private val resetTimer = toggle("ashfang_reset", "Next Reset Timer", true).describedAs("counts down to the next ashfang reset")
    private val ashfangHud = hud(
        "ashfang_hud", "Ashfang HUD", HudBounds(x = 0f, y = 24f, anchor = HudAnchor.CENTER),
        listOf("Ashfang freeze: 2.4s", "Ashfang reset: 31.7s"),
        onToggle = { on ->
            freezeTimer.value = on
            resetTimer.value = on
        },
        visibleWhen = { freezeTimer.value || resetTimer.value },
    )
    private val blazingSouls = toggle("ashfang_blazing_souls", "Blazing Soul Highlight", true)
    private val gravityOrbs = toggle("ashfang_gravity_orbs", "Gravity Orb Highlight", true)

    private val timers = AshfangTimers()
    private val seenFollowers = mutableSetOf<Int>()
    private var scanDelay = 0

    @Volatile
    private var objects = emptyList<Pair<ArmorStand, AshfangObject>>()

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) timers.onChat(event.plain, nowMs()) }
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderObjects)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, ashfangHud, everyFrame = true, preview = ::previewLines) {
            timers.hudLines(nowMs(), freezeTimer.value, resetTimer.value)
        }
    }

    override fun onDisable() = clear()

    private fun previewLines(): List<HudLine> = listOf(AshfangTimers.freezeLine(2_400), AshfangTimers.resetLine(31_700))

    private fun clear() {
        timers.clear()
        seenFollowers.clear()
        scanDelay = 0
        objects = emptyList()
    }

    private fun onTick(event: ClientTickEvent) {
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        if (scanDelay-- > 0) return
        scanDelay = SCAN_INTERVAL - 1
        val area = AABB.ofSize(player.position(), 2 * SCAN_RANGE, 2 * SCAN_RANGE, 2 * SCAN_RANGE)
        if (resetTimer.value) scanFollowers(level, player, area)
        objects = findObjects(level, area)
    }

    private fun scanFollowers(level: ClientLevel, player: LocalPlayer, area: AABB) {
        val now = nowMs()
        val mobs = level.getEntitiesOfClass(ArmorStand::class.java, area) { stand ->
            stand.hasCustomName() && stand.distanceToSqr(player) <= SCAN_RANGE * SCAN_RANGE &&
                AshfangTimers.isAshfangMob(stand.customName?.string.orEmpty())
        }
        if (mobs.isEmpty()) timers.onAshfangGone()
        for (mob in mobs) if (seenFollowers.add(mob.id)) timers.onFollowerSeen(now)
        seenFollowers.retainAll(mobs.map { it.id }.toSet())
    }

    private fun findObjects(level: ClientLevel, area: AABB): List<Pair<ArmorStand, AshfangObject>> {
        val shown = buildSet {
            if (blazingSouls.value) add(AshfangObject.BLAZING_SOUL)
            if (gravityOrbs.value) add(AshfangObject.GRAVITY_ORB)
        }
        if (shown.isEmpty()) return emptyList()
        val skulls = SkyHanniRepo.skulls.value ?: return emptyList()
        return level.getEntitiesOfClass(ArmorStand::class.java, area) { it.isAlive }.mapNotNull { stand ->
            AshfangObject.of(skulls, SkullTextures.headTextureHash(stand))?.takeIf { it in shown }?.let { stand to it }
        }
    }

    private fun renderObjects(event: WorldRenderEvent) {
        val current = objects
        if (current.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for ((stand, kind) in current) {
                if (!stand.isAlive) continue
                val position = stand.getPosition(event.tickDelta)
                val color = kind.color
                when (kind) {
                    AshfangObject.BLAZING_SOUL -> WorldRenderUtil.emitBox(this,
                        AABB.ofSize(position.add(0.0, SOUL_HEAD_HEIGHT, 0.0), SOUL_SIZE, SOUL_SIZE, SOUL_SIZE), color,
                        ColorUtil.withAlpha(color, 0x60))
                    AshfangObject.GRAVITY_ORB -> for (height in ORB_RING_HEIGHTS) {
                        WorldRenderUtil.emitCircle(this, position.x, position.y + height, position.z, ORB_RADIUS, ORB_SEGMENTS, color)
                    }
                }
                WorldRenderUtil.emitDistanceText(this, camera, position.x, position.y + LABEL_HEIGHT, position.z, kind.label, color,
                    maxDistanceSq = LABEL_RANGE * LABEL_RANGE)
            }
        }
    }
}

internal enum class AshfangObject(val skullKey: String, val label: String, val color: Int) {
    BLAZING_SOUL("ASHFANG_BLAZING_SOUL", "Blazing Soul", 0xFFFFAA00.toInt()),
    GRAVITY_ORB("ASHFANG_GRAVITY_ORB", "Gravity Orb", 0xFFAA00AA.toInt());

    companion object {
        fun of(skulls: SkullTextures, textureHash: String?): AshfangObject? =
            entries.firstOrNull { skulls.matches(it.skullKey, textureHash) }
    }
}
