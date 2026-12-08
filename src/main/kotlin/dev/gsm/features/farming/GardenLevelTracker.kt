package dev.gsm.features.farming

import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.chestSlots
import dev.gsm.util.formatDecimal
import dev.gsm.util.formatInteger
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen

internal class GardenLevelTracker {
    private val menuSlots = mapOf("Desk" to 4, "SkyBlock Menu" to 10)
    private var readMenuState: Pair<AbstractContainerScreen<*>, Int>? = null

    fun observeChat(plain: String) {
        val gain = GardenLevelLogic.chatGain(plain) ?: return
        GardenProfileStore.update { data -> data.gardenExperience?.let { data.copy(gardenExperience = it + gain) } ?: data }
    }

    fun readMenu(client: Minecraft) {
        val screen = client.gui.screen() as? AbstractContainerScreen<*>
        val slot = screen?.let { menuSlots[it.title.string] }
        if (screen == null || slot == null) {
            readMenuState = null
            return
        }
        val state = screen to screen.menu.stateId
        if (state == readMenuState) return
        val stack = screen.chestSlots().getOrNull(slot)?.item?.takeUnless { it.isEmpty } ?: return
        val tiers = GardenRepo.data?.gardenExp ?: return
        val metadata = SkyBlockItemUtil.metadata(stack)
        val exp = GardenLevelLogic.menuExp(tiers, metadata.displayName, metadata.lore) ?: return
        if (GardenProfileStore.current() == null) return
        GardenProfileStore.update { it.copy(gardenExperience = exp) }
        readMenuState = state
    }

    fun clear() {
        readMenuState = null
    }

    fun lines(): List<HudLine> {
        val tiers = GardenRepo.data?.gardenExp ?: return emptyList()
        val exp = GardenProfileStore.current()?.gardenExperience
            ?: return listOf(HudText.line("Garden Level", "open your desk", HudText.WARN))
        val level = GardenLevelLogic.level(tiers, exp) ?: return emptyList()
        return listOf(
            levelLine(level.level, level.overflow),
            xpLine(formatInteger(level.progress), formatInteger(level.needed), formatDecimal(level.fraction * 100, 1)),
        )
    }

    fun previewLines(): List<HudLine> = listOf(levelLine(12, overflow = false), xpLine("1,230", "2,500", "49.2"))

    private fun levelLine(level: Int, overflow: Boolean): HudLine = HudLine(buildList {
        add(HudSpan("Garden Level: ", HudText.LABEL))
        add(HudSpan(level.toString(), GARDEN_COLOR))
        if (overflow) add(HudSpan(" (overflow)", HudText.MUTED))
    })

    private fun xpLine(progress: String, needed: String, percent: String): HudLine = HudLine(listOf(
        HudSpan("Garden XP: ", HudText.LABEL),
        HudSpan("$progress/$needed", HudText.AQUA),
        HudSpan(" ($percent%)", HudText.MUTED),
    ))

    private companion object {
        const val GARDEN_COLOR = 0xFF55FF55.toInt()
    }
}
