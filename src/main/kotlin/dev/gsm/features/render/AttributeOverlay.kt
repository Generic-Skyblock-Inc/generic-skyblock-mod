package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.HotbarSlotRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.util.DeadlineRegex
import dev.gsm.util.TimedMatch
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.core.component.DataComponentMap
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.ItemStack
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.util.WeakHashMap

@GsmFeature
internal object AttributeOverlay : Feature(
    "attribute_overlay", "Attribute Overlay", "show attributes on item slots", Category.RENDER,
) {
    private val minimumLevel = slider("minimum_level", "minimum level", 1.0, 1.0..10.0)
    private val scale = slider("scale", "text scale", 0.57, 0.4..0.8)
    private val rollColors = toggle("good_roll_colors", "color good rolls", true)
    private val goodRolls = SkyHanniRepo.constant("AttributeGoodRolls", AttributeOverlayLogic.GoodRolls::parse)
    private val cache = WeakHashMap<ItemStack, Cached>()

    private class Cached(
        val components: DataComponentMap,
        val rolls: AttributeOverlayLogic.GoodRolls?,
        val badges: List<AttributeOverlayLogic.Attribute>,
        val quality: Map<String, AttributeOverlayLogic.Roll>,
    )

    init {
        listen<ContainerRenderEvent>(GsmMod.events, priority = -100, handler = ::render)
        listen<HotbarSlotRenderEvent.After>(GsmMod.events, priority = -100) { event ->
            renderSlot(event.graphics, event.x, event.y, event.stack)
        }
    }

    override fun onDisable() = cache.clear()

    private fun render(event: ContainerRenderEvent) {
        for (slot in event.screen.menu.slots) {
            if (!slot.isActive || !slot.hasItem()) continue
            renderSlot(event.graphics, slotScreenX(event.screen, slot), slotScreenY(event.screen, slot), slot.item)
        }
    }

    private fun renderSlot(graphics: GuiGraphicsExtractor, x: Int, y: Int, stack: ItemStack) {
        if (stack.isEmpty) return
        val rolls = if (rollColors.value) goodRolls.value else null
        val cached = attributes(stack, rolls)
        val badges = AttributeOverlayLogic.badges(cached.badges, minimumLevel.value.toInt())
        if (badges.isEmpty()) return
        drawBadges(graphics, x, y, badges, cached.quality, scale.value.toFloat())
    }

    private fun attributes(stack: ItemStack, rolls: AttributeOverlayLogic.GoodRolls?): Cached {
        val components = stack.components
        cache[stack]?.takeIf { it.components == components && it.rolls === rolls }?.let { return it }
        val custom = stack.get(DataComponents.CUSTOM_DATA)?.copyTag()
        val levels = custom?.getCompound("attributes")?.orElse(null)
        val parsed = levels?.keySet()?.associateWith { levels.getInt(it).orElse(0) }.orEmpty()
        val attributes = AttributeOverlayLogic.attributes(parsed)
        val quality = rolls?.quality(custom?.getString("id")?.orElse(null), attributes.map { it.key }).orEmpty()
        return Cached(stack.immutableComponents(), rolls, attributes, quality).also { cache[stack] = it }
    }

    private fun drawBadges(
        graphics: GuiGraphicsExtractor, x: Int, y: Int, badges: List<AttributeOverlayLogic.Attribute>,
        quality: Map<String, AttributeOverlayLogic.Roll>, scale: Float,
    ) {
        val font = Minecraft.getInstance().font
        val widest = badges.maxOf { font.width(it.shortName) + font.width(it.level.toString()) + 1 }
        val textHeight = font.lineHeight + 1
        val fittedScale = minOf(scale, 15f / widest, 16f / (textHeight * badges.size))
        val lineHeight = textHeight * fittedScale
        val pose = graphics.pose()
        graphics.enableScissor(x, y, x + 16, y + 16)
        try {
            for ((index, badge) in badges.withIndex()) {
                pose.pushMatrix()
                try {
                    pose.translate(x + 1f, y + 16f - (badges.size - index) * lineHeight)
                    pose.scale(fittedScale, fittedScale)
                    graphics.text(font, badge.shortName, 0, 0, nameColor(quality[badge.key]), true)
                    graphics.text(font, badge.level.toString(), font.width(badge.shortName), 0, LEVEL_COLOR, true)
                } finally {
                    pose.popMatrix()
                }
            }
        } finally {
            graphics.disableScissor()
        }
    }

    private fun nameColor(roll: AttributeOverlayLogic.Roll?): Int = when (roll) {
        AttributeOverlayLogic.Roll.GOOD -> GOOD_ROLL_COLOR
        AttributeOverlayLogic.Roll.PARTIAL -> PARTIAL_ROLL_COLOR
        null -> NAME_COLOR
    }

    private const val NAME_COLOR = 0xFF55FFFF.toInt()
    private const val GOOD_ROLL_COLOR = 0xFFFFFF55.toInt()
    private const val PARTIAL_ROLL_COLOR = 0xFF55FF55.toInt()
    private const val LEVEL_COLOR = 0xFF55FF55.toInt()
}

