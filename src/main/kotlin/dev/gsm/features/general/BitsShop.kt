package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component

@GsmFeature
internal object BitsShop : Feature(
    "bits_shop_value", "Coins Per Bit", "shows coins per bit in the bits and community shops", Category.ECONOMY,
    defaultEnabled = true,
) {
    init {
        listen<TooltipEvent>(GsmMod.events) { event ->
            if (!GsmMod.skyBlock.inSkyBlock) return@listen
            val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return@listen
            if (!BitsShopLogic.isBitsShop(screen.title.string)) return@listen
            val metadata = SkyBlockItemUtil.metadata(event.stack)
            val bits = BitsShopLogic.bitCost(metadata.lore) ?: return@listen
            val unitPrice = metadata.marketId?.let(GsmMod.prices.currentSnapshot()::unitPrice) ?: return@listen
            val perBit = BitsShopLogic.coinsPerBit(unitPrice * event.stack.count, bits) ?: return@listen
            event.lines.add(Component.literal("coins per bit: ").withStyle(ChatFormatting.GRAY)
                .append(Component.literal(formatCoins(perBit)).withStyle(ChatFormatting.AQUA)))
        }
    }
}

internal object BitsShopLogic {
    private val bitsLine = Regex("""^([\d,]+) Bits$""")

    fun isBitsShop(title: String): Boolean {
        val clean = stripFormatting(title).trim()
        return clean == "Community Shop" || clean.startsWith("Bits Shop")
    }

    fun bitCost(lore: List<String>): Long? {
        val lines = lore.map { stripFormatting(it).trim() }
        val cost = lines.indexOf("Cost").takeIf { it >= 0 } ?: return null
        return lines.drop(cost + 1).take(2).firstNotNullOfOrNull { line ->
            bitsLine.matchEntire(line)?.let { SkyBlockNumbers.parseGroupedLong(it.groupValues[1]) }
        }?.takeIf { it > 0 }
    }

    fun coinsPerBit(coins: Double, bits: Long): Double? = if (bits > 0 && coins > 0.0) coins / bits else null
}
