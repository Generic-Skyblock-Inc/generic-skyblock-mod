package dev.gsm.features.rift

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.rift.RiftLogic.Area
import dev.gsm.features.rift.RiftLogic.TextSegment
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ColorUtil
import dev.gsm.util.WaypointMarks
import dev.gsm.util.WaypointMarks.Mark
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Style
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.PlayerTeam
import org.slf4j.LoggerFactory
import java.util.Optional

@GsmFeature
internal object StillgoreChateau : Feature(
    "stillgore_chateau", "Stillgore Château", "blood effigies, mania floor, low health and splatter hearts", Category.RIFT,
    setOf(SkyBlockIsland.RIFT), defaultEnabled = true,
) {
    private val effigies = group("Combat & Effigies") { toggle("effigy_waypoints", "Blood Effigy Waypoints", true) }
    private val healing = group("Combat & Effigies") { toggle("healing_alert", "Low Health Alert", true) }
    private val healingThreshold = group("Combat & Effigies") {
        slider("healing_threshold", "Alert Below (hearts)", 4.0, 1.0..20.0, healing::value)
    }
    private val splatterHearts = group("Combat & Effigies") { toggle("splatter_hearts", "Splatter Hearts", true) }
    private val maniaFloor = group("Mania") {
        toggle("mania_floor", "Mania Floor Check", true).describedAs("shows if youre on green terracotta")
    }
    private val maniaHud = group("Mania") {
        hud("mania_hud", "Mania Floor", HudBounds(x = 0f, y = 24f, anchor = HudAnchor.CENTER),
            listOf("Mania: on green"), toggle = maniaFloor)
    }

    private val logger = LoggerFactory.getLogger("GSM Stillgore Chateau")
    private val particleTap = ParticlePacketTap(logger, "splatter heart")
    private val hearts = SplatterHearts()
    private var lowHealth = false
    private var ticks = 0

    @Volatile
    private var effigyMarks = emptyList<Mark>()

    @Volatile
    private var maniaSafe: Boolean? = null

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ScoreboardUpdateEvent>(GsmMod.events) { event ->
            if (effigies.value && inChateau() && event.lines.any(RiftLogic::isEffigyLine)) readEffigies()
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearWorld() }
        HudManager.registerLineHud(this, maniaHud, preview = { listOf(maniaLine(safe = true)) }) {
            listOfNotNull(maniaSafe?.let(::maniaLine))
        }
    }

    override fun onEnable() {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island != SkyBlockIsland.RIFT) return
        if (effigies.value && inChateau() && GsmMod.skyBlock.scoreboardLines.any(RiftLogic::isEffigyLine)) readEffigies()
    }

    override fun onDisable() = clearWorld()

    private fun maniaLine(safe: Boolean): HudLine =
        if (safe) HudText.line("Mania", "On green", HudText.GOOD) else HudText.line("Mania", "Get on green!", HudText.BAD)

    private fun inChateau(): Boolean = Area.of(GsmMod.skyBlock.area) == Area.STILLGORE_CHATEAU

    private fun clearWorld() {
        particleTap.detach()
        hearts.reset()
        effigyMarks = emptyList()
        maniaSafe = null
        lowHealth = false
        ticks = 0
    }

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        if (ticks++ % SCAN_INTERVAL != 0) return
        val inChateau = inChateau()
        if (!inChateau) effigyMarks = emptyList()
        if (splatterHearts.value) startParticleTap(client, level) else particleTap.detach()
        maniaSafe = if (maniaFloor.value && inChateau) {
            val maniaNearby = level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(MANIA_RANGE)) { stand ->
                stand.customName?.string?.contains(RiftLogic.MANIA_TAG) == true
            }.isNotEmpty()
            if (maniaNearby) level.getBlockState(player.blockPosition().below()).`is`(Blocks.DYED_TERRACOTTA.green()) else null
        } else null
        checkHealth(player.health, inChateau)
    }

    private fun checkHealth(health: Float, inChateau: Boolean) {
        val low = healing.value && inChateau && RiftLogic.needsHealing(health, healingThreshold.value)
        if (low && !lowHealth) {
            PopupManager.banner("HEAL NOW!", "low health", accentColor = HEAL_COLOR, sound = SoundEvents.NOTE_BLOCK_PLING.value(),
                tag = "rift_heal", urgent = true)
        }
        lowHealth = low
    }

    private fun startParticleTap(client: Minecraft, level: ClientLevel) {
        particleTap.attach(client) { packet, isCurrent ->
            if (packet.particle.type != ParticleTypes.HEART || packet.count != SplatterHearts.PARTICLE_COUNT || !stillParticle(packet)) {
                return@attach
            }
            val point = ParticlePoint(packet.x, packet.y, packet.z)
            client.execute {
                if (client.level !== level || !isCurrent() || !enabled || GsmMod.skyBlock.island != SkyBlockIsland.RIFT) return@execute
                if (splatterHearts.value && inChateau()) hearts.onHeart(point, nowMs())
            }
        }
    }

    private fun stillParticle(packet: ClientboundLevelParticlesPacket): Boolean {
        //? if >=26.3 {
        /*return packet.xMaxSpeed == 0f && packet.yMaxSpeed == 0f && packet.zMaxSpeed == 0f
        *///?} else {
        return packet.maxSpeed == 0f
        //?}
    }

    private fun readEffigies() {
        val level = Minecraft.getInstance().level ?: return
        val player = Minecraft.getInstance().player ?: return
        val scoreboard = level.scoreboard
        val color = scoreboard.getPlayersTeam(player.scoreboardName)?.color?.orElse(null)
        val objective = color?.let { scoreboard.getDisplayObjective(it.displaySlot()) }
            ?: scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR) ?: return
        val line = scoreboard.listPlayerScores(objective).asSequence()
            .map { PlayerTeam.formatNameForTeam(scoreboard.getPlayersTeam(it.owner()), it.ownerName()) }
            .firstOrNull { RiftLogic.isEffigyLine(it.string) } ?: return
        val segments = mutableListOf<TextSegment>()
        line.visit({ style, text ->
            segments += TextSegment(text, style.color?.value)
            Optional.empty<Unit>()
        }, Style.EMPTY)
        val states = RiftLogic.effigyStates(segments) ?: return
        effigyMarks = RiftLogic.standingEffigies(states).map { Mark(it, "Effigy", EFFIGY_COLOR) }
    }

    private fun render(event: WorldRenderEvent) {
        if (effigies.value && inChateau()) {
            WaypointMarks.render(event, effigyMarks, WaypointMarks.Style.BOX, beacon = true)
        }
        val heartPoints = if (splatterHearts.value) hearts.visible(nowMs()) else emptySet()
        if (heartPoints.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context) {
            for (heart in heartPoints) {
                val box = AABB(heart.x - 0.5, heart.y + 0.3, heart.z - 0.5, heart.x + 0.5, heart.y + 1.3, heart.z + 0.5)
                WorldRenderUtil.emitBox(this, box, DANGER_COLOR, ColorUtil.withAlpha(DANGER_COLOR, 0x40))
            }
        }
    }

    private const val SCAN_INTERVAL = 4
    private const val MANIA_RANGE = 16.0
    private const val EFFIGY_COLOR = 0xFFFF5555.toInt()
    private const val HEAL_COLOR = 0xFFAA0000.toInt()
    private const val DANGER_COLOR = 0xFFFF5555.toInt()
}
