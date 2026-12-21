package dev.gsm.features.rift

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.SoundEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.rift.RiftLogic.Area
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.util.ARGB
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.monster.cubemob.Slime
import net.minecraft.world.entity.monster.spider.CaveSpider
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.phys.AABB

@GsmFeature
internal object Mirrorverse : Feature(
    "mirrorverse", "Mirrorverse", "dance room, parkour routes and crafting room mirror", Category.RIFT,
    setOf(SkyBlockIsland.RIFT), defaultEnabled = true,
) {
    private val parkourRoutes = toggle("mirrorverse_waypoints", "Parkour Routes", true)
        .describedAs("marks the lava maze, upside down and turbulator blocks")
    private val danceRoom = toggle("dance_room", "Dance Room Instructions", true)
    private val danceHud = hud("dance_hud", "Dance Room", HudBounds(x = 0f, y = 24f, anchor = HudAnchor.CENTER),
        listOf("Now: Sneak + Jump", "Next: Jump", "Then: Sneak"), toggle = danceRoom)
    private val routeColor = color("route_color", "Route Color", 0xFFFF5555.toInt(), parkourRoutes::value)
    private val craftingRoom = toggle("crafting_room", "Crafting Room Mirror", true).describedAs("boxes where the mirrored mobs really are")

    private val routes = listOf(RiftLocations.lavaMaze, RiftLocations.upsideDownParkour, RiftLocations.turbulatorParkour)
    private val danceInstructions = SkyHanniRepo.constant("DanceRoomInstructions", RiftLogic.DanceRoom::parse)
    private val danceProgress = DanceRoomProgress()
    private var ticks = 0

    @Volatile
    private var mirroredMobs = emptyList<AABB>()

    @Volatile
    private var inDanceRoom = false

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<SoundEvent>(GsmMod.events) { event ->
            if (!inDanceRoom) return@listen
            val sound = event.sound
            RiftLogic.DanceRoom.cue(sound.identifier.toString(), sound.pitch, sound.volume)?.let(danceProgress::onCue)
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearWorld() }
        HudManager.registerLineHud(this, danceHud, preview = ::dancePreviewLines) {
            val instructions = danceInstructions.value?.takeIf { inDanceRoom } ?: return@registerLineHud emptyList()
            danceProgress.lines(instructions, DANCE_LINES)
        }
    }

    override fun onDisable() = clearWorld()

    private fun dancePreviewLines(): List<HudLine> = listOf(
        DanceRoomProgress.stepLine(DanceRoomProgress.Step.NOW, "Sneak + Jump"),
        DanceRoomProgress.stepLine(DanceRoomProgress.Step.NEXT, "Jump"),
        DanceRoomProgress.stepLine(DanceRoomProgress.Step.THEN, "Sneak"),
    )

    private fun clearWorld() {
        mirroredMobs = emptyList()
        inDanceRoom = false
        danceProgress.reset()
        ticks = 0
    }

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        if (ticks++ % SCAN_INTERVAL != 0) return
        val inMirrorverse = Area.of(GsmMod.skyBlock.area) == Area.MIRRORVERSE
        val dancing = danceRoom.value && inMirrorverse && RiftLogic.DanceRoom.contains(player.x, player.y, player.z)
        if (!dancing) danceProgress.reset()
        inDanceRoom = dancing
        mirroredMobs = if (craftingRoom.value && inMirrorverse && RiftLogic.CraftingRoom.contains(player.x, player.y, player.z)) {
            scanCraftingRoom(level, player.boundingBox.inflate(CRAFTING_ROOM_RANGE))
        } else emptyList()
    }

    private fun scanCraftingRoom(level: ClientLevel, range: AABB): List<AABB> =
        level.getEntitiesOfClass(LivingEntity::class.java, range) { entity ->
            entity.isAlive && (entity is Zombie || entity is Slime || entity is CaveSpider) &&
                RiftLogic.CraftingRoom.contains(entity.x, entity.y, entity.z)
        }.mapNotNull { entity ->
            val mirrored = RiftLogic.CraftingRoom.mirroredZ(entity.z) ?: return@mapNotNull null
            entity.boundingBox.move(0.0, 0.0, mirrored - entity.z)
        }

    private fun render(event: WorldRenderEvent) {
        if (parkourRoutes.value && Area.of(GsmMod.skyBlock.area) == Area.MIRRORVERSE) renderRoutes(event)
        val mobs = mirroredMobs
        if (mobs.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context) {
            for (box in mobs) WorldRenderUtil.emitBox(this, box, MIRROR_COLOR, ColorUtil.withAlpha(MIRROR_COLOR, 0x30))
        }
    }

    private fun renderRoutes(event: WorldRenderEvent) {
        val color = ARGB.opaque(routeColor.value)
        val fill = ColorUtil.withAlpha(color, 0x50)
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for (route in routes) for (block in route) {
                if (camera.distanceToSqr(block.x + 0.5, block.y + 0.5, block.z + 0.5) > ROUTE_RANGE * ROUTE_RANGE) continue
                WorldRenderUtil.emitBlockBox(this, block.x, block.y, block.z, color, fill)
            }
        }
    }

    private const val SCAN_INTERVAL = 4
    private const val DANCE_LINES = 3
    private const val CRAFTING_ROOM_RANGE = 25.0
    private const val ROUTE_RANGE = 64.0
    private const val MIRROR_COLOR = 0xFF55FFFF.toInt()
}
