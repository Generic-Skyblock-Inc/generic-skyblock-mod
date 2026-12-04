package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.chestSlots
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import java.text.NumberFormat
import java.util.Locale

@GsmFeature
internal object GardenLevel : Feature(
    "garden_level", "Garden Level", "garden level and xp", Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val display = hud("garden_level", "Garden Level", HudBounds(x = -8f, y = 190f, anchor = HudAnchor.TOP_RIGHT), listOf("garden level 12", "xp: 1,230/2,500 (49.2%)"))

    private val numbers = NumberFormat.getIntegerInstance(Locale.US)
    private val percent = NumberFormat.getNumberInstance(Locale.US).apply { maximumFractionDigits = 1 }
    private val menuSlots = mapOf("Desk" to 4, "SkyBlock Menu" to 10)
    private var readMenuState: Pair<AbstractContainerScreen<*>, Int>? = null

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { GardenProfileStore.observeTab(it.lines) }
        GsmMod.events.subscribe<WorldChangeEvent> {
            readMenuState = null
            GardenProfileStore.worldChanged()
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            GardenProfileStore.observeChat(event.plain)
            val gain = GardenLevelLogic.chatGain(event.plain) ?: return@listen
            GardenProfileStore.update { data -> data.gardenExperience?.let { data.copy(gardenExperience = it + gain) } ?: data }
        }
        listen<ClientTickEvent>(GsmMod.events) { readMenu(it.client) }
        HudManager.registerLineHud(this, display, preview = ::previewLines, lines = ::lines)
    }

    override fun onDisable() {
        readMenuState = null
    }

    private fun readMenu(client: Minecraft) {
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

    private fun lines(): List<HudLine> {
        val tiers = GardenRepo.data?.gardenExp ?: return emptyList()
        val exp = GardenProfileStore.current()?.gardenExperience
            ?: return listOf(HudText.line("garden level", "open your desk", HudText.WARN))
        val level = GardenLevelLogic.level(tiers, exp) ?: return emptyList()
        return listOf(
            levelLine(level.level, level.overflow),
            xpLine(numbers.format(level.progress), numbers.format(level.needed), percent.format(level.fraction * 100)),
        )
    }

    private fun previewLines(): List<HudLine> = listOf(levelLine(12, overflow = false), xpLine("1,230", "2,500", "49.2"))

    private fun levelLine(level: Int, overflow: Boolean): HudLine = HudLine(buildList {
        add(HudSpan("garden level ", HudText.LABEL))
        add(HudSpan(level.toString(), GARDEN_COLOR))
        if (overflow) add(HudSpan(" (overflow)", HudText.MUTED))
    })

    private fun xpLine(progress: String, needed: String, percent: String): HudLine = HudLine(listOf(
        HudSpan("xp: ", HudText.LABEL),
        HudSpan("$progress/$needed", HudText.AQUA),
        HudSpan(" ($percent%)", HudText.MUTED),
    ))

    private const val GARDEN_COLOR = 0xFF55FF55.toInt()
}
