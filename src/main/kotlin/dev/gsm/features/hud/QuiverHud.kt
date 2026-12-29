package dev.gsm.features.hud

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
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
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatInteger
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.core.component.DataComponents
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.item.Items

@GsmFeature
internal object QuiverHud : Feature("quiver_hud", "Quiver HUD", "arrows left in your quiver", Category.HUD) {
    private val showHud = group("HUDs") { toggle("show_hud", "Quiver HUD", true) }
    private val display = group("HUDs") {
        hud("hud", "Quiver", HudBounds(x = 0f, y = -78f, anchor = HudAnchor.BOTTOM_CENTER),
            listOf("Flint Arrow x1,234"), toggle = showHud)
    }
    private val showPoison = group("HUDs") {
        toggle("arrow_poison", "Arrow Poison HUD", true).describedAs("toxic and twilight poison in your inventory")
    }
    private val poisonDisplay = group("HUDs") {
        hud("poison_hud", "Arrow Poison", HudBounds(x = 0f, y = -92f, anchor = HudAnchor.BOTTOM_CENTER),
            listOf("Toxic Poison x64", "Twilight Poison x32"), toggle = showPoison)
    }
    private val onlyWithBow = group("HUDs") { toggle("only_with_bow", "Only While Holding a Bow", true) }
    private val noArrowsAlert = group("Alerts") { toggle("no_arrows_alert", "No Arrows Alert", true) }
    private val lowArrowsAlert = group("Alerts") { toggle("low_arrows_alert", "Low Arrows Alert", true) }
    private val lowArrowPercent = group("Alerts") {
        slider("low_arrow_percent", "Low Arrow Threshold %", 15.0, 1.0..50.0) { lowArrowsAlert.value }
    }
    private val previewContents = QuiverContents("Flint Arrow", 1234)
    private var quiver: QuiverContents? = null
    private var poison = emptyMap<ArrowPoison, Int>()
    private val previewPoison = mapOf(ArrowPoison.TOXIC to 64, ArrowPoison.TWILIGHT to 32)
    private var ticks = 0
    private var emptyAlertTicks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (!GsmMod.skyBlock.inSkyBlock) {
                clear()
                return@listen
            }
            if (emptyAlertTicks > 0 && --emptyAlertTicks == 0 && noArrowsAlert.value) {
                alert("no arrows left", "refill your quiver")
            }
            if (++ticks % SCAN_INTERVAL_TICKS != 0) return@listen
            val player = event.client.player ?: return@listen
            val stack = player.inventory.getItem(QUIVER_SLOT)
            val contents = stackContents(stack)
            if (contents != null) {
                if (QuiverParser.droppedLow(quiver, contents, lowFraction())) lowAlert(contents.count)
                quiver = contents
            }
            poison = if (showPoison.value) {
                ArrowPoison.count(player.inventory.nonEquipmentItems.map { SkyBlockItemUtil.metadata(it).id to it.count })
            } else {
                emptyMap()
            }
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || !GsmMod.skyBlock.inSkyBlock) return@listen
            when (val warning = QuiverParser.warning(event.plain)) {
                QuiverWarning.Empty -> {
                    quiver = quiver?.copy(count = 0)
                    emptyAlertTicks = 5
                }
                is QuiverWarning.Low -> {
                    emptyAlertTicks = 0
                    quiver = quiver?.copy(count = warning.left)
                    lowAlert(warning.left)
                }
                null -> {
                    val update = QuiverParser.chatUpdate(event.plain) ?: return@listen
                    emptyAlertTicks = 0
                    when (update) {
                        is QuiverChatUpdate.Swapped -> {
                            quiver = when {
                                update.count != null -> QuiverContents(update.arrow, update.count)
                                quiver?.arrow.equals(update.arrow, ignoreCase = true) -> quiver
                                else -> null
                            }
                        }
                        QuiverChatUpdate.Cleared -> quiver = null
                    }
                }
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, display) { preview ->
            val shown = if (preview) previewContents else quiver.takeIf { GsmMod.skyBlock.inSkyBlock }
            if (shown == null || (!preview && onlyWithBow.value && !holdingBow())) null else HudContent(listOf(line(shown)))
        }
        HudManager.registerCustomHud(this, poisonDisplay) { preview ->
            val shown = if (preview) previewPoison else poison
            when {
                !preview && (!GsmMod.skyBlock.inSkyBlock || !showPoison.value || (onlyWithBow.value && !holdingBow())) -> null
                shown.isEmpty() -> null
                else -> HudContent(shown.map { (kind, count) -> poisonLine(kind, count) })
            }
        }
    }

    override fun onDisable() = clear()

    internal fun cachedArrowCount(): Int = if (GsmMod.skyBlock.inSkyBlock) quiver?.count ?: 0 else 0

    internal fun isQuiverStack(stack: net.minecraft.world.item.ItemStack): Boolean = stackContents(stack) != null

    internal fun stackContents(stack: net.minecraft.world.item.ItemStack): QuiverContents? {
        if (stack.isEmpty) return null
        val lore = stack.get(DataComponents.LORE)?.lines()?.map { it.string }.orEmpty()
        return QuiverParser.contents(stack.hoverName.string, lore)
    }

    private fun lowFraction(): Double = lowArrowPercent.value / 100.0

    private fun clear() {
        emptyAlertTicks = 0
        quiver = null
        poison = emptyMap()
    }

    private fun poisonLine(kind: ArrowPoison, count: Int) = HudLine(listOf(
        HudSpan(kind.label, kind.color),
        HudSpan(" x${formatInteger(count)}", HudText.VALUE),
    ), HudItems.icon(kind.id))

    private fun lowAlert(left: Int) {
        if (lowArrowsAlert.value) alert("low arrows", "${formatInteger(left)} left")
    }

    private fun alert(title: String, subtitle: String) =
        PopupManager.banner(title, subtitle, sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "quiver_hud:arrows")

    private fun holdingBow(): Boolean = Minecraft.getInstance().player?.mainHandItem?.`is`(Items.BOW) == true

    private fun line(contents: QuiverContents) = HudItems.line(
        contents.arrow, HudSpan(" x${formatInteger(contents.count)}", countColor(contents.count)), fallback = HudText.VALUE,
    )

    private fun countColor(count: Int): Int {
        val fraction = count.toDouble() / QuiverParser.CAPACITY
        return when {
            fraction >= 0.5 -> HudText.GOOD
            !QuiverParser.isLow(count, lowFraction()) -> HudText.WARN
            else -> HudText.BAD
        }
    }

    internal const val QUIVER_SLOT = 8
    private const val SCAN_INTERVAL_TICKS = 10
}

