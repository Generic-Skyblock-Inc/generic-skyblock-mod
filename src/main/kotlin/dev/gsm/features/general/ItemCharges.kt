package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.formatCoins
import dev.gsm.util.nowMs
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import dev.gsm.util.stripFormatting
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FormattedText
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.CustomData
import java.text.NumberFormat
import java.util.Locale
import java.util.Optional
import java.util.WeakHashMap

@GsmFeature
internal object ItemCharges : Feature("item_charges", "Item Charges", "ticker charges, sceptre hits and sword kills on slots", Category.GENERAL) {
    private val tickers = toggle("tickers", "Ticker Charges", true)
    private val sceptreHits = toggle("sceptre_hits", "Implosion and Sceptre Hits", true)
    private val swordKills = toggle("sword_kills", "Sword Kills", true)
    private val soulflow = toggle("soulflow", "Soulflow HUD", true)
    private val soulflowHud = hud("soulflow_hud", "Soulflow", HudBounds(x = -8f, y = -40f, anchor = HudAnchor.BOTTOM_RIGHT),
        listOf("soulflow: 12,345"))
    private var tickerMark: ChargeMark? = null
    private var sceptreMark: ChargeMark? = null
    private var soulflowAmount: Long? = null
    private val killCache = WeakHashMap<ItemStack, SwordKills>()
    private val numbers = NumberFormat.getIntegerInstance(Locale.US)
    private val legacyCodes = "0123456789abcdef".mapNotNull { code ->
        ChatFormatting.getByCode(code)?.let(TextColor::fromLegacyFormat)?.let { it.value to code }
    }.toMap()

    private data class ChargeMark(val itemKey: String, val text: String, val color: Int, val at: Long, val ttlMs: Long) {
        fun shownFor(key: String, now: Long): Boolean = key == itemKey && now - at <= ttlMs
    }

