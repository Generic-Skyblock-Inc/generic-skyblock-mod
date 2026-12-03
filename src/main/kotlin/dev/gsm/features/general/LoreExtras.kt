package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.RepoData
import dev.gsm.core.repo.repoCacheDir
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.util.ColorUtil
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.Style
import net.minecraft.world.item.ItemStack
import java.time.ZonedDateTime
import java.util.Locale

@GsmFeature
internal object LoreExtras : Feature("lore_extras", "Lore Extras", "extra info on item tooltips", Category.GENERAL) {
    private val enchantColors = group("Enchant Colors") { toggle("enchant_colors", "Color Enchants by Tier", true) }
    private val perfectColor = group("Enchant Colors") { color("perfect_color", "Max Level", 0xFFFFAA00.toInt()) }
    private val greatColor = group("Enchant Colors") { color("great_color", "Above Good", 0xFF55FFFF.toInt()) }
    private val goodColor = group("Enchant Colors") { color("good_color", "Good", 0xFF5555FF.toInt()) }
    private val poorColor = group("Enchant Colors") { color("poor_color", "Below Good", 0xFFAAAAAA.toInt()) }
    private val ultimateColor = group("Enchant Colors") { color("ultimate_color", "Ultimate", 0xFFFF55FF.toInt()) }
    private val boldPerfect = group("Enchant Colors") { toggle("bold_perfect", "Bold Max Level", true) }
    private val arabicLevels = group("Enchant Colors") { toggle("arabic_levels", "Levels as Numbers") }
    private val countdownEnds = toggle("countdown_ends", "Show When Countdowns End").describedAs("adds the end time under lines like ends in")
    private val dyeHex = toggle("dye_hex", "Dye Hex on Armor", true)
    private val missingEnchants = group("Missing Enchants") { toggle("missing_enchants", "Show Missing Enchants", true) }
    private val missingOnShift = group("Missing Enchants") { toggle("missing_on_shift", "Only While Holding Shift", true) }

    private val enchantCatalog = SkyHanniRepo.constant("Enchants", EnchantCatalog::parse)
    private val neuConstants = RepoData(NEU_RAW_URL) { repoCacheDir.resolve("neu-constants") }
    private val enchantPools = neuConstants.file("constants/enchants.json", EnchantPools::parse)

    init {
        ClientLifecycleEvents.CLIENT_STOPPING.register { neuConstants.close() }
        listen<TooltipEvent>(GsmMod.events) { event -> decorate(event.stack, event.lines) }
    }

    private fun decorate(stack: ItemStack, lines: MutableList<Component>) {
        if (lines.isEmpty()) return
        val applied = appliedEnchants(stack)
        val catalog = enchantCatalog.value
        if (enchantColors.value && catalog != null && applied.isNotEmpty()) {
            recolorEnchantLines(lines, catalog)
        }
        if (countdownEnds.value) addCountdownEnds(lines)
        val rarityIndex = LoreItemType.rarityLineIndex(lines.map(Component::getString))
        val insertAt = if (rarityIndex >= 0) rarityIndex else lines.size
        val extra = buildList {
            if (missingEnchants.value && applied.isNotEmpty() && (!missingOnShift.value || Minecraft.getInstance().hasShiftDown())) {
                addAll(missingLines(lines, applied, catalog))
            }
            if (dyeHex.value) stack.get(DataComponents.DYED_COLOR)?.let { add(dyeLine(it.rgb())) }
        }
        if (extra.isNotEmpty()) lines.addAll(insertAt, extra)
    }

