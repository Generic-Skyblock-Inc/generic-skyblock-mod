package dev.gsm.features.events

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.stripFormatting
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.ItemStack

internal object Hoppity : Feature(
    "hoppity", "Hoppity & Chocolate Factory", "tracks chocolate eggs and factory upgrades", Category.EVENTS,
    defaultEnabled = true,
) {
    private val hoppityHud = group("Egg Hunt") {
        hud("hoppity_hud", "Chocolate eggs", HudBounds(x = 10f, y = 172f), listOf("Uncollected: Lunch", "Collected: Breakfast"))
    }
    private val eggSpawnAlerts = group("Egg Hunt") { toggle("egg_spawn_alerts", "Egg spawn popups", true) }
    private val factoryBestUpgrade = group("Chocolate Factory") { toggle("factory_best_upgrade", "Highlight best upgrade", true) }
    private val strayRabbitAlert = group("Chocolate Factory") { toggle("stray_rabbit_alert", "Stray rabbit alert", true) }

    private val eggs = HoppityLogic.EggTracker()
    private val factory = ChocolateFactory.SnapshotCache()
    private var visibleRabbits = emptyMap<Int, ChocolateFactory.StrayRabbit>()

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderFactory)
        listen<ClientTickEvent>(GsmMod.events) { event ->
            eggs.updateHunt(System.currentTimeMillis())
            updateFactory(event.client.gui.screen() as? AbstractContainerScreen<*>)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clearFactory() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerTextHud(this, hoppityHud, ::hudLines)
    }

    override fun onDisable() = clear()

    private fun clear() {
        eggs.clear()
        clearFactory()
    }

    private fun clearFactory() {
        factory.clear()
        visibleRabbits = emptyMap()
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !GsmMod.skyBlock.inSkyBlock) return
        val message = HoppityLogic.parse(event.plain) ?: return
        if (!eggs.record(message, System.currentTimeMillis())) return
        if (eggSpawnAlerts.value && message.event == HoppityLogic.EggEvent.SPAWNED) {
            PopupManager.toast("Chocolate Egg Spawned", message.meal.displayName, tag = "hoppity_egg_${message.meal.name}")
        }
    }

    private fun hudLines(): List<String> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val meals = HoppityLogic.Meal.entries.groupBy { eggs[it] }
        val available = meals[HoppityLogic.EggStatus.AVAILABLE].orEmpty()
        val collected = meals[HoppityLogic.EggStatus.COLLECTED].orEmpty()
        if (available.isEmpty() && collected.isEmpty()) return emptyList()
        fun labels(group: List<HoppityLogic.Meal>) = group.joinToString(", ") { it.displayName }.ifEmpty { "—" }
        return listOf("Uncollected: ${labels(available)}", "Collected: ${labels(collected)}")
    }

    private fun updateFactory(screen: AbstractContainerScreen<*>?) {
        if (screen == null || !GsmMod.skyBlock.inSkyBlock || (!factoryBestUpgrade.value && !strayRabbitAlert.value) ||
            stripFormatting(screen.title.string) != ChocolateFactory.TITLE
        ) {
            clearFactory()
            return
        }
        val previous = factory.get(screen)
        if (previous == null) visibleRabbits = emptyMap()
        val slots = screen.chestSlots()
        val snapshot = factory.update(screen, slots.size) { index ->
            slots[index].takeIf { it.isActive }?.item ?: ItemStack.EMPTY
        }
        val rabbits = if (strayRabbitAlert.value) snapshot.strayRabbits else emptyMap()
        if (rabbits === visibleRabbits) return
        for ((index, rabbit) in rabbits) {
            if (visibleRabbits[index] == rabbit) continue
            val subtitle = if (rabbit == ChocolateFactory.StrayRabbit.GOLDEN) rabbit.label else ""
            PopupManager.toast("Stray Rabbit!", subtitle, accentColor = 0xFFFFD34E.toInt(), tag = "hoppity_stray_$index")
        }
        visibleRabbits = rabbits
    }

    private fun renderFactory(event: ContainerRenderEvent) {
        val snapshot = factory.get(event.screen) ?: return
        val slots = event.screen.chestSlots()
        val best = snapshot.analysis.best
        if (factoryBestUpgrade.value && best != null) {
            val slot = slots.getOrNull(best.slot)
            if (slot != null && slot.isActive && factory.matchesSlot(best.slot, slot.item)) {
                event.highlightSlot(slot, GREEN, "BEST")
            }
        }
        if (!strayRabbitAlert.value) return
        for (index in snapshot.strayRabbits.keys) {
            val slot = slots.getOrNull(index) ?: continue
            if (slot.isActive && factory.matchesSlot(index, slot.item)) event.highlightSlot(slot, GOLD, fillAlpha = 0x65)
        }
    }

    private const val GREEN = 0x55FF55
    private const val GOLD = 0xFFD34E
}
