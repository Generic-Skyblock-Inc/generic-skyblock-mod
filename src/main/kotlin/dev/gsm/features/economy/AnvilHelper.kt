package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.AnvilHelperLogic.Book
import dev.gsm.features.economy.AnvilHelperLogic.Outcome
import dev.gsm.util.drawChestHeader
import dev.gsm.util.formatCoins
import dev.gsm.util.highlightSlot
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.item.ItemStack

@GsmFeature
internal object AnvilHelper : Feature(
    "anvil_helper", "Anvil Book Value", "shows if combining enchanted books is worth it", Category.ECONOMY,
) {
    private const val UPDATE_INTERVAL = 5
    private const val GOOD = 0x55FF55
    private const val BAD = 0xFF5555
    private const val MATCH = 0x55FFFF
    private const val HEADER_BORDER = 0xDF171C20.toInt()

    private val showValue = toggle("show_value", "Show Combine Value", true)
    private val highlightMatches = toggle("highlight_matches", "Highlight Matching Books", true)
        .describedAs("books that combine with the one in the anvil, or pairs in your inventory")

    private data class State(val header: Component?, val resultColor: Int?, val matches: Set<Int>)

    private var state: State? = null
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (++ticks % UPDATE_INTERVAL == 0) state = compute(event.client.gui.screen() as? AbstractContainerScreen<*>)
        }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::render)
    }

    override fun onDisable() {
        state = null
    }

    private fun compute(screen: AbstractContainerScreen<*>?): State? {
        if (screen == null || !AnvilHelperLogic.isAnvil(screen.title.string)) return null
        val chest = screen.menu as? ChestMenu ?: return null
        if (chest.rowCount * 9 <= AnvilHelperLogic.LEFT_SLOT + 9) return null
        val left = enchantments(chest.slots[AnvilHelperLogic.LEFT_SLOT].item)
        val right = enchantments(chest.slots[AnvilHelperLogic.RIGHT_SLOT].item)
        val snapshot = GsmMod.prices.currentSnapshot()
        var header: Component? = null
        var resultColor: Int? = null
        if (left.isNotEmpty() && right.isNotEmpty()) {
            val combination = AnvilHelperLogic.combine(left, right)
            val worth = AnvilHelperLogic.worth(left, right, snapshot::unitPrice)
            resultColor = when {
                combination.outcome == Outcome.NO_CHANGE -> BAD
                worth != null && worth.profit < 0.0 -> BAD
                else -> GOOD
            }
            if (showValue.value) header = headerLine(combination.outcome, worth)
        }
        val matches = if (highlightMatches.value) matchingSlots(chest, left, right) else emptySet()
        return State(header, resultColor, matches)
    }

    private fun matchingSlots(chest: ChestMenu, left: Map<String, Int>, right: Map<String, Int>): Set<Int> {
        val inventorySlots = chest.slots.drop(chest.rowCount * 9)
        val books = inventorySlots.map { AnvilHelperLogic.singleBook(enchantments(it.item)) }
        val placed = AnvilHelperLogic.singleBook(left) ?: AnvilHelperLogic.singleBook(right)
        val wanted: Set<Book> = when {
            left.isNotEmpty() && right.isNotEmpty() -> emptySet()
            placed != null -> setOf(placed)
            else -> AnvilHelperLogic.duplicateBooks(books)
        }
        if (wanted.isEmpty()) return emptySet()
        return inventorySlots.indices.filter { books[it] in wanted }.mapTo(HashSet()) { inventorySlots[it].index }
    }

    private fun headerLine(outcome: Outcome, worth: AnvilHelperLogic.Worth?): Component {
        if (outcome == Outcome.NO_CHANGE) return Component.literal("books dont combine").withStyle(ChatFormatting.RED)
        if (worth == null) return Component.literal("no price for these books").withStyle(ChatFormatting.GRAY)
        val profitColor = if (worth.profit >= 0.0) ChatFormatting.GREEN else ChatFormatting.RED
        val sign = if (worth.profit >= 0.0) "+" else ""
        return Component.literal("books ").withStyle(ChatFormatting.GRAY)
            .append(Component.literal(formatCoins(worth.inputs)).withStyle(ChatFormatting.GOLD))
            .append(Component.literal(" -> ").withStyle(ChatFormatting.GRAY))
            .append(Component.literal(formatCoins(worth.result)).withStyle(ChatFormatting.GOLD))
            .append(Component.literal(" $sign${formatCoins(worth.profit)}").withStyle(profitColor))
            .append(Component.literal(" before fees").withStyle(ChatFormatting.GRAY))
    }

    private fun render(event: ContainerRenderEvent) {
        val current = state ?: return
        if (Minecraft.getInstance().gui.screen() !== event.screen || !AnvilHelperLogic.isAnvil(event.screen.title.string)) return
        val slots = event.screen.menu.slots
        current.resultColor?.let { event.highlightSlot(slots[AnvilHelperLogic.RESULT_SLOT], it) }
        for (index in current.matches) slots.getOrNull(index)?.let { event.highlightSlot(it, MATCH) }
        current.header?.let { drawChestHeader(event.graphics, event.screen, listOf(it), HEADER_BORDER) }
    }

    private fun enchantments(stack: ItemStack): Map<String, Int> {
        if (stack.isEmpty || SkyBlockItemUtil.metadata(stack).id != "ENCHANTED_BOOK") return emptyMap()
        val levels = stack.get(DataComponents.CUSTOM_DATA)?.copyTag()?.getCompound("enchantments")?.orElse(null) ?: return emptyMap()
        return levels.keySet().associateWith { levels.getInt(it).orElse(0) }.filterValues { it > 0 }
    }
}
