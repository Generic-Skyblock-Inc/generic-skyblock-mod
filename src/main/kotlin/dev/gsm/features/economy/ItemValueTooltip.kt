package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.data.AvgBinWindow
import dev.gsm.core.data.PriceService
import dev.gsm.core.data.PriceService.BazaarPrice
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuIngredient
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemData
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.inventory.ItemNameFormat
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

@GsmFeature
internal object ItemValueTooltip : Feature(
    "item_value_tooltip", "Item Value", "shows market prices on items", Category.ECONOMY,
) {
    private val bazaar = group("Prices") { toggle("bazaar", "Bazaar", true) }
    private val lowestBin = group("Prices") { toggle("lowest_bin", "Lowest BIN", true) }
    private val lowestBinText = group("Prices") {
        text("lowest_bin_text", "Lowest BIN Text", DEFAULT_LOWEST_BIN_TEXT, visibleWhen = { lowestBin.value })
            .describedAs(PRICE_TEXT_HELP)
    }
    private val avgBin = group("Prices") {
        toggle("avg_bin", "Avg BIN", true).describedAs("1d 3d and 7d average from gsm price history")
    }
    private val stackTotal = group("Prices") { toggle("stack_total", "Stack Total", true) }
    private val npcSellPrice = group("Prices") { toggle("npc_sell_price", "NPC Sell Price", true) }
    private val motesPrice = group("Prices") { toggle("motes_price", "Motes Price", true) }
    private val craftCost = group("Breakdown") { toggle("craft_cost", "Craft Cost", true) }
    private val estimatedValue = group("Breakdown") { toggle("estimated_value", "Estimated Value", true) }
    private val estimatedValueText = group("Breakdown") {
        text(
            "estimated_value_text", "Estimated Value Text", DEFAULT_ESTIMATED_VALUE_TEXT, visibleWhen = { estimatedValue.value },
        ).describedAs(PRICE_TEXT_HELP)
    }
    private val valueBreakdown = group("Breakdown") {
        toggle("value_breakdown", "Value Breakdown", true, visibleWhen = { estimatedValue.value })
            .describedAs("hold shift to show")
    }
    private val obtainedDate = group("Item Info") { toggle("obtained_date", "Obtained Date", true) }
    private val itemAge = group("Item Info") { toggle("item_age", "Item Age", visibleWhen = { obtainedDate.value }) }
    private val onlyOnShift = group("Item Info") { toggle("only_on_shift", "Only While Holding Shift") }

    private val valueRules = SkyHanniRepo.constant("Items", ItemValueRules::parseItems)
    private val stackingEnchants = SkyHanniRepo.constant("Enchants", ItemValueRules::parseStackingEnchants)

    private var craftCosts: CachedCraftCosts? = null

    internal fun currentRules(): ItemValueRules =
        (valueRules.value ?: ItemValueRules.NONE).withStackingEnchants(stackingEnchants.value.orEmpty())

    private class CachedCraftCosts(val repo: NeuRepoIndex, val priceVersion: Long, val calculator: CraftCostCalculator)

    init {
        listen<TooltipEvent>(GsmMod.events) { event -> event.lines.addAll(lines(event.stack)) }
    }

    private fun lines(stack: ItemStack): List<Component> {
        val item = SkyBlockItemUtil.metadata(stack)
        val id = item.id ?: return emptyList()
        if (onlyOnShift.value && !Minecraft.getInstance().hasShiftDown()) return emptyList()
        val snapshot = GsmMod.prices.currentSnapshot()
        val count = if (stackTotal.value) stack.count else 1
        return buildList {
            item.priceId?.let { priceId ->
                val marketQuote = EconomyPrices.bazaarQuote(snapshot, priceId)
                val quote = marketQuote.takeIf { bazaar.value }
                val bin = if (lowestBin.value) snapshot.lowestBinQuote(priceId) else null
                valueLines(quote, bin, count, item.isUpgraded, lowestBinText.value)
                    .forEach { add(formattedLine(it)) }
                if (avgBin.value && marketQuote == null) {
                    val averages = AvgBinWindow.entries.mapNotNull { window -> GsmMod.prices.averageLowestBin(priceId, window)?.let { window to it } }
                    avgBinText(averages)?.let { add(labelLine("Avg BIN", it)) }
                }
            }
            if (npcSellPrice.value) {
                NeuRepo.npcSellPrices.value?.price(id)?.let { add(labelLine(npcSellLabel(count), npcSellText(it, count))) }
            }
            if (motesPrice.value && GsmMod.skyBlock.island == SkyBlockIsland.RIFT) {
                NeuRepo.hypixelItemMeta.value?.motesPrice(id)?.let {
                    add(labelLine(motesSellLabel(count), motesSellText(it, count), ChatFormatting.LIGHT_PURPLE))
                }
            }
            if (!craftCost.value && !estimatedValue.value && !obtainedDate.value) return@buildList
            val custom = SkyBlockItemData.tag(stack)
            val repo = if (craftCost.value || estimatedValue.value) NeuRepo.index else null
            val prices = MarketPrices(snapshot)
            val crafting = repo?.let { craftCalculator(it, prices, snapshot) }
            if (craftCost.value) crafting?.craftCost(id)?.let { add(labelLine("Craft cost", formatCoins(it))) }
            if (estimatedValue.value && custom != null && !MarketOverlay.showsItemValue(stack)) {
                estimate(custom, item, id, repo, prices, crafting)?.let { estimate ->
                    val showBreakdown = valueBreakdown.value && Minecraft.getInstance().hasShiftDown()
                    addAll(estimateLines(estimate, estimatedValueText.value, showBreakdown) { ItemValueNames.name(repo, it) })
                }
            }
            if (obtainedDate.value && custom != null) {
                ObtainedDate.read(custom)?.let { obtained ->
                    val date = ObtainedDate.format(obtained, ZoneId.systemDefault())
                    val text = if (itemAge.value) "$date (${ObtainedDate.age(obtained, Instant.now())})" else date
                    add(labelLine("Obtained", text, ChatFormatting.WHITE))
                }
            }
        }
    }

    internal class UpgradedValue(val coins: Double, val breakdown: List<Pair<String, String?>>)

    internal fun upgradedValue(stack: ItemStack, item: SkyBlockItemUtil.Metadata): UpgradedValue? {
        val estimate = estimate(stack, item) ?: return null
        val base = estimate.base?.takeIf { it.unitPrice != null } ?: return null
        if (estimate.total <= base.coins) return null
        val repo = NeuRepo.index
        return UpgradedValue(estimate.total, estimateText(estimate, breakdown = true, { ItemValueNames.name(repo, it) }).drop(1))
    }

    internal fun estimate(stack: ItemStack, item: SkyBlockItemUtil.Metadata): ItemValueEstimate? {
        val id = item.id ?: return null
        val custom = SkyBlockItemData.tag(stack) ?: return null
        val snapshot = GsmMod.prices.currentSnapshot()
        val repo = NeuRepo.index
        val prices = MarketPrices(snapshot)
        return estimate(custom, item, id, repo, prices, repo?.let { craftCalculator(it, prices, snapshot) })
    }

    private fun estimate(
        custom: CompoundTag, item: SkyBlockItemUtil.Metadata, id: String, repo: NeuRepoIndex?, prices: ItemPrices,
        crafting: CraftCostCalculator?,
    ): ItemValueEstimate? {
        val modifiers = ItemModifiers.read(custom, item.priceId ?: id, item.rarity, item.lore) ?: return null
        return ItemValueEstimator(prices, repo, currentRules()) { crafting?.craftCost(it) }.estimate(modifiers)
    }

    private fun craftCalculator(repo: NeuRepoIndex, prices: ItemPrices, snapshot: PriceService.Snapshot): CraftCostCalculator {
        craftCosts?.takeIf { it.repo === repo && it.priceVersion == snapshot.snapshotVersion }?.let { return it.calculator }
        return CraftCostCalculator(repo, prices).also { craftCosts = CachedCraftCosts(repo, snapshot.snapshotVersion, it) }
    }
}

