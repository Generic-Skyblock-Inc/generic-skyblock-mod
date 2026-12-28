package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.farming.ComposterLogic.Levels
import dev.gsm.features.farming.ComposterLogic.Supply
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudText
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component

@GsmFeature
internal object Composter : Feature(
    "composter_menu", "Composter", "refill prices in the composter menu",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN), defaultEnabled = true,
) {
    private val overlay = toggle("overlay", "Refill Prices in Menu", true)
    private val muteNoises = toggle("mute_composter_sounds", "Mute Composter Sounds")

    private val upgrades = ComposterUpgradeReader()
    private var composter: GardenSuiteLogic.Composter? = null

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            GardenProfileStore.observeTab(event.lines)
            composter = GardenSuiteLogic.tab(event.lines).composter
        }
        listen<ChatMessageEvent>(GsmMod.events) { if (!it.actionbar) GardenProfileStore.observeChat(it.plain) }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderMenu)
        listen<SoundPlayCheck>(GsmMod.events) { check ->
            if (muteNoises.value && ComposterLogic.isComposterNoise(check.sound.identifier.path)) check.cancel()
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            composter = null
            upgrades.clear()
            GardenProfileStore.worldChanged()
        }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island != SkyBlockIsland.GARDEN) return
        composter = GardenSuiteLogic.tab(GsmMod.skyBlock.tabLines).composter
    }

    override fun onDisable() {
        composter = null
        upgrades.clear()
    }

    private fun renderMenu(event: ContainerRenderEvent) {
        val title = event.screen.title.string
        upgrades.capture(event)
        if (!overlay.value || title != ComposterLogic.MENU_TITLE && title != ComposterLogic.UPGRADES_TITLE) return
        val repo = GardenRepo.data ?: return
        val levels = upgrades.levels() ?: Levels(emptyMap())
        val current = composter
        val matter = ComposterLogic.amount(current?.organicMatter) ?: 0.0
        val fuel = ComposterLogic.amount(current?.fuel) ?: 0.0
        val bazaar = GsmMod.prices.currentSnapshot().bazaar
        val price = { id: String -> bazaar[id]?.buyPrice }
        val lines = buildList {
            add(panelLine("Composter refill", HudText.AQUA))
            supplyLines("Organic matter", ComposterLogic.cheapest(repo.organicMatter, matter, levels.maxOrganicMatter, price))
            supplyLines("Fuel", ComposterLogic.cheapest(repo.fuel, fuel, levels.maxFuel, price))
            add(panelLine("Per compost: ${formatInteger(levels.organicMatterPerCompost)} matter, ${formatInteger(levels.fuelPerCompost)} fuel", HudText.GRAY))
            add(panelLine("Compost every ${FarmingStatsLogic.span(levels.compostMillis.toLong())}", HudText.GRAY))
        }
        event.drawSidePanel(lines)
    }

    private fun MutableList<Component>.supplyLines(label: String, supply: Supply?) {
        if (supply == null) {
            add(panelLine("$label: no prices", HudText.YELLOW))
            return
        }
        val name = NeuRepo.index?.item(supply.id)?.plainName?.trim() ?: supply.id.lowercase().replace('_', ' ').replace(':', ' ')
        add(panelLine("$label: ", HudText.LABEL).copy().append(HudItems.component(name, supply.id))
            .append(panelLine(", ${formatCoins(supply.coinsPerUnit)} per unit", HudText.COINS)))
        if (supply.itemsToFill > 0) {
            add(panelLine("  fill: ${formatInteger(supply.itemsToFill)}x, ${formatCoins(supply.fillCost)} coins", HudText.GRAY))
        }
    }
}

internal class ComposterUpgradeReader {
    private var read: Pair<AbstractContainerScreen<*>, Int>? = null

    fun levels(): Levels? = GardenProfileStore.current()?.composterUpgrades?.takeIf { it.isNotEmpty() }?.let(Levels::decode)

    fun capture(event: ContainerRenderEvent) {
        if (event.screen.title.string != ComposterLogic.UPGRADES_TITLE) return
        val state = event.screen to event.screen.menu.stateId
        if (state == read || GardenProfileStore.current() == null) return
        val slots = event.screen.chestSlots()
        val levels = ComposterLogic.Upgrade.entries.mapNotNull { upgrade ->
            val stack = slots.getOrNull(upgrade.slot)?.item?.takeUnless { it.isEmpty } ?: return@mapNotNull null
            ComposterLogic.upgrade(stack.hoverName.string)?.takeIf { it.first == upgrade }
        }.toMap()
        if (levels.size == ComposterLogic.Upgrade.entries.size) {
            GardenProfileStore.update { it.copy(composterUpgrades = Levels(levels).encode()) }
            read = state
        }
    }

    fun clear() {
        read = null
    }
}

internal object ComposterHudLines {
    fun status(composter: GardenSuiteLogic.Composter): HudLine {
        val shortage = composter.shortage
        val timeLeft = composter.timeLeft?.let { if (it.any(Char::isDigit)) "$it left" else it }
        return when {
            shortage != null -> HudText.line("Composter", shortage, HudText.BAD)
            timeLeft != null -> HudText.line("Composter", timeLeft, HudText.AQUA)
            composter.status != null -> HudText.line("Composter", composter.status)
            else -> HudText.line("Composter", "Unknown", HudText.MUTED)
        }
    }

    fun previewStatus(): HudLine = HudText.line("Composter", "03:50 left", HudText.AQUA)

    fun levels(composter: GardenSuiteLogic.Composter, levels: Levels?): List<HudLine> {
        val matter = ComposterLogic.amount(composter.organicMatter)
        val fuel = ComposterLogic.amount(composter.fuel)
        return buildList {
            composter.organicMatter?.let { add(resourceLine("Organic Matter", withCapacity(it, levels?.maxOrganicMatter), matter, ORGANIC_MATTER_COLOR)) }
            composter.fuel?.let { add(resourceLine("Fuel", withCapacity(it, levels?.maxFuel), fuel, FUEL_COLOR)) }
            composter.storedCompost?.let { add(storedLine(it)) }
            when {
                levels == null -> add(HudText.text("open composter upgrades for empty time", HudText.MUTED))
                matter != null && fuel != null -> {
                    val next = composter.timeLeft?.let(GardenSuiteLogic::duration)
                    add(emptyInLine(FarmingStatsLogic.span(ComposterLogic.emptyInMillis(matter, fuel, next, levels))))
                }
            }
        }
    }

    fun previewLevels(): List<HudLine> = listOf(
        resourceLine("Organic Matter", "120k/190k", 120_000.0, ORGANIC_MATTER_COLOR),
        resourceLine("Fuel", "50k/190k", 50_000.0, FUEL_COLOR),
        storedLine("12"),
        emptyInLine("2h 30m"),
    )

    private fun resourceLine(label: String, value: String, amount: Double?, color: Int): HudLine =
        HudText.line(label, value, if (amount == 0.0) HudText.BAD else color)

    private fun storedLine(compost: String): HudLine = HudText.line("Stored Compost", compost, COMPOST_COLOR)

    private fun emptyInLine(time: String): HudLine = HudText.line("Composter Empty in", time, HudText.AQUA)

    private fun withCapacity(value: String, capacity: Long?): String =
        if (capacity == null || '/' in value) value else "$value/${formatCoins(capacity.toDouble())}"

    private const val ORGANIC_MATTER_COLOR = 0xFFFFFF55.toInt()
    private const val FUEL_COLOR = 0xFF00AA00.toInt()
    private const val COMPOST_COLOR = 0xFF55FF55.toInt()
}
