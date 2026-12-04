package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.core.component.DataComponents
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.item.Items
import java.text.NumberFormat
import java.util.Locale

@GsmFeature
internal object QuiverHud : Feature("quiver_hud", "Quiver HUD", "arrows left in your quiver", Category.GENERAL) {
    private val display = hud("hud", "Quiver", HudBounds(x = 0f, y = -78f, anchor = HudAnchor.BOTTOM_CENTER),
        listOf("quiver: flint arrow x1,234"))
    private val poisonDisplay = hud("poison_hud", "Arrow Poison", HudBounds(x = 0f, y = -92f, anchor = HudAnchor.BOTTOM_CENTER),
        listOf("toxic poison x64", "twilight poison x32"))
    private val showPoison = toggle("arrow_poison", "Arrow Poison HUD", true).describedAs("toxic and twilight poison in your inventory")
    private val onlyWithBow = toggle("only_with_bow", "Only While Holding a Bow", true)
    private val noArrowsAlert = toggle("no_arrows_alert", "No Arrows Alert", true)
    private val lowArrowsAlert = toggle("low_arrows_alert", "Low Arrows Alert", true)
    private val countFormat = NumberFormat.getIntegerInstance(Locale.US)
    private val previewContents = QuiverContents("Flint Arrow", 1234)
    private var quiver: QuiverContents? = null
    private var poison = emptyMap<ArrowPoison, Int>()
    private val previewPoison = mapOf(ArrowPoison.TOXIC to 64, ArrowPoison.TWILIGHT to 32)
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (++ticks % SCAN_INTERVAL_TICKS != 0) return@listen
            val stack = event.client.player?.inventory?.getItem(QUIVER_SLOT) ?: return@listen
            val lore = stack.get(DataComponents.LORE)?.lines()?.map { it.string }.orEmpty()
            QuiverParser.contents(stack.hoverName.string, lore)?.let { contents ->
                if (QuiverParser.droppedLow(quiver, contents)) lowAlert(contents.count)
                quiver = contents
            }
            poison = if (showPoison.value) {
                ArrowPoison.count(event.client.player?.inventory?.nonEquipmentItems.orEmpty().map { SkyBlockItemUtil.metadata(it).id to it.count })
            } else {
                emptyMap()
            }
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            when (val warning = QuiverParser.warning(event.plain)) {
                QuiverWarning.Empty -> if (noArrowsAlert.value) alert("no arrows left", "refill your quiver")
                is QuiverWarning.Low -> lowAlert(warning.left)
                null -> {}
            }
        }
        HudManager.registerCustomHud(this, display) { preview ->
            val shown = if (preview) previewContents else quiver
            if (shown == null || (!preview && onlyWithBow.value && !holdingBow())) null else HudContent(listOf(line(shown)))
        }
        HudManager.registerCustomHud(this, poisonDisplay) { preview ->
            val shown = if (preview) previewPoison else poison
            when {
                !preview && (!showPoison.value || (onlyWithBow.value && !holdingBow())) -> null
                shown.isEmpty() -> null
                else -> HudContent(shown.map { (kind, count) -> poisonLine(kind, count) })
            }
        }
    }

    override fun onDisable() {
        quiver = null
        poison = emptyMap()
    }

    private fun poisonLine(kind: ArrowPoison, count: Int) = HudLine(listOf(
        HudSpan(kind.label, kind.color),
        HudSpan(" x${countFormat.format(count)}", HudText.VALUE),
    ))

    private fun lowAlert(left: Int) {
        if (lowArrowsAlert.value) alert("low arrows", "${countFormat.format(left)} left")
    }

    private fun alert(title: String, subtitle: String) =
        PopupManager.banner(title, subtitle, sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "quiver_hud:arrows")

    private fun holdingBow(): Boolean = Minecraft.getInstance().player?.mainHandItem?.`is`(Items.BOW) == true

    private fun line(contents: QuiverContents) = HudLine(listOf(
        HudSpan("quiver: ", HudText.LABEL),
        HudSpan(contents.arrow.lowercase(Locale.ROOT), HudText.VALUE),
        HudSpan(" x${countFormat.format(contents.count)}", countColor(contents.count)),
    ))

    private fun countColor(count: Int): Int {
        val fraction = count.toDouble() / QuiverParser.CAPACITY
        return when {
            fraction >= 0.5 -> HudText.GOOD
            !QuiverParser.isLow(count) -> HudText.WARN
            else -> HudText.BAD
        }
    }

    private const val QUIVER_SLOT = 8
    private const val SCAN_INTERVAL_TICKS = 10
}

internal data class QuiverContents(val arrow: String, val count: Int)

internal enum class ArrowPoison(val id: String, val label: String, val color: Int) {
    TOXIC("TOXIC_ARROW_POISON", "toxic poison", HudText.GREEN),
    TWILIGHT("TWILIGHT_ARROW_POISON", "twilight poison", 0xFFFF55FF.toInt());

    companion object {
        private val byId = entries.associateBy { it.id }

        fun count(stacks: List<Pair<String?, Int>>): Map<ArrowPoison, Int> {
            val totals = sortedMapOf<ArrowPoison, Int>()
            for ((id, amount) in stacks) {
                val kind = byId[id] ?: continue
                totals[kind] = (totals[kind] ?: 0) + amount
            }
            return totals
        }
    }
}

internal sealed interface QuiverWarning {
    data object Empty : QuiverWarning
    data class Low(val left: Int) : QuiverWarning
}

internal object QuiverParser {
    const val CAPACITY = 2880
    private const val LOW_FRACTION = 0.15
    private val remaining = Regex("""^Arrows Remaining: ([\d,]+)""")
    private val empty = Regex("""^QUIVER! You have run out of .+s!$""")
    private val low = Regex("""^QUIVER! You only have ([\d,]+) (?:.+ )?arrows? left[!.]?$""", RegexOption.IGNORE_CASE)

    fun contents(name: String, lore: List<String>): QuiverContents? {
        val count = lore.firstNotNullOfOrNull { remaining.find(stripFormatting(it).trim()) }
            ?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedInt) ?: return null
        return QuiverContents(stripFormatting(name).trim(), count)
    }

    fun isLow(count: Int): Boolean = count < CAPACITY * LOW_FRACTION

    fun droppedLow(previous: QuiverContents?, current: QuiverContents): Boolean =
        previous != null && previous.arrow == current.arrow && !isLow(previous.count) && isLow(current.count) && current.count > 0

    fun warning(message: String): QuiverWarning? {
        val text = stripFormatting(message).trim()
        if (empty.matches(text)) return QuiverWarning.Empty
        return low.matchEntire(text)?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedInt)?.let(QuiverWarning::Low)
    }
}