internal data class QuiverContents(val arrow: String, val count: Int)

internal enum class ArrowPoison(val id: String, val label: String, val color: Int) {
    TOXIC("TOXIC_ARROW_POISON", "Toxic Poison", HudText.GREEN),
    TWILIGHT("TWILIGHT_ARROW_POISON", "Twilight Poison", 0xFFFF55FF.toInt());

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

internal sealed interface QuiverChatUpdate {
    data class Swapped(val arrow: String, val count: Int?) : QuiverChatUpdate
    data object Cleared : QuiverChatUpdate
}

internal object QuiverParser {
    const val CAPACITY = 2880
    private const val LOW_FRACTION = 0.15
    private val remaining = Regex("""^Arrows Remaining: ([\d,]+)""")
    private val empty = Regex("""^QUIVER! You have run out of .+s!$""")
    private val low = Regex("""^QUIVER! You only have ([\d,]+) (?:.+ )?arrows? left[!.]?$""", RegexOption.IGNORE_CASE)
    private val swap = Regex("""^(?:You set your selected arrow type to|Your quiver has switched to shooting) (.+?)(?:\s*\(([\d,]+)\))?!$""", RegexOption.IGNORE_CASE)
    private val cleared = Regex("""^(?:Cleared your quiver|Your quiver is now completely empty)!$""", RegexOption.IGNORE_CASE)

    fun contents(name: String, lore: List<String>): QuiverContents? {
        val count = lore.firstNotNullOfOrNull { remaining.find(stripFormatting(it).trim()) }
            ?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedInt) ?: return null
        return QuiverContents(stripFormatting(name).trim(), count)
    }

    fun isLow(count: Int, lowFraction: Double = LOW_FRACTION): Boolean = count < CAPACITY * lowFraction

    fun droppedLow(previous: QuiverContents?, current: QuiverContents, lowFraction: Double = LOW_FRACTION): Boolean =
        previous != null && previous.arrow == current.arrow && !isLow(previous.count, lowFraction) &&
            isLow(current.count, lowFraction) && current.count > 0

    fun warning(message: String): QuiverWarning? {
        val text = stripFormatting(message).trim()
        if (empty.matches(text)) return QuiverWarning.Empty
        return low.matchEntire(text)?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedInt)?.let(QuiverWarning::Low)
    }

    fun chatUpdate(message: String): QuiverChatUpdate? {
        val text = stripFormatting(message).trim()
        if (cleared.matches(text)) return QuiverChatUpdate.Cleared
        val match = swap.matchEntire(text) ?: return null
        val arrow = match.groupValues[1].trim()
        val count = match.groupValues[2].takeIf(String::isNotEmpty)?.let(SkyBlockNumbers::parseGroupedInt)
        return QuiverChatUpdate.Swapped(arrow, count)
    }
}
