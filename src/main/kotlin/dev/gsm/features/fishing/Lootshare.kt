package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.chat.StyledLine
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.sqrt

@GsmFeature
internal object LootshareRange : Feature(
    "lootshare_range", "Lootshare Range", "30 block range around rare sea creatures", Category.FISHING,
) {
    private val inRangeColor = color("in_range_color", "In Range Color", 0xC055FF55.toInt())
    private val outOfRangeColor = color("out_of_range_color", "Out of Range Color", 0xC0FFFFFF.toInt())

    private val tracker = LootshareCircles()
    private var circles = emptyList<LootshareCircles.Circle>()
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { if (ticks++ % SCAN_TICKS == 0) scan(it.client) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun scan(client: Minecraft) {
        val player = client.player
        val level = client.level
        if (player == null || level == null || !GsmMod.skyBlock.inSkyBlock) {
            clear()
            return
        }
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, AABB.ofSize(player.position(), SCAN_SIZE, SCAN_SIZE, SCAN_SIZE)) {
            it.isAlive && it.hasCustomName()
        }
        val sightings = stands.mapNotNull { stand ->
            val plate = stand.customName?.string?.let(FishingParsers::nameplate) ?: return@mapNotNull null
            if (plate.health == null || plate.health <= 0 || !FishingParsers.isRareCreature(plate.creature)) return@mapNotNull null
            LootshareCircles.Sighting(stand.id, stand.position(), player.hasLineOfSight(stand))
        }
        circles = tracker.observe(sightings, player.position(), nowMs())
    }

    private fun render(event: WorldRenderEvent) {
        if (circles.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context) {
            for (circle in circles) {
                val color = if (circle.inRange) inRangeColor.value else outOfRangeColor.value
                for (height in RING_HEIGHTS) {
                    val radius = sqrt(LootshareCircles.RANGE * LootshareCircles.RANGE - height * height)
                    WorldRenderUtil.emitCircle(this, circle.center.x, circle.center.y + height, circle.center.z, radius, RING_SEGMENTS, color)
                }
            }
        }
    }

    private fun clear() {
        tracker.clear()
        circles = emptyList()
    }

    private const val SCAN_TICKS = 5
    private const val SCAN_SIZE = 96.0
    private const val RING_SEGMENTS = 64
    private val RING_HEIGHTS = listOf(-20.0, -10.0, 0.0, 10.0, 20.0)
}

internal class LootshareCircles {
    data class Sighting(val id: Int, val position: Vec3, val visible: Boolean)

    data class Circle(val center: Vec3, val inRange: Boolean)

    private val lastVisible = mutableMapOf<Int, Long>()

    fun observe(rareSightings: List<Sighting>, player: Vec3, now: Long): List<Circle> {
        lastVisible.keys.retainAll(rareSightings.mapTo(HashSet(), Sighting::id))
        for (sighting in rareSightings) if (sighting.visible) lastVisible[sighting.id] = now
        val circles = mutableListOf<Circle>()
        for (sighting in rareSightings) {
            val seenAt = lastVisible[sighting.id] ?: continue
            if (now - seenAt > VISIBLE_GRACE_MILLIS) continue
            val crowded = circles.count { it.center.closerThan(sighting.position, MERGE_DISTANCE) } >= MAX_OVERLAPPING
            if (crowded) continue
            circles += Circle(sighting.position, sighting.position.closerThan(player, RANGE))
        }
        return circles
    }

    fun clear() = lastVisible.clear()

    companion object {
        const val RANGE = 30.0
        private const val VISIBLE_GRACE_MILLIS = 1_000L
        private const val MERGE_DISTANCE = 10.0
        private const val MAX_OVERLAPPING = 2
    }
}

internal class LootshareMessage(val heading: Component, val loot: Component?, val player: Component?)

internal object LootshareChat {
    private val pattern = Regex(
        """^\s*(?<heading>LOOT SHARE)!?(?: You received (?:an? )?(?<loot>.+?) (?:for assisting|from) (?:\[[^\]]+] )?(?<player>\w{1,16})(?: catching .+)?!)?""",
    )

    fun parse(message: Component): LootshareMessage? {
        val line = StyledLine.of(message)
        val groups = pattern.find(line.text)?.groups ?: return null
        val heading = groups["heading"] ?: return null
        return LootshareMessage(
            heading = line.slice(heading.range),
            loot = groups["loot"]?.takeUnless { it.value == UNNAMED_LOOT }?.let { line.slice(it.range) },
            player = groups["player"]?.let { line.slice(it.range) },
        )
    }

    private const val UNNAMED_LOOT = "loot"
}