    private fun recolorEnchantLines(lines: MutableList<Component>, catalog: EnchantCatalog) {
        for (index in 1 until lines.size) {
            val segments = LoreEnchantColors.segments(lines[index].string, catalog, arabicLevels.value) ?: continue
            lines[index] = segments.fold(Component.empty()) { line, segment -> line.append(render(segment)) }
        }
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

    private fun render(segment: EnchantSegment): MutableComponent = when (segment) {
        is EnchantSegment.Enchant -> Component.literal(segment.text).withStyle(tierStyle(segment.tier))
        is EnchantSegment.Separator -> Component.literal(segment.text).withStyle(Style.EMPTY.withItalic(false).withColor(ChatFormatting.GRAY))
        is EnchantSegment.Progress -> Component.literal(segment.text).withStyle(Style.EMPTY.withItalic(false).withColor(ChatFormatting.DARK_GRAY))
    }

    private fun tierStyle(tier: EnchantTier): Style {
        val color = when (tier) {
            EnchantTier.PERFECT -> perfectColor.value
            EnchantTier.GREAT -> greatColor.value
            EnchantTier.GOOD -> goodColor.value
            EnchantTier.POOR -> poorColor.value
            EnchantTier.ULTIMATE -> ultimateColor.value
        }
        val bold = tier == EnchantTier.ULTIMATE || (tier == EnchantTier.PERFECT && boldPerfect.value)
        return Style.EMPTY.withItalic(false).withColor(ColorUtil.rgb(color)).withBold(bold)
    }

    private fun missingLines(lines: List<Component>, applied: Set<String>, catalog: EnchantCatalog?): List<Component> {
        val pools = enchantPools.value ?: return emptyList()
        val itemType = LoreItemType.fromLore(lines.map(Component::getString)) ?: return emptyList()
        val missing = MissingEnchants.missing(itemType, applied, pools)
        if (missing.isEmpty()) return emptyList()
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

    private fun appliedEnchants(stack: ItemStack): Set<String> {
        val custom = stack.get(DataComponents.CUSTOM_DATA) ?: return emptySet()
        val enchantments = custom.copyTag().getCompound("enchantments").orElse(null) ?: return emptySet()
        return enchantments.keySet().mapTo(mutableSetOf()) { it.lowercase(Locale.ROOT) }
    }

    private const val NEU_RAW_URL = "https://raw.githubusercontent.com/NotEnoughUpdates/NotEnoughUpdates-REPO/master"
    private const val MISSING_WIDTH = 200
}

internal enum class EnchantTier { PERFECT, GREAT, GOOD, POOR, ULTIMATE }

internal data class EnchantInfo(val loreName: String, val nbtName: String, val goodLevel: Int, val maxLevel: Int, val ultimate: Boolean) {
    fun tier(level: Int): EnchantTier = when {
        ultimate -> EnchantTier.ULTIMATE
        level >= maxLevel -> EnchantTier.PERFECT
        level > goodLevel -> EnchantTier.GREAT
        level == goodLevel -> EnchantTier.GOOD
        else -> EnchantTier.POOR
    }
}

internal class EnchantCatalog(enchants: List<EnchantInfo>) {
    private val byLore = enchants.associateBy { it.loreName.lowercase(Locale.ROOT) }
    private val byNbt = enchants.associateBy { it.nbtName.lowercase(Locale.ROOT) }

    fun fromLore(name: String): EnchantInfo? = byLore[name.lowercase(Locale.ROOT)]

    fun displayName(nbtName: String): String = byNbt[nbtName.lowercase(Locale.ROOT)]?.loreName ?: fallbackName(nbtName)

    @Serializable
    private data class EnchantJson(val loreName: String, val nbtName: String, val goodLevel: Int = 0, val maxLevel: Int = 0)

    @Serializable
    private data class EnchantsJson(
        @SerialName("NORMAL") val normal: Map<String, EnchantJson> = emptyMap(),
        @SerialName("ULTIMATE") val ultimate: Map<String, EnchantJson> = emptyMap(),
        @SerialName("STACKING") val stacking: Map<String, EnchantJson> = emptyMap(),
    )

    companion object {
        fun parse(content: String): EnchantCatalog {
            val root = SkyHanniRepo.json.decodeFromString<EnchantsJson>(content)
            fun infos(group: Map<String, EnchantJson>, ultimate: Boolean) =
                group.values.map { EnchantInfo(it.loreName, it.nbtName, it.goodLevel, it.maxLevel, ultimate) }
            val all = infos(root.normal, false) + infos(root.stacking, false) + infos(root.ultimate, true)
            require(all.isNotEmpty()) { "No enchants" }
            return EnchantCatalog(all)
        }

        fun fallbackName(nbtName: String): String =
            nbtName.lowercase(Locale.ROOT).split('_').filter(String::isNotEmpty)
                .joinToString(" ") { word -> word.replaceFirstChar { it.titlecase(Locale.ROOT) } }
    }
}

internal class EnchantPools(private val byItemType: Map<String, List<String>>, val conflicts: List<Set<String>>) {
    fun forType(itemType: String): List<String> = byItemType[normalizeType(itemType)].orEmpty()

    @Serializable
    private data class EnchantsJson(
        val enchants: Map<String, List<String>> = emptyMap(),
        @SerialName("enchant_pools") val pools: List<List<String>> = emptyList(),
    )

    companion object {
        fun parse(content: String): EnchantPools {
            val root = SkyHanniRepo.json.decodeFromString<EnchantsJson>(content)
            require(root.enchants.isNotEmpty()) { "No enchant pools" }
            val byType = mutableMapOf<String, MutableList<String>>()
            for ((type, ids) in root.enchants) {
                val merged = byType.getOrPut(normalizeType(type)) { mutableListOf() }
                ids.map { it.lowercase(Locale.ROOT) }.filterTo(merged) { it !in merged }
            }
            return EnchantPools(byType, root.pools.map { pool -> pool.mapTo(mutableSetOf()) { it.lowercase(Locale.ROOT) } })
        }

        fun normalizeType(type: String): String = type.uppercase(Locale.ROOT).filterNot { it == ' ' || it == '_' }
    }
}

internal object MissingEnchants {
    fun missing(itemType: String, applied: Set<String>, pools: EnchantPools): List<String> {
        val blocked = pools.conflicts.filter { pool -> pool.any(applied::contains) }.flatMapTo(mutableSetOf()) { it }
        return pools.forType(itemType).filter { it !in applied && it !in blocked }
    }

    fun wrap(names: List<String>, maxWidth: Int, width: (String) -> Int): List<String> {
        val lines = mutableListOf<String>()
        var current = ""
        for (name in names) {
            val candidate = if (current.isEmpty()) name else "$current, $name"
            if (current.isNotEmpty() && width(candidate) > maxWidth) {
                lines += "$current,"
                current = name
            } else {
                current = candidate
            }
        }
        if (current.isNotEmpty()) lines += current
        return lines
    }
}

internal object LoreItemType {
    private val rarityLine = Regex(
        """^(?:a )?(?:SHINY )?(?:VERY SPECIAL|UNOBTAINABLE|COMMON|UNCOMMON|RARE|EPIC|LEGENDARY|MYTHIC|DIVINE|SPECIAL|ULTIMATE|ADMIN)(?: (?:DUNGEON )?([A-Z][A-Z ]*?))?(?: \(ID [A-Z]\d+\))?(?: a)?$""",
    )

    fun rarityLineIndex(lines: List<String>): Int = lines.indexOfLast { rarityLine.matches(it.trim()) }

    fun fromLore(lines: List<String>): String? {
        val index = rarityLineIndex(lines)
        if (index < 0) return null
        return rarityLine.matchEntire(lines[index].trim())?.groupValues?.get(1)?.takeIf(String::isNotBlank)
    }
}

internal sealed interface EnchantSegment {
    data class Enchant(val text: String, val tier: EnchantTier) : EnchantSegment
    data class Separator(val text: String) : EnchantSegment
    data class Progress(val text: String) : EnchantSegment
}

internal object LoreEnchantColors {
    private const val TAIL = """(?:, |$| \d{1,3}(?:[,.]\d{1,3})*[kKmMbB]?$)"""
    private val exclusive = Regex("""^(?:[A-Za-z][A-Za-z '-]+ (?:[IVXLCDM]+|\d+)$TAIL)+$""")
    private val enchant = Regex("""(?<=^|, )([A-Za-z][A-Za-z '-]+) ([IVXLCDM]+|\d+)($TAIL)""")

    fun segments(line: String, catalog: EnchantCatalog, arabicLevels: Boolean = false): List<EnchantSegment>? {
        if (!exclusive.matches(line)) return null
        val result = mutableListOf<EnchantSegment>()
        for (match in enchant.findAll(line)) {
            val (name, numeral, tail) = match.destructured
            val info = catalog.fromLore(name) ?: return null
            val level = numeral.toIntOrNull() ?: romanToInt(numeral) ?: return null
            result += EnchantSegment.Enchant(if (arabicLevels) "$name $level" else "$name $numeral", info.tier(level))
            when {
                tail == ", " -> result += EnchantSegment.Separator(tail)
                tail.isNotEmpty() -> result += EnchantSegment.Progress(tail)
            }
        }
        return result.takeIf { it.isNotEmpty() }
    }

    fun romanToInt(numeral: String): Int? {
        val values = numeral.map { romanValues[it] ?: return null }
        return values.indices.sumOf { index ->
            val value = values[index]
            if (index + 1 < values.size && values[index + 1] > value) -value else value
        }
    }

    private val romanValues = mapOf('I' to 1, 'V' to 5, 'X' to 10, 'L' to 50, 'C' to 100, 'D' to 500, 'M' to 1000)
}

internal object DyeHex {
    fun format(rgb: Int): String = String.format(Locale.ROOT, "#%06X", rgb and 0xFFFFFF)
}
