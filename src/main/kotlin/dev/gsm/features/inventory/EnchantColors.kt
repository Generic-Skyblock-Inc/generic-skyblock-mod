package dev.gsm.features.inventory

import dev.gsm.GsmMod
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuConstants
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockItemData
import dev.gsm.core.skyblock.SkyBlockRarity
import dev.gsm.util.ColorUtil
import dev.gsm.util.JsonFiles
import dev.gsm.util.SkyBlockNumbers
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.Style
import net.minecraft.world.item.ItemStack
import java.util.Locale

@GsmFeature
internal object EnchantColors : Feature("enchant_colors", "Enchant Colors", "colors enchants by tier", Category.INVENTORY) {
    private val boldPerfect = group("Style") { toggle("bold_perfect", "Bold Max Level", true) }
    private val arabicLevels = group("Style") { toggle("arabic_levels", "Levels as Numbers") }
    private val perfectColor = group("Colors") { color("perfect_color", "Max Level", 0xFFFFAA00.toInt()) }
    private val greatColor = group("Colors") { color("great_color", "Above Good", 0xFF55FFFF.toInt()) }
    private val goodColor = group("Colors") { color("good_color", "Good", 0xFF5555FF.toInt()) }
    private val poorColor = group("Colors") { color("poor_color", "Below Good", 0xFFAAAAAA.toInt()) }
    private val ultimateColor = group("Colors") { color("ultimate_color", "Ultimate", 0xFFFF55FF.toInt()) }

    private const val CACHE_SIZE = 256
    private val unchanged: Component = Component.empty()
    private val recolored = object : LinkedHashMap<String, Component>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Component>): Boolean = size > CACHE_SIZE
    }
    private var cachedCatalog: EnchantCatalog? = null
    private var cachedRevision = -1L

    init {
        listen<TooltipEvent>(GsmMod.events) { event -> recolor(event.stack, event.lines) }
    }

    private fun recolor(stack: ItemStack, lines: MutableList<Component>) {
        if (lines.isEmpty() || EnchantRepo.applied(stack).isEmpty()) return
        val catalog = EnchantRepo.catalog.value ?: return
        val revision = configRevision.value
        if (catalog !== cachedCatalog || revision != cachedRevision) {
            recolored.clear()
            cachedCatalog = catalog
            cachedRevision = revision
        }
        for (index in 1 until lines.size) {
            val text = lines[index].string
            val line = recolored.getOrPut(text) { recolorLine(text, catalog) }
            if (line !== unchanged) lines[index] = line
        }
    }

    private fun recolorLine(text: String, catalog: EnchantCatalog): Component {
        val segments = LoreEnchantColors.segments(text, catalog, arabicLevels.value) ?: return unchanged
        return segments.fold(Component.empty()) { line, segment -> line.append(render(segment)) }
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
}

internal object EnchantRepo {
    val catalog = SkyHanniRepo.constant("Enchants", EnchantCatalog::parse)
    val pools = NeuConstants.file("enchants.json", EnchantPools::parse)

    fun applied(stack: ItemStack): Set<String> {
        val custom = SkyBlockItemData.tag(stack) ?: return emptySet()
        val enchantments = custom.getCompound("enchantments").orElse(null) ?: return emptySet()
        return enchantments.keySet().mapTo(mutableSetOf()) { it.lowercase(Locale.ROOT) }
    }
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
            val root = JsonFiles.compactJson.decodeFromString<EnchantsJson>(content)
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
            val root = JsonFiles.compactJson.decodeFromString<EnchantsJson>(content)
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
        """^(?:a )?(?:SHINY )?(?:${SkyBlockRarity.LABEL_PATTERN})(?: (?:DUNGEON )?([A-Z][A-Z ]*?))?(?: \(ID [A-Z]\d+\))?(?: a)?$""",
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
            val level = numeral.toIntOrNull() ?: SkyBlockNumbers.parseRomanNumeral(numeral) ?: return null
            result += EnchantSegment.Enchant(if (arabicLevels) "$name $level" else "$name $numeral", info.tier(level))
            when {
                tail == ", " -> result += EnchantSegment.Separator(tail)
                tail.isNotEmpty() -> result += EnchantSegment.Progress(tail)
            }
        }
        return result.takeIf { it.isNotEmpty() }
    }
}
