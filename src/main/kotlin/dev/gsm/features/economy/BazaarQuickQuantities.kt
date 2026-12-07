package dev.gsm.features.economy

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.SignSubmitEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.mixin.AbstractSignEditScreenAccess
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.hud.HudText
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.cleanText
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.fabricmc.fabric.api.client.screen.v1.Screens
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.InputQuirks
import net.minecraft.client.input.KeyEvent
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import java.lang.ref.WeakReference
import kotlin.math.floor

@GsmFeature
internal object BazaarQuickQuantities : Feature(
    "bazaar_quick_quantities", "Bazaar Quick Quantities", "preset amount buttons, max alias and reorder helper for bazaar signs", Category.ECONOMY,
) {
    private val amounts = text("amounts", "Amounts", "64, 256, 1024, 2240").describedAs("comma separated")
    private val closeSignOnUse = toggle("close_sign_on_use", "Close Sign on Use")
    private val bazaarMax = toggle("bazaar_max", "Type Max for Max Quantity", true)
    private val reorderHelper = toggle("reorder_helper", "Reorder Cancelled Amount", true)
        .describedAs("offers the unfilled amount when you cancel an order")

    private var customAmountClickedAt: Long? = null
    private var lastSeenMax: Long? = null
    private var lastCancelledAmount: Long? = null
    private var activeSign = WeakReference<AbstractSignEditScreen>(null)
    private var activeSignMax: Long? = null

    init {
        listen<SignSubmitEvent>(GsmMod.events, handler = ::onSignSubmit)
        listen<TooltipEvent>(GsmMod.events, handler = ::onTooltip)
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            when (screen) {
                is AbstractSignEditScreen -> bindSign(screen)
                is AbstractContainerScreen<*> -> bindMenu(screen)
            }
        }
    }

    override fun onDisable() {
        customAmountClickedAt = null
        lastSeenMax = null
        lastCancelledAmount = null
        activeSign = WeakReference(null)
        activeSignMax = null
    }

    private fun active(): Boolean = enabled && GsmMod.skyBlock.inSkyBlock

    private fun bindMenu(screen: AbstractContainerScreen<*>) {
        if (screen.menu !is ChestMenu) return
        ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
            if (!active() || event.button() != InputConstants.MOUSE_BUTTON_LEFT) return@register true
            val hovered = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return@register true
            val customAmount = customAmountSlot(screen)
            if (customAmount != null && hovered === customAmount) {
                customAmountClickedAt = nowMs()
                lastSeenMax = BazaarQuantityLogic.parseMaxQuantity(SkyBlockItemUtil.metadata(customAmount.item).lore)
            } else if (reorderHelper.value) {
                val title = stripFormatting(screen.title.string).trim()
                val meta = SkyBlockItemUtil.metadata(hovered.item)
                val unfilled = BazaarQuantityLogic.parseReorderAmount(title, hovered.index, meta.displayName, meta.lore)
                if (unfilled != null) {
                    lastCancelledAmount = unfilled
                    if (event.hasControlDown()) {
                        Minecraft.getInstance().keyboardHandler.clipboard = unfilled.toString()
                    }
                }
            }
            true
        }
    }

    private fun onTooltip(event: TooltipEvent) {
        if (!active() || !reorderHelper.value) return
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        val hovered = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return
        if (hovered.item !== event.stack) return
        val title = stripFormatting(screen.title.string).trim()
        val meta = SkyBlockItemUtil.metadata(event.stack)
        val unfilled = BazaarQuantityLogic.parseReorderAmount(title, hovered.index, meta.displayName, meta.lore) ?: return
        event.lines.add(
            Component.literal("reorder amount: $unfilled (ctrl-click to copy)").withStyle(ChatFormatting.DARK_GRAY),
        )
    }

    private fun bindSign(screen: AbstractSignEditScreen) {
        activeSign = WeakReference(null)
        activeSignMax = null
        if (!active()) return
        val now = nowMs()
        val clickedAt = customAmountClickedAt ?: return
        customAmountClickedAt = null
        val maxQuantity = lastSeenMax
        lastSeenMax = null
        if (now - clickedAt > SIGN_WINDOW_MS) return
        activeSign = WeakReference(screen)
        activeSignMax = maxQuantity
        val presets = BazaarQuantityLogic.parseAmounts(amounts.value)
        val widgets = Screens.getWidgets(screen)
        var buttonIndex = 0
        for (amount in presets) {
            val y = SIGN_BUTTON_TOP + buttonIndex * (SIGN_BUTTON_HEIGHT + 2)
            widgets += Button.builder(Component.literal(BazaarQuantityLogic.label(amount))) {
                if (active()) fill(screen, amount)
            }
                .bounds(screen.width / 2 + SIGN_BUTTON_OFFSET, y, SIGN_BUTTON_WIDTH, SIGN_BUTTON_HEIGHT)
                .build()
            buttonIndex++
        }
        if (reorderHelper.value) {
            val clipboardAmount = BazaarQuantityLogic.parseClipboardReorder(Minecraft.getInstance().keyboardHandler.clipboard)
            val reorderAmount = lastCancelledAmount ?: clipboardAmount
            if (reorderAmount != null && reorderAmount !in presets) {
                val y = SIGN_BUTTON_TOP + buttonIndex * (SIGN_BUTTON_HEIGHT + 2)
                widgets += Button.builder(
                    Component.literal(BazaarQuantityLogic.label(reorderAmount)).withStyle(ChatFormatting.AQUA),
                ) {
                    if (active()) {
                        lastCancelledAmount = null
                        fill(screen, reorderAmount)
                    }
                }
                    .bounds(screen.width / 2 + SIGN_BUTTON_OFFSET, y, SIGN_BUTTON_WIDTH, SIGN_BUTTON_HEIGHT)
                    .build()
            }
        }
        if (bazaarMax.value && maxQuantity != null) {
            ScreenKeyboardEvents.afterKeyPress(screen).register { _, _ ->
                if (!active() || !bazaarMax.value) return@register
                val messages = (screen as AbstractSignEditScreenAccess).`gsm$getMessages`()
                val expanded = BazaarQuantityLogic.expandMaxLive(messages.firstOrNull().orEmpty(), activeSignMax) ?: return@register
                replaceLine(screen, expanded)
            }
            ScreenEvents.afterExtract(screen).register { _, graphics, _, _, _ ->
                if (!active() || !bazaarMax.value) return@register
                val messages = (screen as AbstractSignEditScreenAccess).`gsm$getMessages`()
                val expanded = BazaarQuantityLogic.expandMaxOnSubmit(messages.firstOrNull().orEmpty(), activeSignMax) ?: return@register
                graphics.centeredText(Minecraft.getInstance().font, "= $expanded", screen.width / 2, MAX_PREVIEW_Y, HudText.GREEN)
            }
        }
    }

    private fun onSignSubmit(event: SignSubmitEvent) {
        if (!active() || !bazaarMax.value) return
        val maxQuantity = activeSignMax ?: return
        val screen = Minecraft.getInstance().gui.screen()
        if (screen == null || screen !== activeSign.get()) return
        val expanded = BazaarQuantityLogic.expandMaxOnSubmit(event.lines.firstOrNull().orEmpty(), maxQuantity) ?: return
        event.replaceLine(0, expanded)
        activeSignMax = null
    }

    private fun fill(screen: AbstractSignEditScreen, amount: Long) {
        replaceLine(screen, amount.toString())
        if (closeSignOnUse.value) screen.onClose()
    }

    private fun replaceLine(screen: AbstractSignEditScreen, text: String) {
        screen.keyPressed(selectAllKey())
        for (char in text) screen.charTyped(CharacterEvent(char.code))
    }

    private fun selectAllKey(): KeyEvent =
        //? if >=26.3 {
        /*KeyEvent(InputConstants.KEY_A, 'a'.code, InputQuirks.EDIT_SHORTCUT_KEY_MODIFIER)
        *///?} else {
        KeyEvent(InputConstants.KEY_A, 0, InputQuirks.EDIT_SHORTCUT_KEY_MODIFIER)
        //?}

    private fun customAmountSlot(screen: AbstractContainerScreen<*>): Slot? {
        if (!BazaarQuantityLogic.isQuantityMenu(stripFormatting(screen.title.string).trim())) return null
        val player = Minecraft.getInstance().player ?: return null
        return screen.menu.slots.firstOrNull { slot ->
            slot.container !== player.inventory && slot.hasItem() &&
                stripFormatting(slot.item.hoverName.string).trim() == BazaarQuantityLogic.CUSTOM_AMOUNT
        }
    }

    private const val SIGN_WINDOW_MS = 3_000L
    private const val SIGN_BUTTON_TOP = 65
    private const val SIGN_BUTTON_OFFSET = 60
    private const val SIGN_BUTTON_WIDTH = 50
    private const val SIGN_BUTTON_HEIGHT = 20
    private const val MAX_PREVIEW_Y = 55
}

