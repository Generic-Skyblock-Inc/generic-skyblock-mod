package dev.gsm.features.hud

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ColorUtil
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.item.ItemStack
import kotlin.math.roundToLong

@GsmFeature
internal object ItemPickupLog : Feature(
    "item_pickup_log", "Item Pickup Log", "lists items added to or removed from your inventory", Category.HUD,
) {
    private const val SKYBLOCK_MENU_INDEX = 8
    private const val INVENTORY_SIZE = 36
    private const val FADE_MS = 1_000L
    private const val WORLD_SETTLE_MS = 2_000L
    private const val MIN_TEXT_ALPHA = 0x10

    private val display = hud("hud", "Item Pickup Log", HudBounds(x = 8f, y = 162f),
        listOf("+64 Enchanted Coal", "-1 Aspect of the Void"))
    private val lifetimeSeconds = slider("display_seconds", "Display Time (seconds)", 10.0, 1.0..30.0)
    private val maxLines = slider("max_lines", "Max Lines", 8.0, 1.0..20.0)
    private val showGains = toggle("show_gains", "Show Gained Items", true)
    private val showLosses = toggle("show_losses", "Show Removed Items", true)

    private val history = ItemPickupHistory()
    private var baseline: Map<String, InventoryCount>? = null
    private var settleUntil = 0L

    init {
        listen<ClientTickEvent>(GsmMod.events) { event -> tick(event.client) }
        GsmMod.events.subscribe<WorldChangeEvent> { reset(nowMs() + WORLD_SETTLE_MS) }
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset(0L) }
        HudManager.registerCustomHud(this, display, everyFrame = true) { preview ->
            if (preview) return@registerCustomHud previewContent()
            if (!GsmMod.skyBlock.inSkyBlock) return@registerCustomHud null
            render(nowMs())
        }
    }

    override fun onDisable() = reset(0L)

    private val lifetimeMs: Long get() = (lifetimeSeconds.value * 1000).roundToLong()

    private fun tick(client: Minecraft) {
        val player = client.player ?: return
        val now = nowMs()
        val screen = client.gui.screen()
        if (now < settleUntil || (screen is AbstractContainerScreen<*> && screen.menu !== player.inventoryMenu)) {
            baseline = null
            return
        }
        val current = snapshot(player)
        val previous = baseline
        baseline = current
        if (previous == null) return
        val changes = InventoryDiff.diff(previous, current).filter { if (it.delta > 0) showGains.value else showLosses.value }
        if (changes.isNotEmpty()) history.record(changes, now, lifetimeMs)
    }

    private fun snapshot(player: LocalPlayer): Map<String, InventoryCount> {
        val items = player.inventory.nonEquipmentItems
        val stacks = buildList {
            for (index in 0 until minOf(INVENTORY_SIZE, items.size)) {
                if (index != SKYBLOCK_MENU_INDEX) add(items[index])
            }
            if (player.containerMenu === player.inventoryMenu) add(player.containerMenu.carried)
        }
        return InventoryDiff.count(stacks.filterNot(ItemStack::isEmpty).map(::countOf))
    }

    private fun countOf(stack: ItemStack): Pair<String, InventoryCount> {
        val metadata = SkyBlockItemUtil.metadata(stack)
        val name = stripFormatting(stack.hoverName.string).trim()
        val key = metadata.marketId ?: metadata.id ?: name
        return key to InventoryCount(name, stack.count)
    }

    private fun render(now: Long): HudContent? {
        val visible = history.visible(now, lifetimeMs, FADE_MS, maxLines.value.toInt())
        if (visible.isEmpty()) return null
        return HudContent(visible.map { (entry, opacity) ->
            pickupLine(entry.direction == ItemPickupHistory.Direction.GAINED, entry.amount, entry.name, entry.key, opacity)
        })
    }

    private fun previewContent(): HudContent = HudContent(listOf(
        pickupLine(true, 64, "Enchanted Coal", "ENCHANTED_COAL", 1f),
        pickupLine(false, 1, "Aspect of the Void", "ASPECT_OF_THE_VOID", 1f),
    ))

    private fun pickupLine(gained: Boolean, amount: Int, name: String, id: String, opacity: Float): HudLine {
        val sign = if (gained) "+" else "-"
        val amountColor = if (gained) HudText.GOOD else HudText.BAD
        return HudLine(listOf(
            HudSpan("$sign$amount ", fade(amountColor, opacity)),
            HudSpan(name, fade(HudItems.color(id, HudText.VALUE), opacity)),
        ), HudItems.icon(id))
    }

    private fun fade(color: Int, opacity: Float): Int =
        ColorUtil.withAlpha(color, (opacity * 0xFF).toInt().coerceAtLeast(MIN_TEXT_ALPHA))

    private fun reset(settleAt: Long) {
        history.clear()
        baseline = null
        settleUntil = settleAt
    }
}
