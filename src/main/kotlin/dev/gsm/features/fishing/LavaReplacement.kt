package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import net.minecraft.client.Minecraft

internal enum class LavaIsland(val label: String, val island: SkyBlockIsland) {
    CRIMSON_ISLE("crimson isle", SkyBlockIsland.CRIMSON_ISLE),
    KUUDRA("kuudra", SkyBlockIsland.KUUDRA),
    DUNGEONS("dungeons", SkyBlockIsland.CATACOMBS),
    ;

    companion object {
        fun replaces(inSkyBlock: Boolean, island: SkyBlockIsland, selected: Set<String>): Boolean =
            inSkyBlock && entries.any { it.island == island && it.label in selected }
    }
}

@GsmFeature
internal object LavaReplacement : Feature(
    "lava_replacement", "Lava Replacement", "renders lava as water", Category.FISHING,
    LavaIsland.entries.mapTo(mutableSetOf()) { it.island },
) {
    private val replacedIslands = multiSelect("islands", "Islands", LavaIsland.entries.map { it.label }, setOf(LavaIsland.CRIMSON_ISLE.label))
    private val hideFog = toggle("hide_lava_fog", "Hide Lava Fog", true)
    private val tint = toggle("tint", "Tint Water Color")
    private val tintColor = color("tint_color", "Tint Color", 0xFF3F76E4.toInt(), { tint.value })

    init {
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = {
            enabled || LavaReplacementModels.hideFog || LavaReplacementModels.model != null
        }) { update(it.client) }
    }

    override fun onDisable() = update(Minecraft.getInstance())

    private fun update(client: Minecraft) {
        val active = enabled && LavaIsland.replaces(GsmMod.skyBlock.inSkyBlock, GsmMod.skyBlock.island, replacedIslands.value)
        LavaReplacementModels.hideFog = active && hideFog.value
        val model = if (active) LavaModel(tintColor.value.takeIf { tint.value }) else null
        if (model == LavaReplacementModels.model) return
        LavaReplacementModels.model = model
        if (client.level != null) client.levelExtractor.allChanged()
    }
}