internal object BazaarQuantityLogic {
    const val CUSTOM_AMOUNT = "Custom Amount"
    const val MAX_BUTTONS = 6
    private const val MAX_DIGITS = 9
    private const val MAX_CLIPBOARD_DIGITS = 6
    private val quantityTitle = Regex(""".+ ➜ Instant Buy|How many do you want\?""")
    private val maxQuantityPattern = Regex("""Buy up to ([0-9,]+)x\.""")
    private val reorderBuyPattern = Regex("""([0-9,]+)x missing items\.""")
    private val reorderSellPattern = Regex("""([0-9,]+)x items\.""")

    fun isQuantityMenu(title: String): Boolean = quantityTitle.matches(title)

    fun isOrderOptionsMenu(title: String): Boolean = cleanText(title).startsWith("Order options")

    fun parseMaxQuantity(lore: List<String>): Long? {
        val clean = lore.map(::cleanText)
        if (clean.none { it == "Click to specify!" }) return null
        for (line in clean) {
            val match = maxQuantityPattern.matchEntire(line) ?: continue
            val value = SkyBlockNumbers.parseGroupedInt(match.groupValues[1])?.toLong() ?: continue
            if (value > 0L) return value
        }
        return null
    }

    fun expandMaxOnSubmit(line: String, maxQuantity: Long?): String? {
        if (maxQuantity == null || maxQuantity <= 0L) return null
        return if (line.trim().equals("max", ignoreCase = true)) maxQuantity.toString() else null
    }

