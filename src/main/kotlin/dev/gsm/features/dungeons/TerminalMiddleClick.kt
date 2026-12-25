package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.OverlayButton
import dev.gsm.util.chestSlots
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.inventory.ContainerInput

@GsmFeature
internal object TerminalMiddleClick : Feature(
    "terminal_middle_click", "Terminal Middle Click", "vanilla terminal clicks dont pick up items", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    @JvmStatic
    fun click(screen: AbstractContainerScreen<*>, index: Int, button: Int, input: ContainerInput): Boolean {
        if (!enabled || GsmMod.skyBlock.island != SkyBlockIsland.CATACOMBS) return false
        if (input != ContainerInput.PICKUP && input != ContainerInput.QUICK_MOVE) return false
        val type = TerminalSolver.terminalTypeFor(screen) ?: return false
        val slot = screen.chestSlots().getOrNull(index) ?: return false
        val pressed = if (button == OverlayButton.RIGHT.containerButton) OverlayButton.RIGHT else OverlayButton.LEFT
        TerminalSolver.clickTerminal(screen, type, slot, pressed)
        return true
    }
}
