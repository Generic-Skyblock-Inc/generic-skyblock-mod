package dev.gsm.features.rift

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.rift.RiftLogic.Area
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.formatSecondsTenths
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.monster.cubemob.Slime
import kotlin.math.ceil

@GsmFeature
internal object Colosseum : Feature(
    "colosseum", "Colosseum", "bacte tentacle hits, kill zone warning and blobbercyst", Category.RIFT,
    setOf(SkyBlockIsland.RIFT), defaultEnabled = true,
) {
    private val blobbercyst = toggle("blobbercyst", "Highlight Blobbercyst", true)
    private val killZone = toggle("kill_zone", "Kill Zone Warning", true)
    private val tentacles = toggle("tentacle_hits", "Tentacle Hits", true)

    private data class TentacleView(val entity: LivingEntity, val label: String)

    private val tentacleHits = TentacleHits()
    private var bactePhase: Int? = null
    private var ticks = 0

    @Volatile
    private var killDeadlineMs: Long? = null

    @Volatile
    private var blobbercysts = emptyList<LivingEntity>()

    @Volatile
    private var tentacleViews = emptyList<TentacleView>()

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event.plain) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearWorld() }
    }

    override fun onDisable() = clearWorld()

    internal fun killZoneLines(now: Long): List<HudLine> {
        val deadline = killDeadlineMs?.takeIf { enabled && killZone.value && it > now } ?: return emptyList()
        return listOf(killZoneLine(deadline - now))
    }

    internal fun killZoneLine(leftMs: Long): HudLine = HudLine(listOf(
        HudSpan("Back to the arena ", HudText.BAD),
        HudSpan(formatSecondsTenths(leftMs), HudText.WARN),
    ))

    private fun clearWorld() {
        tentacleHits.reset()
        tentacleViews = emptyList()
        blobbercysts = emptyList()
        bactePhase = null
        killDeadlineMs = null
        ticks = 0
    }

    private fun onChat(message: String) {
        if (killZone.value) KillZoneWarning.deadlineMs(message, nowMs())?.let(::warnKillZone)
        Bacte.phase(message)?.let { bactePhase = it }
    }

    private fun warnKillZone(deadline: Long) {
        val previous = killDeadlineMs
        if (previous == null || previous <= nowMs()) {
            PopupManager.banner("get back in the arena", "kill zone", accentColor = DANGER_COLOR, durationMs = 1_500L,
                sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "rift_kill_zone", urgent = true)
        }
        killDeadlineMs = deadline
    }

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        if (ticks++ % SCAN_INTERVAL != 0) return
        val inColosseum = Area.of(GsmMod.skyBlock.area) == Area.COLOSSEUM
        blobbercysts = if (blobbercyst.value && inColosseum) {
            level.players().filter { it.isAlive && it.name.string == RiftLogic.BLOBBERCYST_NAME }
        } else emptyList()
        tentacleViews = if (tentacles.value && inColosseum) scanTentacles(level, player) else emptyList()
    }

    private fun scanTentacles(level: ClientLevel, player: LocalPlayer): List<TentacleView> {
        val slimes = level.getEntitiesOfClass(Slime::class.java, player.boundingBox.inflate(ENTITY_RANGE)) { slime ->
            slime.isAlive && slime.size in Bacte.TENTACLE_SIZES && ceil(slime.y).toInt() == Bacte.TENTACLE_FLOOR_Y
        }
        tentacleHits.retain(slimes.mapTo(HashSet()) { it.id })
        return slimes.mapNotNull { slime ->
            val hits = tentacleHits.update(slime.id, slime.hurtTime)
            if (player.hasLineOfSight(slime)) TentacleView(slime, Bacte.tentacleLabel(bactePhase, hits)) else null
        }
    }

    private fun render(event: WorldRenderEvent) {
        val cysts = blobbercysts
        val tentacleList = tentacleViews
        if (cysts.isEmpty() && tentacleList.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for (cyst in cysts) {
                if (!cyst.isAlive) continue
                WorldRenderUtil.emitBox(this, cyst.interpolatedBox(event.tickDelta, inflate = 0.05), BLOBBERCYST_COLOR,
                    ColorUtil.withAlpha(BLOBBERCYST_COLOR, 0x30))
            }
            for ((entity, label) in tentacleList) {
                if (!entity.isAlive) continue
                WorldRenderUtil.emitBox(this, entity.interpolatedBox(event.tickDelta, inflate = 0.05), DANGER_COLOR,
                    ColorUtil.withAlpha(DANGER_COLOR, 0x30))
                val position = entity.getPosition(event.tickDelta)
                WorldRenderUtil.emitDistanceText(this, camera, position.x, position.y + entity.bbHeight + 0.6, position.z, label, DANGER_COLOR)
            }
        }
    }

    private const val SCAN_INTERVAL = 4
    private const val ENTITY_RANGE = 32.0
    private const val BLOBBERCYST_COLOR = 0xFF55FF55.toInt()
    private const val DANGER_COLOR = 0xFFFF5555.toInt()
}