    fun expandMaxLive(line: String, maxQuantity: Long?): String? {
        if (maxQuantity == null || maxQuantity <= 0L) return null
        return when (line.lowercase()) {
            "max ", "m ", "x " -> maxQuantity.toString()
            else -> null
        }
    }

    fun parseReorderAmount(title: String, slotIndex: Int, itemName: String, lore: List<String>): Long? {
        if (!isOrderOptionsMenu(title)) return null
        if (slotIndex != 11 && slotIndex != 13) return null
        val name = cleanText(itemName)
        if (!name.contains("Cancel Order", ignoreCase = true) && !name.contains("Cancel", ignoreCase = true)) return null
        val primary = if (slotIndex == 13) reorderSellPattern else reorderBuyPattern
        val fallback = if (slotIndex == 13) reorderBuyPattern else reorderSellPattern
        val clean = lore.map(::cleanText)
        val matched = clean.firstNotNullOfOrNull { primary.find(it) } ?: clean.firstNotNullOfOrNull { fallback.find(it) } ?: return null
        return SkyBlockNumbers.parseGroupedInt(matched.groupValues[1])?.toLong()?.takeIf { it > 0L }
    }

    fun parseClipboardReorder(clipboard: String): Long? {
        val digits = clipboard.trim().replace(",", "")
        if (digits.length !in 1..MAX_CLIPBOARD_DIGITS || !digits.all(Char::isDigit)) return null
        return digits.toLongOrNull()?.takeIf { it > 0L }
    }

    fun parseAmounts(text: String): List<Long> = text.split(',', ';')
        .mapNotNull { part ->
            val value = SkyBlockNumbers.parseCompactNumber(part.trim()) ?: return@mapNotNull null
            if (!value.isFinite() || value < 1.0 || value != floor(value)) return@mapNotNull null
            value.toLong().takeIf { it.toString().length <= MAX_DIGITS }
        }
        .distinct()
        .take(MAX_BUTTONS)

    fun label(amount: Long): String = when {
        amount >= 1_000_000 && amount % 1_000_000 == 0L -> "${amount / 1_000_000}m"
        amount >= 10_000 && amount % 1_000 == 0L -> "${amount / 1_000}k"
        else -> amount.toString()
    }
}
