package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.ColorUtil
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.world.item.ItemStack
import java.time.ZonedDateTime
import java.util.Locale

@GsmFeature
internal object TooltipInfo : Feature(
    "tooltip_info", "Tooltip Info", "countdown end times, missing enchants and armor dye hex", Category.GENERAL,
) {
    private val countdownEnds = toggle("countdown_ends", "Show When Countdowns End").describedAs("adds the end time under lines like ends in")
    private val dyeHex = toggle("dye_hex", "Dye Hex on Armor", true)
    private val missingEnchants = group("Missing Enchants") { toggle("missing_enchants", "Show Missing Enchants", true) }
    private val missingOnShift = group("Missing Enchants") { toggle("missing_on_shift", "Only While Holding Shift", true) }

    init {
        listen<TooltipEvent>(GsmMod.events) { event -> decorate(event.stack, event.lines) }
    }

    private fun decorate(stack: ItemStack, lines: MutableList<Component>) {
        if (lines.isEmpty()) return
        if (countdownEnds.value) addCountdownEnds(lines)
        val extra = buildList {
            if (missingEnchants.value && (!missingOnShift.value || Minecraft.getInstance().hasShiftDown())) {
                val applied = EnchantRepo.applied(stack)
                if (applied.isNotEmpty()) addAll(missingLines(lines, applied))
            }
            if (dyeHex.value) stack.get(DataComponents.DYED_COLOR)?.let { add(dyeLine(it.rgb())) }
        }
        if (extra.isEmpty()) return
        val rarityIndex = LoreItemType.rarityLineIndex(lines.map(Component::getString))
        lines.addAll(if (rarityIndex >= 0) rarityIndex else lines.size, extra)
    }

    private fun addCountdownEnds(lines: MutableList<Component>) {
        val now = ZonedDateTime.now()
        var index = 1
        while (index < lines.size) {
            val end = LoreCountdowns.endLine(lines[index].string, now)
            if (end != null) {
                lines.add(index + 1, Component.literal(end).withStyle(Style.EMPTY.withItalic(false).withColor(ChatFormatting.DARK_GRAY)))
                index++
            }
            index++
        }
    }

    private fun missingLines(lines: List<Component>, applied: Set<String>): List<Component> {
        val pools = EnchantRepo.pools.value ?: return emptyList()
        val itemType = LoreItemType.fromLore(lines.map(Component::getString)) ?: return emptyList()
        val missing = MissingEnchants.missing(itemType, applied, pools)
        if (missing.isEmpty()) return emptyList()
        val catalog = EnchantRepo.catalog.value
        val names = missing.map { catalog?.displayName(it) ?: EnchantCatalog.fallbackName(it) }
        val font = Minecraft.getInstance().font
        val wrapped = MissingEnchants.wrap(names, MISSING_WIDTH) { font.width(it) }
        return buildList {
            add(Component.literal("missing enchants:").withStyle(Style.EMPTY.withItalic(false).withColor(ChatFormatting.GRAY)))
            wrapped.forEach { add(Component.literal(it).withStyle(Style.EMPTY.withItalic(false).withColor(ChatFormatting.DARK_GRAY))) }
            add(Component.empty())
        }
    }

    private fun dyeLine(rgb: Int): Component =
        Component.literal("dye: ").withStyle(Style.EMPTY.withItalic(false).withColor(ChatFormatting.GRAY))
            .append(Component.literal(DyeHex.format(rgb)).withStyle(Style.EMPTY.withItalic(false).withColor(ColorUtil.rgb(rgb))))

    private const val MISSING_WIDTH = 200
}

internal object DyeHex {
    fun format(rgb: Int): String = String.format(Locale.ROOT, "#%06X", rgb and 0xFFFFFF)
}
