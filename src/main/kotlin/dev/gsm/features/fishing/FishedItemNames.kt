package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.SkullTextures
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.Items
import net.minecraft.world.phys.AABB

@GsmFeature
internal object FishedItemNames : Feature(
    "fished_item_names", "Fished Item Names", "shows what you just fished above the item", Category.FISHING,
) {
    private val showBaits = toggle("show_baits", "Show Baits")

    private data class Label(val entity: ItemEntity, val text: String, val color: Int)

    private val watch = FishedItemWatch()
    private var labels = emptyList<Label>()

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun tick(client: Minecraft) {
        val player = client.player
        val level = client.level
        if (player == null || level == null || !GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island == SkyBlockIsland.THE_END ||
            !player.mainHandItem.`is`(Items.FISHING_ROD)
        ) {
            clear()
            return
        }
        val now = nowMs()
        watch.hook(player.fishing?.position(), now)
        val items = level.getEntitiesOfClass(ItemEntity::class.java, AABB.ofSize(player.position(), SCAN_SIZE, SCAN_SIZE, SCAN_SIZE)) {
            it.isAlive && player.hasLineOfSight(it)
        }
        val fished = watch.observe(items.map { FishedItemWatch.Sighting(it.id, it.position()) }, now)
        val skulls = SkyHanniRepo.skulls.value
        labels = items.filter { it.id in fished }.mapNotNull { entity ->
            val stack = entity.item
            val name = stack.hoverName.string
            val bait = FishedItemWatch.isBait(name, stack.count)
            if (bait && !showBaits.value) return@mapNotNull null
            val texture = SkullTextures.itemTextureHash(stack)
            val coins = skulls != null && COIN_SKULLS.any { skulls.matches(it, texture) }
            val color = if (bait) BAIT_COLOR else stack.hoverName.toFlatList().firstNotNullOfOrNull { it.style.color }?.value
                ?.let { it or OPAQUE } ?: DEFAULT_COLOR
            Label(entity, FishedItemWatch.label(name, stack.count, coins, bait), if (coins) COINS_COLOR else color)
        }
    }

    private fun render(event: WorldRenderEvent) {
        val shown = labels.filter { it.entity.isAlive }
        if (shown.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for (label in shown) {
                val at = label.entity.getPosition(event.tickDelta)
                WorldRenderUtil.emitDistanceText(this, camera, at.x, at.y + LABEL_HEIGHT, at.z, label.text, label.color)
            }
        }
    }

    private fun clear() {
        watch.clear()
        labels = emptyList()
    }

    private val COIN_SKULLS = listOf("COINS_1", "COINS_2")
    private const val SCAN_SIZE = 30.0
    private const val LABEL_HEIGHT = 0.8
    private const val OPAQUE = 0xFF000000.toInt()
    private const val DEFAULT_COLOR = 0xFFFFFFFF.toInt()
    private const val BAIT_COLOR = 0xFFAAAAAA.toInt()
    private const val COINS_COLOR = 0xFFFFAA00.toInt()
}
