package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.NameTagRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.player.Player
import java.util.TreeMap

@GsmFeature
internal object TeammateNameTags : Feature(
    "teammate_name_tags", "Class Name Tags", "colors teammate tags by class", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS),
) {
    private val classPrefix = toggle("class_prefix", "Class letter")
    private var source: Map<String, DungeonClass>? = null
    private var prefixed = false
    private var classes: Map<String, DungeonClass> = emptyMap()
    private val tags = HashMap<String, Component>()

    init {
        listen<NameTagRenderEvent>(GsmMod.events, handler = ::rewrite)
    }

    private fun rewrite(event: NameTagRenderEvent) {
        val player = event.entity as? Player ?: return
        val teammates = DungeonState.teammates
        if (teammates.isEmpty()) return
        val prefix = classPrefix.value
        if (teammates !== source || prefix != prefixed) {
            source = teammates
            prefixed = prefix
            classes = TeammateTagLogic.byName(teammates)
            tags.clear()
        }
        val name = player.scoreboardName
        val tag = tags[name] ?: classes[name]?.let { TeammateTagLogic.tag(name, it, prefix) }?.also { tags[name] = it }
        tag?.let(event::replace)
    }
}

internal object TeammateTagLogic {
    fun byName(teammates: Map<String, DungeonClass>): Map<String, DungeonClass> =
        TreeMap<String, DungeonClass>(String.CASE_INSENSITIVE_ORDER).apply { putAll(teammates) }

    fun tag(name: String, dungeonClass: DungeonClass, classPrefix: Boolean): Component {
        val text = if (classPrefix) "[${dungeonClass.name.first()}] $name" else name
        return Component.literal(text).withColor(dungeonClass.color)
    }
}