internal object AttributeOverlayLogic {
    data class Attribute(val key: String, val shortName: String, val level: Int)

    enum class Roll { GOOD, PARTIAL }

    class GoodRolls private constructor(private val items: List<Item>) {
        private class Item(val pattern: Regex, val pairs: List<Set<String>>)

        private val disabled = mutableSetOf<Item>()
        private val itemsById = object : LinkedHashMap<String, Item?>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Item?>): Boolean = size > MAX_CACHED_IDS
        }

        fun disabledPatterns(): List<String> = disabled.map { it.pattern.pattern }

        fun quality(itemId: String?, attributeKeys: Collection<String>): Map<String, Roll> {
            val id = itemId ?: return emptyMap()
            val item = itemFor(id) ?: return emptyMap()
            val keys = attributeKeys.map { it.lowercase() }.toSet()
            if (item.pairs.any { it == keys }) return keys.associateWith { Roll.GOOD }
            val wanted = item.pairs.flatten().toSet()
            return keys.filter { it in wanted }.associateWith { Roll.PARTIAL }
        }

        private fun itemFor(id: String): Item? {
            if (id in itemsById) return itemsById[id]
            return firstMatch(id).also { itemsById[id] = it }
        }

        private fun firstMatch(id: String): Item? {
            for (item in items) {
                if (item in disabled) continue
                when (DeadlineRegex.matches(item.pattern, id, MATCH_TIMEOUT_NANOS)) {
                    TimedMatch.MATCHED -> return item
                    TimedMatch.NOT_MATCHED -> Unit
                    TimedMatch.TIMED_OUT -> {
                        disabled += item
                        logger.warn("Attribute good roll pattern /{}/ took too long to match and was turned off", item.pattern.pattern)
                    }
                }
            }
            return null
        }

        @Serializable
        private data class ItemJson(val regex: String, val list: List<List<String>>)

        @Serializable
        private data class RollsJson(@SerialName("good_rolls") val goodRolls: Map<String, ItemJson>)

        companion object {
            private const val MAX_CACHED_IDS = 1024
            private const val MATCH_TIMEOUT_NANOS = 2_000_000L
            private val logger = LoggerFactory.getLogger(GoodRolls::class.java)

            fun parse(content: String): GoodRolls {
                val items = SkyHanniRepo.json.decodeFromString<RollsJson>(content).goodRolls.values.map { item ->
                    Item(Regex(item.regex), item.list.map { pair -> pair.map { it.lowercase() }.toSet() }.filter { it.size == 2 })
                }
                require(items.isNotEmpty()) { "No attribute good rolls" }
                return GoodRolls(items)
            }
        }
    }

    const val MAX_SHOWN = 2

    private val shortNames = mapOf(
        "arachno" to "AR", "attack_speed" to "AS", "blazing" to "BL", "combo" to "CO", "elite" to "EL", "ender" to "EN",
        "ignition" to "IG", "life_recovery" to "LR", "mana_steal" to "MS", "midas_touch" to "MT", "undead" to "UN",
        "warrior" to "WA", "deadeye" to "DE", "arachno_resistance" to "AR", "blazing_resistance" to "BR", "breeze" to "BZ",
        "dominance" to "DO", "ender_resistance" to "ER", "experience" to "EX", "fortitude" to "FO", "life_regeneration" to "LR",
        "lifeline" to "LL", "magic_find" to "MF", "mana_pool" to "MP", "mana_regeneration" to "MR", "mending" to "VI",
        "speed" to "SP", "undead_resistance" to "UR", "veteran" to "VE", "blazing_fortune" to "BF",
        "fishing_experience" to "FE", "infection" to "IN", "double_hook" to "DH", "fisherman" to "FM",
        "fishing_speed" to "FS", "hunter" to "HU", "trophy_hunter" to "TH",
    )

    fun shortName(key: String): String = shortNames[key.lowercase()] ?: "??"

    fun attributes(levels: Map<String, Int>): List<Attribute> = levels
        .filterValues { it > 0 }
        .map { (key, level) -> Attribute(key.lowercase(), shortName(key), level) }
        .sortedBy(Attribute::key)

    fun badges(attributes: List<Attribute>, minimumLevel: Int): List<Attribute> {
        if (attributes.size !in 1..MAX_SHOWN) return emptyList()
        return attributes.filter { it.level >= minimumLevel }
    }
}
