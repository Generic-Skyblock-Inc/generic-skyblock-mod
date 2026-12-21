package dev.gsm.features.inventory

import dev.gsm.GsmMod
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.skyblock.SkyBlockItemData
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.ObtainedDate
import dev.gsm.util.ColorUtil
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.world.item.ItemStack
import java.time.ZonedDateTime
import java.util.Locale

@GsmFeature
internal object TooltipInfo : Feature(
    "tooltip_info", "Tooltip Info", "countdown end times, missing enchants, enchant progress and armor dye info", Category.INVENTORY,
) {
    private val countdownEnds = toggle("countdown_ends", "Show When Countdowns End").describedAs("adds the end time under lines like ends in")
    private val dyeHex = toggle("dye_hex", "Dye Hex on Armor", true)
    private val exoticTooltip = toggle("exotic_tooltip", "Exotic Armor Type", true)
    private val stackingEnchantProgress = toggle("stacking_enchant_progress", "Stacking Enchant Progress", true)
    private val evolvingItemProgress = toggle("evolving_item_progress", "Evolving Item Progress", true)
    private val missingEnchants = group("Missing Enchants") { toggle("missing_enchants", "Show Missing Enchants", true) }
    private val missingOnShift = group("Missing Enchants") { toggle("missing_on_shift", "Only While Holding Shift", true, visibleWhen = { missingEnchants.value }) }

    init {
        listen<TooltipEvent>(GsmMod.events) { event -> decorate(event.stack, event.lines) }
    }

    private fun decorate(stack: ItemStack, lines: MutableList<Component>) {
        if (lines.isEmpty()) return
        if (countdownEnds.value) addCountdownEnds(lines)
        val custom = if (exoticTooltip.value || stackingEnchantProgress.value || evolvingItemProgress.value) {
            SkyBlockItemData.tag(stack)
        } else {
            null
        }
        val itemId = if (custom != null && (exoticTooltip.value || evolvingItemProgress.value)) {
            SkyBlockItemUtil.metadata(stack).id
        } else {
            null
        }
        val extra = buildList {
            if (missingEnchants.value && (!missingOnShift.value || Minecraft.getInstance().hasShiftDown())) {
                val applied = EnchantRepo.applied(stack)
                if (applied.isNotEmpty()) addAll(missingLines(lines, applied))
            }
            if (stackingEnchantProgress.value && custom != null) {
                for (progress in StackingEnchantProgress.read(custom)) {
                    add(plainGrayLine(progress.format()))
                }
            }
            if (evolvingItemProgress.value && custom != null && itemId != null) {
                EvolvingItemProgress.read(itemId, custom)?.let { add(plainGrayLine(it.format())) }
            }
            val dyed = stack.get(DataComponents.DYED_COLOR)
            if (dyeHex.value && dyed != null) add(dyeLine(dyed.rgb()))
            if (exoticTooltip.value && dyed != null && custom != null && itemId != null) {
                exoticLine(itemId, dyed.rgb(), custom)?.let(::add)
            }
        }
        if (extra.isEmpty()) return
        val rarityIndex = LoreItemType.rarityLineIndex(lines.map(Component::getString))
        lines.addAll(if (rarityIndex >= 0) rarityIndex else lines.size, extra)
    }

    private fun exoticLine(id: String, rgb: Int, custom: CompoundTag): Component? {
        val expected = NeuRepo.hypixelItemMeta.value?.armorColorHex(id) ?: return null
        val type = ExoticArmor.classify(
            id = id,
            rgb = rgb,
            expectedHex = expected,
            hasDyeItem = custom.contains("dye_item"),
            obtainedMs = ObtainedDate.read(custom)?.toEpochMilli(),
        ) ?: return null
        return Component.literal("exotic: ").withStyle(Style.EMPTY.withItalic(false).withColor(ChatFormatting.GRAY))
            .append(Component.literal(type.label).withStyle(Style.EMPTY.withItalic(false).withColor(type.color)))
            .append(Component.literal(" (").withStyle(Style.EMPTY.withItalic(false).withColor(ChatFormatting.DARK_GRAY)))
            .append(Component.literal(DyeHex.format(rgb)).withStyle(Style.EMPTY.withItalic(false).withColor(ColorUtil.rgb(rgb))))
            .append(Component.literal(")").withStyle(Style.EMPTY.withItalic(false).withColor(ChatFormatting.DARK_GRAY)))
    }

    private fun plainGrayLine(text: String): Component =
        Component.literal(text).withStyle(Style.EMPTY.withItalic(false).withColor(ChatFormatting.GRAY))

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