private fun labelLine(label: String, value: String, valueColor: ChatFormatting = ChatFormatting.GOLD): Component =
    Component.literal("${capitalizeLabel(label)}: ").withStyle(ChatFormatting.GRAY).append(Component.literal(value).withStyle(valueColor))

private fun estimateLines(estimate: ItemValueEstimate, template: String, breakdown: Boolean, name: (String) -> String): List<Component> =
    estimateText(estimate, breakdown, name).mapIndexed { index, (text, value) ->
        when {
            value == null -> Component.literal(text).withStyle(ChatFormatting.DARK_GRAY)
            index == 0 -> formattedLine(fillPrice(template, DEFAULT_ESTIMATED_VALUE_TEXT, value))
            else -> labelLine(text, value)
        }
    }

internal fun capitalizeLabel(label: String): String {
    val start = label.indexOfFirst { it != ' ' }
    return if (start < 0) label else label.replaceRange(start, start + 1, label[start].uppercase())
}

internal fun formattedLine(text: String): Component = ItemNameFormat.parse(text).withStyle(ChatFormatting.GRAY)

internal fun fillPrice(template: String, default: String, price: String): String =
    template.ifBlank { default }.replace("{price}", price)

internal fun npcSellLabel(count: Int): String = if (count > 1) "NPC sell stack" else "NPC sell"

internal fun npcSellText(unitPrice: Double, count: Int): String {
    val total = unitPrice * count
    return if (count > 1) "${formatSmallCoins(total)} (${formatSmallCoins(unitPrice)} each)" else formatSmallCoins(total)
}

internal fun motesSellLabel(count: Int): String = if (count > 1) "Motes sell stack" else "Motes sell"

internal fun motesSellText(unitPrice: Double, count: Int): String {
    val total = unitPrice * count
    return if (count > 1) "${formatSmallCoins(total)} motes (${formatSmallCoins(unitPrice)} each)" else "${formatSmallCoins(total)} motes"
}

