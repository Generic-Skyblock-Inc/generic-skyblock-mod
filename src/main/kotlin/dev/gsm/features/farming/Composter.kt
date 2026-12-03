package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.farming.ComposterLogic.Levels
import dev.gsm.features.farming.ComposterLogic.Supply
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import java.text.NumberFormat
import java.util.Locale

@GsmFeature
internal object Composter : Feature(
    "composter", "Composter", "composter levels and refill prices",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val display = hud("composter_display", "Composter", HudBounds(x = 0f, y = 68f, anchor = HudAnchor.TOP_CENTER), listOf(
        "Organic Matter: 120k/190k", "Fuel: 50k/190k", "Time Left: 3m 20s", "Stored Compost: 12", "Empty in: 2h 30m",
    ))
    private val overlay = toggle("overlay", "Refill Prices in Menu", true)
    private val lowAlert = group("Low Alert") { toggle("low_alert", "Low Composter Alert") }
    private val lowOrganicMatter = group("Low Alert") {
        slider("low_organic_matter", "Organic Matter Below (k)", 20.0, 1.0..300.0)
    }
    private val lowFuel = group("Low Alert") { slider("low_fuel", "Fuel Below (k)", 20.0, 1.0..300.0) }
    private val muteNoises = toggle("mute_composter_sounds", "Mute Composter Sounds")

    private val numbers = NumberFormat.getIntegerInstance(Locale.US)
    private var composter: GardenSuiteLogic.Composter? = null
    private var readUpgrades: Pair<AbstractContainerScreen<*>, Int>? = null
    private val lowWatch = ComposterLowWatch()

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            GardenProfileStore.observeTab(event.lines)
            composter = GardenSuiteLogic.tab(event.lines).composter
            composter?.let(::checkLow)
        }
        listen<ChatMessageEvent>(GsmMod.events) { if (!it.actionbar) GardenProfileStore.observeChat(it.plain) }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderMenu)
        listen<SoundPlayCheck>(GsmMod.events) { check ->
            if (muteNoises.value && ComposterLogic.isComposterNoise(check.sound.identifier.path)) check.cancel()
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            composter = null
            readUpgrades = null
            lowWatch.clear()
            GardenProfileStore.worldChanged()
        }
        HudManager.registerTextHud(this, display, "Composter", ::lines)
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island != SkyBlockIsland.GARDEN) return
        composter = GardenSuiteLogic.tab(GsmMod.skyBlock.tabLines).composter
    }

    override fun onDisable() {
        composter = null
        readUpgrades = null
        lowWatch.clear()
    }

    private fun checkLow(current: GardenSuiteLogic.Composter) {
        val levels = mapOf(
            ComposterLowWatch.Resource.ORGANIC_MATTER to ComposterLogic.amount(current.organicMatter),
            ComposterLowWatch.Resource.FUEL to ComposterLogic.amount(current.fuel),
        )
        val limits = mapOf(
            ComposterLowWatch.Resource.ORGANIC_MATTER to lowOrganicMatter.value * 1_000,
            ComposterLowWatch.Resource.FUEL to lowFuel.value * 1_000,
        )
        val low = lowWatch.update(levels, limits)
        if (!lowAlert.value || low.isEmpty()) return
        PopupManager.toast("composter low", low.joinToString(" and ") { it.label }, HudText.YELLOW)
    }

    private fun levels(): Levels? =
        GardenProfileStore.current()?.composterUpgrades?.takeIf { it.isNotEmpty() }?.let(Levels::decode)

    private fun lines(): List<String> {
        val current = composter ?: return emptyList()
        val levels = levels()
        val matter = ComposterLogic.amount(current.organicMatter)
        val fuel = ComposterLogic.amount(current.fuel)
        return buildList {
            current.organicMatter?.let { add("organic matter: ${withCapacity(it, levels?.maxOrganicMatter)}") }
            current.fuel?.let { add("fuel: ${withCapacity(it, levels?.maxFuel)}") }
            current.timeLeft?.let { add("Time Left: $it") }
            current.storedCompost?.let { add("Stored Compost: $it") }
            when {
                levels == null -> add("open composter upgrades for empty time")
                matter != null && fuel != null -> {
                    val next = current.timeLeft?.let(GardenSuiteLogic::duration)
                    add("Empty in: ${FarmingStatsLogic.span(ComposterLogic.emptyInMillis(matter, fuel, next, levels))}")
                }
            }
        }
    }

    private fun withCapacity(value: String, capacity: Long?): String =
        if (capacity == null || '/' in value) value else "$value/${formatCoins(capacity.toDouble())}"

    private fun renderMenu(event: ContainerRenderEvent) {
        val title = event.screen.title.string
        if (title == ComposterLogic.UPGRADES_TITLE) captureUpgrades(event)
        if (!overlay.value || title != ComposterLogic.MENU_TITLE && title != ComposterLogic.UPGRADES_TITLE) return
        val repo = GardenRepo.data ?: return
        val levels = levels() ?: Levels(emptyMap())
        val current = composter
        val matter = ComposterLogic.amount(current?.organicMatter) ?: 0.0
        val fuel = ComposterLogic.amount(current?.fuel) ?: 0.0
        val bazaar = GsmMod.prices.currentSnapshot().bazaar
        val price = { id: String -> bazaar[id]?.buyPrice }
        val lines = buildList {
            add(panelLine("Composter refill", HudText.AQUA))
            supplyLines("Organic matter", ComposterLogic.cheapest(repo.organicMatter, matter, levels.maxOrganicMatter, price))
            supplyLines("Fuel", ComposterLogic.cheapest(repo.fuel, fuel, levels.maxFuel, price))
            add(panelLine("Per compost: ${numbers.format(levels.organicMatterPerCompost)} matter, ${numbers.format(levels.fuelPerCompost)} fuel", HudText.GRAY))
            add(panelLine("Compost every ${FarmingStatsLogic.span(levels.compostMillis.toLong())}", HudText.GRAY))
        }
        event.drawSidePanel(lines)
    }

    private fun MutableList<Component>.supplyLines(label: String, supply: Supply?) {
        if (supply == null) {
            add(panelLine("$label: no prices", HudText.YELLOW))
            return
        }
        val name = supply.id.lowercase().replace('_', ' ').replace(':', ' ')
        add(panelLine("$label: $name, ${formatCoins(supply.coinsPerUnit)} per unit", HudText.WHITE))
        if (supply.itemsToFill > 0) {
            add(panelLine("  fill: ${numbers.format(supply.itemsToFill)}x, ${formatCoins(supply.fillCost)} coins", HudText.GRAY))
        }
    }

    private fun captureUpgrades(event: ContainerRenderEvent) {
        val state = event.screen to event.screen.menu.stateId
        if (state == readUpgrades || GardenProfileStore.current() == null) return
        val slots = event.screen.chestSlots()
        val levels = ComposterLogic.Upgrade.entries.mapNotNull { upgrade ->
            val stack = slots.getOrNull(upgrade.slot)?.item?.takeUnless { it.isEmpty } ?: return@mapNotNull null
            ComposterLogic.upgrade(stack.hoverName.string)?.takeIf { it.first == upgrade }
        }.toMap()
        if (levels.size == ComposterLogic.Upgrade.entries.size) {
            GardenProfileStore.update { it.copy(composterUpgrades = Levels(levels).encode()) }
            readUpgrades = state
        }
    }
}
