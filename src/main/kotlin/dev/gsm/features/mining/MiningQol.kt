package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import net.minecraft.client.Minecraft

@GsmFeature
internal object MiningQol : Feature(
    "mining_qol", "Mining Fixes", "high heat mute, break reset and gemstone fixes", Category.MINING,
    MiningFixesLogic.gemstoneIslands, defaultEnabled = true,
) {
    private val muteHighHeat = toggle("mute_high_heat", "Mute High Heat Panting")
    private val breakResetFix = toggle("break_reset_fix", "Break Reset Fix")
        .describedAs("keeps break progress when your drill updates")
    private val gemstoneDesyncFix = toggle("gemstone_desync_fix", "Gemstone Desync Fix")
        .describedAs("fixes gemstone panes next to mined gems")

    val breakResetFixOn: Boolean get() = enabled && breakResetFix.value
    val gemstoneDesyncFixOn: Boolean get() = enabled && gemstoneDesyncFix.value

    init {
        GsmMod.events.subscribe<SoundPlayCheck>(islandScope = setOf(SkyBlockIsland.CRYSTAL_HOLLOWS), enabledCheck = { enabled }) { check ->
            if (!muteHighHeat.value) return@subscribe
            val y = Minecraft.getInstance().player?.y ?: return@subscribe
            val heat = MiningSuiteLogic.heat(GsmMod.skyBlock.scoreboardLines)
            if (MiningSuiteLogic.isHighHeatPant(check.sound.identifier.toString(), heat, y)) check.cancel()
        }
    }
}