private fun formatSmallCoins(amount: Double): String =
    if (amount < 100 && amount % 1.0 != 0.0) String.format(Locale.US, "%.1f", amount) else formatCoins(amount)

internal fun estimateText(
    estimate: ItemValueEstimate, breakdown: Boolean, name: (String) -> String,
): List<Pair<String, String?>> {
    if (estimate.components.isEmpty()) return emptyList()
    return buildList {
        add("Estimated value" to (EconomyPrices.positivePrice(estimate.total)?.let(::formatCoins) ?: NO_PRICE))
        if (!breakdown) return@buildList
        estimate.base?.let { add(" base" to formatPrice(it)) }
        for (component in estimate.components) {
            val value = if (component.items.any { it.unitPrice != null }) formatCoins(component.coins) else NO_PRICE
            add(" ${component.label}" to value)
            if (component.items.size == 1 && component.items[0].unitPrice != null) continue
            val sorted = component.items.sortedByDescending { it.coins }
            sorted.take(MAX_DETAIL_LINES).forEach { add("   ${amountPrefix(it)}${name(it.id)}" to formatPrice(it)) }
            if (sorted.size > MAX_DETAIL_LINES) add("   ${sorted.size - MAX_DETAIL_LINES} more" to null)
        }
    }
}

private const val MAX_DETAIL_LINES = 6
internal const val NO_PRICE = "no price"

private fun amountPrefix(item: PricedItem): String =
    if (item.amount == 1.0 || item.id == NeuIngredient.COINS) "" else "${formatCoins(item.amount)}x "

private fun formatPrice(item: PricedItem): String = item.unitPrice?.let { formatCoins(item.coins) } ?: NO_PRICE

internal fun avgBinText(averages: List<Pair<AvgBinWindow, Double>>): String? =
    averages.takeIf { it.isNotEmpty() }?.joinToString(" / ") { (window, price) -> "${formatCoins(price)} ${window.label}" }

internal const val PRICE_TEXT_HELP = "{price} is the price, use & for colors"
internal const val DEFAULT_LOWEST_BIN_TEXT = "Lowest BIN: {price}"
private const val DEFAULT_ESTIMATED_VALUE_TEXT = "&7Estimated value: &6{price}"

private fun lowestBinLine(template: String, price: Double, basePrice: Boolean): String {
    val prefix = if (basePrice && (template.isBlank() || template == DEFAULT_LOWEST_BIN_TEXT)) "Base " else ""
    return prefix + fillPrice(template, DEFAULT_LOWEST_BIN_TEXT, formatCoins(price))
}

internal fun valueLines(
    bazaar: BazaarPrice?, lowestBin: Double?, count: Int, basePrice: Boolean = false, lowestBinText: String = DEFAULT_LOWEST_BIN_TEXT,
): List<String> {
    val sell = bazaar?.sellPrice?.let(EconomyPrices::positivePrice)
    val buy = bazaar?.buyPrice?.let(EconomyPrices::positivePrice)
    val bin = lowestBin?.let(EconomyPrices::positivePrice)
    return when {
        sell != null || buy != null -> buildList {
            add("${if (basePrice) "Base Bazaar" else "Bazaar"}: ${marketValue(sell, 1)} (sell) / ${marketValue(buy, 1)} (buy)")
            if (count > 1) {
                val sellTotal = marketValue(sell, count)
                val buyTotal = marketValue(buy, count)
                add("${if (basePrice) "Base stack" else "Stack"}: $sellTotal (sell) / $buyTotal (buy)")
            }
        }
        bin != null -> buildList {
            add(lowestBinLine(lowestBinText, bin, basePrice))
            if (count > 1) add("${if (basePrice) "Base stack" else "Stack"}: ${marketValue(bin, count)}")
        }
        else -> emptyList()
    }
}

private fun marketValue(unit: Double?, count: Int): String =
    unit?.times(count)?.let(EconomyPrices::positivePrice)?.let(::formatCoins) ?: "no price"

internal object ItemValueNames {
    private val enchantment = Regex("""^ENCHANTMENT_(.+)_(\d+)$""")
    private val petLevel = Regex("""\[Lvl [^\]]*]\s*""")

    fun name(repo: NeuRepoIndex?, id: String): String {
        if (id == NeuIngredient.COINS) return "coins"
        enchantment.matchEntire(id)?.destructured?.let { (enchant, level) -> return "${titleCase(enchant)} $level" }
        val repoName = repo?.item(id)?.displayName?.let(::cleanName)?.takeIf(String::isNotEmpty)
        return repoName ?: titleCase(id)
    }

    internal fun cleanName(displayName: String): String =
        petLevel.replace(stripFormatting(displayName), "").filterNot { it in '\uE000'..'\uF8FF' }.trim()

    private fun titleCase(id: String): String =
        id.substringBefore(';').split('_').filter(String::isNotEmpty)
            .joinToString(" ") { part -> part.lowercase().replaceFirstChar(Char::uppercaseChar) }
}