    private data class SwordKills(val data: CustomData?, val kills: Int?)

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            val now = nowMs()
            if (event.actionbar) {
                if (tickers.value) updateTickers(event.formatted, now)
            } else if (sceptreHits.value) {
                ItemChargeParser.sceptreHits(event.plain)?.let { hits ->
                    heldKey()?.let { sceptreMark = ChargeMark(it, hits.toString(), SCEPTRE_COLOR, now, SCEPTRE_SHOW_MS) }
                }
            }
        }
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            ItemChargeParser.soulflow(event.lines)?.let { soulflowAmount = it }
        }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            if (!GsmMod.skyBlock.inSkyBlock) return@listen
            val now = nowMs()
            for (slot in event.screen.menu.slots) {
                if (!slot.isActive || !slot.hasItem()) continue
                val (text, color) = slotText(slot.item, now) ?: continue
                drawBadge(event.graphics, slotScreenX(event.screen, slot), slotScreenY(event.screen, slot), text, color)
            }
        }
        listen<HudRenderEvent>(GsmMod.events) { event -> if (GsmMod.skyBlock.inSkyBlock) drawHotbar(event.graphics) }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerTextHud(this, soulflowHud) {
            val amount = soulflowAmount
            if (!soulflow.value || amount == null || !GsmMod.skyBlock.inSkyBlock) emptyList() else listOf("soulflow: ${numbers.format(amount)}")
        }
    }

    override fun onDisable() = clear()

    private fun clear() {
        tickerMark = null
        sceptreMark = null
        soulflowAmount = null
        killCache.clear()
    }

    private fun updateTickers(actionbar: Component, now: Long) {
        val key = heldKey() ?: return
        val parsed = ItemChargeParser.tickers(legacyText(actionbar))
        tickerMark = when {
            parsed != null -> ChargeMark(key, "${parsed.usable}/${parsed.max}",
                if (parsed.usable > 0) TICKER_READY_COLOR else TICKER_EMPTY_COLOR, now, TICKER_SHOW_MS)
            tickerMark?.itemKey == key -> null
            else -> tickerMark
        }
    }

    private fun heldKey(): String? {
        val stack = Minecraft.getInstance().player?.mainHandItem ?: return null
        return itemKey(stack)
    }

    private fun itemKey(stack: ItemStack): String? {
        if (stack.isEmpty) return null
        val data = SkyBlockItemUtil.metadata(stack)
        return data.uuid ?: data.id
    }

    private fun slotText(stack: ItemStack, now: Long): Pair<String, Int>? {
        val key = itemKey(stack) ?: return null
        tickerMark?.takeIf { tickers.value && it.shownFor(key, now) }?.let { return it.text to it.color }
        sceptreMark?.takeIf { sceptreHits.value && it.shownFor(key, now) }?.let { return it.text to it.color }
        if (swordKills.value) swordKills(stack)?.let { return formatCoins(it.toDouble()) to KILLS_COLOR }
        return null
    }

    private fun swordKills(stack: ItemStack): Int? {
        val data = stack.get(DataComponents.CUSTOM_DATA)
        killCache[stack]?.takeIf { it.data === data }?.let { return it.kills }
        val kills = data?.copyTag()?.getInt(SWORD_KILLS_KEY)?.orElse(null)?.takeIf { it > 0 }
        killCache[stack] = SwordKills(data, kills)
        return kills
    }

    private fun drawHotbar(graphics: GuiGraphicsExtractor) {
        val player = Minecraft.getInstance().player ?: return
        val now = nowMs()
        val center = graphics.guiWidth() / 2
        val y = graphics.guiHeight() - HOTBAR_BOTTOM_OFFSET
        for (index in 0 until HOTBAR_SLOTS) {
            val (text, color) = slotText(player.inventory.getItem(index), now) ?: continue
            drawBadge(graphics, center - HOTBAR_HALF_WIDTH + index * HOTBAR_SLOT_STEP + 2, y, text, color)
        }
    }

    private fun drawBadge(graphics: GuiGraphicsExtractor, x: Int, y: Int, text: String, color: Int) =
        drawFittedSlotBadge(graphics, x, y, text, color, BADGE_SCALE, topLeft = false)

    private fun legacyText(component: Component): String = buildString {
        component.visit(FormattedText.StyledContentConsumer<Unit> { style, text ->
            style.color?.let { legacyCodes[it.value] }?.let { append('§').append(it) }
            append(text)
            Optional.empty()
        }, Style.EMPTY)
    }

    private const val SWORD_KILLS_KEY = "sword_kills"
    private const val TICKER_SHOW_MS = 3_000L
    private const val SCEPTRE_SHOW_MS = 5_000L
    private const val BADGE_SCALE = 0.6f
    private const val TICKER_READY_COLOR = 0xFFFFFF55.toInt()
    private const val TICKER_EMPTY_COLOR = 0xFFAAAAAA.toInt()
    private const val SCEPTRE_COLOR = 0xFF55FFFF.toInt()
    private const val KILLS_COLOR = 0xFFFF5555.toInt()
    private const val HOTBAR_SLOTS = 9
    private const val HOTBAR_HALF_WIDTH = 90
    private const val HOTBAR_SLOT_STEP = 20
    private const val HOTBAR_BOTTOM_OFFSET = 19
}

internal data class TickerCharges(val usable: Int, val max: Int)

internal object ItemChargeParser {
    private const val TICKER_GLYPHS = "Ⓞⓩ"
    private const val SPENT_COLORS = "726"
    private const val COLOR_CODES = "0123456789abcdef"
    private val sceptre = Regex("""Your (?:Implosion|Spirit Sceptre) hit (\d+) enem(?:y|ies) for [\d,.]+ damage\.""")
    private val soulflowLine = Regex("""^Soulflow: ([\d,]+)""")

    fun tickers(legacy: String): TickerCharges? {
        var color: Char? = null
        var usable = 0
        var max = 0
        var index = 0
        while (index < legacy.length) {
            val char = legacy[index]
            if (char == '§' && index + 1 < legacy.length) {
                val code = legacy[index + 1].lowercaseChar()
                if (code in COLOR_CODES) color = code else if (code == 'r') color = null
                index += 2
                continue
            }
            if (char in TICKER_GLYPHS) {
                max++
                if (color == null || color !in SPENT_COLORS) usable++
            }
            index++
        }
        return if (max == 0) null else TickerCharges(usable, max)
    }

    fun sceptreHits(line: String): Int? = sceptre.find(stripFormatting(line))?.groupValues?.get(1)?.toIntOrNull()

    fun soulflow(lines: List<String>): Long? = lines.firstNotNullOfOrNull { line ->
        soulflowLine.find(stripFormatting(line).trim())?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedLong)
    }
}
