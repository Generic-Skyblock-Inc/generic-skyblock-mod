package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.repo.SkullTextures
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.util.ARGB
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.cubemob.Slime
import net.minecraft.world.item.Items
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

internal object CrimsonHelpers : Feature(
    "crimson_helpers", "Crimson Helpers", "small crimson isle helpers", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.CRIMSON_ISLE), defaultEnabled = true,
) {
    private const val SCAN_RANGE = 64.0
    private const val ENTITY_SCAN_INTERVAL = 5

    private val matriarchHelper = group("Matriarch") {
        toggle("matriarch_helper", "Heavy pearl highlight", true)
    }
    private val matriarchLine = group("Matriarch") { toggle("matriarch_line", "Line through pearls", true) }
    private val pearlColor = group("Matriarch") { color("pearl_color", "Pearl color", 0xFF7EFF29.toInt()) }
    private val lineColor = group("Matriarch") { color("pearl_line_color", "Line color", 0xFFA326FF.toInt()) }
    private val ashfangFreeze = group("Ashfang") {
        toggle("ashfang_freeze", "Freeze timer", true).describedAs("cryogenic blast freeze countdown")
    }
    private val ashfangReset = group("Ashfang") {
        toggle("ashfang_reset", "Next reset timer", true).describedAs("counts down to the next ashfang reset")
    }
    private val ashfangHud = group("Ashfang") {
        hud("ashfang_hud", "Ashfang HUD", HudBounds(x = 8f, y = 160f), listOf("Ashfang freeze: 2.4s", "Ashfang reset: 31.7s"))
    }
    private val blazingSouls = group("Ashfang") { toggle("ashfang_blazing_souls", "Blazing soul highlight", true) }
    private val gravityOrbs = group("Ashfang") { toggle("ashfang_gravity_orbs", "Gravity orb highlight", true) }
    private val reputationHelper = group("Reputation") {
        toggle("reputation_helper", "Reputation helper", false).describedAs("reputation and daily quest status from the tab list")
    }
    private val reputationHud = group("Reputation") {
        hud("reputation_hud", "Reputation HUD", HudBounds(x = 8f, y = 200f), listOf(
            "Barbarian Reputation: 19,130", "Quests ready: 2/5", "Rescue Mission: ready", "Slugfish: todo",
        ))
    }

    private val ashfang = AshfangTimers()
    private val reputation = ReputationTracker()
    private val seenAshfangMobs = mutableSetOf<Int>()
    private var entityScanDelay = 0

    @Volatile
    private var pearls = emptyList<Slime>()

    @Volatile
    private var ashfangObjects = emptyList<Pair<ArmorStand, AshfangObject>>()

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<TabListUpdateEvent>(GsmMod.events) { reputation.updateTab(it.lines) }
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderPearls)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderAshfangObjects)
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            clearWorld()
            reputation.reset()
        }
        HudManager.registerTextHud(this, ashfangHud) { ashfang.hudLines(nowMs(), ashfangFreeze.value, ashfangReset.value) }
        HudManager.registerTextHud(this, reputationHud, title = "Reputation") {
            if (reputationHelper.value) reputation.hudLines() else emptyList()
        }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island == SkyBlockIsland.CRIMSON_ISLE) reputation.updateTab(GsmMod.skyBlock.tabLines)
    }

    override fun onDisable() {
        clearWorld()
        reputation.reset()
    }

    private fun clearWorld() {
        ashfang.clear()
        seenAshfangMobs.clear()
        entityScanDelay = 0
        pearls = emptyList()
        ashfangObjects = emptyList()
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        ashfang.onChat(event.plain, nowMs())
        reputation.onChat(event.plain)
    }

    private fun onTick(event: ClientTickEvent) {
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        if (entityScanDelay-- > 0) return
        entityScanDelay = ENTITY_SCAN_INTERVAL - 1
        val area = AABB.ofSize(player.position(), 2 * SCAN_RANGE, 2 * SCAN_RANGE, 2 * SCAN_RANGE)
        pearls = if (matriarchHelper.value && GsmMod.skyBlock.area == MatriarchPearls.AREA) findPearls(level, area) else emptyList()
        if (ashfangReset.value) scanAshfang(level, player, area)
        ashfangObjects = findAshfangObjects(level, area)
    }

    private fun findAshfangObjects(level: ClientLevel, area: AABB): List<Pair<ArmorStand, AshfangObject>> {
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

    private fun findPearls(level: ClientLevel, area: AABB): List<Slime> {
        val slimes = level.getEntitiesOfClass(Slime::class.java, area) { it.isAlive }
        if (slimes.isEmpty()) return emptyList()
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, area) { it.getItemBySlot(EquipmentSlot.HEAD).`is`(Items.PLAYER_HEAD) }
        val found = slimes.filter { slime -> stands.any { it.boundingBox.intersects(slime.boundingBox) } }
        return MatriarchPearls.route(found) { it.y }
    }

    private fun scanAshfang(level: ClientLevel, player: LocalPlayer, area: AABB) {
        val now = nowMs()
        val mobs = level.getEntitiesOfClass(ArmorStand::class.java, area) { stand ->
            stand.hasCustomName() && stand.distanceToSqr(player) <= SCAN_RANGE * SCAN_RANGE &&
                AshfangTimers.isAshfangMob(stand.customName?.string.orEmpty())
        }
        if (mobs.isEmpty()) ashfang.onAshfangGone()
        for (mob in mobs) if (seenAshfangMobs.add(mob.id)) ashfang.onFollowerSeen(now)
        seenAshfangMobs.retainAll(mobs.map { it.id }.toSet())
    }

    private fun renderAshfangObjects(event: WorldRenderEvent) {
        val current = ashfangObjects
        if (current.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context, throughWalls = true) {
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

    private fun renderPearls(event: WorldRenderEvent) {
        val current = pearls
        if (current.isEmpty()) return
        val player = Minecraft.getInstance().player ?: return
        val fill = ARGB.opaque(pearlColor.value)
        val line = ARGB.opaque(lineColor.value)
        WorldRenderUtil.drawGizmos(event.context, throughWalls = true) {
            val points = mutableListOf<Vec3>(player.getEyePosition(event.tickDelta))
            for (slime in current) {
                if (!slime.isAlive) continue
                val position = slime.getPosition(event.tickDelta)
                WorldRenderUtil.emitBox(this, slime.boundingBox.move(position.subtract(slime.position())).inflate(1.0), fill,
                    ColorUtil.withAlpha(fill, 0x72))
                points += position.add(0.0, MatriarchPearls.PEARL_HEIGHT, 0.0)
            }
            if (matriarchLine.value) WorldRenderUtil.emitPolyline(this, points, line, lineWidth = 3f)
        }
    }

    private const val SOUL_HEAD_HEIGHT = 1.6
    private const val SOUL_SIZE = 0.7
    private const val ORB_RADIUS = 3.5
    private const val ORB_SEGMENTS = 40
    private const val LABEL_HEIGHT = 2.6
    private const val LABEL_RANGE = 15.0
    private val ORB_RING_HEIGHTS = listOf(-2.0, 2.5)
}

internal enum class AshfangObject(val skullKey: String, val label: String, val color: Int) {
    BLAZING_SOUL("ASHFANG_BLAZING_SOUL", "Blazing Soul", 0xFFFFAA00.toInt()),
    GRAVITY_ORB("ASHFANG_GRAVITY_ORB", "Gravity Orb", 0xFFAA00AA.toInt());

    companion object {
        fun of(skulls: SkullTextures, textureHash: String?): AshfangObject? =
            entries.firstOrNull { skulls.matches(it.skullKey, textureHash) }
    }
}
