package dev.gsm.features.overlay

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.features.general.itemlist.RecipeScreen
import dev.gsm.features.render.SearchFocus
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.InputUtil
import dev.gsm.util.beginOverlayFrame
import dev.gsm.util.containerBounds
import dev.gsm.util.occupiedOverlayBounds
import dev.gsm.util.placeUnoccupiedPanel
import dev.gsm.util.reserveOverlayBounds
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.fabricmc.fabric.api.event.Event
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.resources.Identifier
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.ItemStack
import java.util.WeakHashMap
import kotlin.math.floor

internal interface ContainerOverlay {
    fun covers(screen: AbstractContainerScreen<*>): Boolean
    fun hoveredStack(screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int): ItemStack?
    fun isDismissed(screen: AbstractContainerScreen<*>): Boolean
    fun restore(screen: AbstractContainerScreen<*>)
    fun draw(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int)
}

internal enum class OverlayButton(val containerButton: Int) {
    LEFT(0),
    RIGHT(1),
}

internal data class OverlayClick(val x: Int, val y: Int, val button: OverlayButton, val shift: Boolean)

internal data class OverlayDrag(val x: Int, val y: Int, val button: OverlayButton, val deltaX: Double, val deltaY: Double)
internal data class OverlayRelease(val x: Int, val y: Int, val button: OverlayButton)

internal class OverlayPresses {
    private val owned = HashSet<Int>()

    fun press(button: Int, claimed: Boolean): Boolean {
        if (claimed) owned += button else owned -= button
        return claimed
    }

    fun owns(button: Int): Boolean = button in owned

    fun release(button: Int): Boolean = owned.remove(button)
}

internal val OVERLAY_CONTROLS_PHASE: Identifier = Identifier.fromNamespaceAndPath("gsm", "overlay_controls")

internal fun <T : Any> Event<T>.registerBefore(phase: Identifier, later: List<Identifier>, listener: T) {
    for (next in later) addPhaseOrdering(phase, next)
    register(phase, listener)
}

internal fun captureOverlayLeftClick(screen: AbstractContainerScreen<*>, click: (Int, Int) -> Boolean) {
    val presses = OverlayPresses()
    val later = listOf(Event.DEFAULT_PHASE)
    ScreenMouseEvents.allowMouseClick(screen).registerBefore(OVERLAY_CONTROLS_PHASE, later, ScreenMouseEvents.AllowMouseClick { _, event ->
        val claimed = event.button() == InputConstants.MOUSE_BUTTON_LEFT && click(floor(event.x()).toInt(), floor(event.y()).toInt())
        !presses.press(event.button(), claimed)
    })
    ScreenMouseEvents.allowMouseRelease(screen).registerBefore(OVERLAY_CONTROLS_PHASE, later, ScreenMouseEvents.AllowMouseRelease { _, event ->
        !presses.release(event.button())
    })
    ScreenMouseEvents.allowMouseDrag(screen).registerBefore(OVERLAY_CONTROLS_PHASE, later, ScreenMouseEvents.AllowMouseDrag { _, event, _, _ ->
        !presses.owns(event.button())
    })
}

internal class OverlayTarget {
    private var bound: AbstractContainerScreen<*>? = null
    private var dismissed: AbstractContainerScreen<*>? = null

    fun bind(screen: AbstractContainerScreen<*>) {
        bound = screen
        ScreenEvents.remove(screen).register {
            if (bound === screen) bound = null
            if (dismissed === screen) dismissed = null
        }
    }

    fun shows(screen: AbstractContainerScreen<*>): Boolean = screen === bound && screen !== dismissed

    fun dismiss(screen: AbstractContainerScreen<*>) {
        if (!shows(screen)) return
        dismissed = screen
    }

    fun isDismissed(screen: AbstractContainerScreen<*>): Boolean = screen === bound && screen === dismissed

    fun restore(screen: AbstractContainerScreen<*>) {
        if (isDismissed(screen)) dismissed = null
    }

    fun clear() {
        bound = null
        dismissed = null
    }
}

internal object ContainerOverlays {
    const val TOP_BAR = 22
    const val MARGIN = 8
    private const val VANILLA_LABEL = "vanilla view"
    private const val CUSTOM_LABEL = "custom view"
    private val chips = WeakHashMap<AbstractContainerScreen<*>, ContainerPanelBounds>()
    private val overlays = mutableListOf<ContainerOverlay>()

    init {
        GsmMod.events.subscribe<ContainerRenderEvent>(priority = 5) { event ->
            if (dismissed(event.screen) != null && !isCovered(event.screen)) {
                reserveRestoreChip(event.screen, Minecraft.getInstance().font.width(CUSTOM_LABEL) + 10)
            }
        }
        GsmMod.keyClaims.screenOwnsKey = { key ->
            val client: Minecraft? = Minecraft.getInstance()
            val screen = client?.gui?.screen()
            screen != null && (key.isEscape || client.options.keyInventory.matches(key)) &&
                !SearchFocus.containers.hasOwner && !InputUtil.hasFocusedTextField(screen) &&
                (screen is RecipeScreen || screen is AbstractContainerScreen<*> && (isCovered(screen) || dismissed(screen) != null))
        }
    }

    fun register(overlay: ContainerOverlay) {
        if (overlay !in overlays) overlays += overlay
    }

    fun covering(screen: AbstractContainerScreen<*>): ContainerOverlay? = overlays.firstOrNull { it.covers(screen) }

    fun isCovered(screen: AbstractContainerScreen<*>): Boolean = covering(screen) != null

    fun hoveredStack(screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int): ItemStack? =
        covering(screen)?.hoveredStack(screen, mouseX, mouseY)?.takeUnless { it.isEmpty }

    fun lastHoveredStack(screen: AbstractContainerScreen<*>): ItemStack? {
        val client = Minecraft.getInstance()
        if (client.gui.screen() !== screen) return null
        val mouse = client.mouseHandler
        return hoveredStack(screen, floor(mouse.getScaledXPos(client.window)).toInt(), floor(mouse.getScaledYPos(client.window)).toInt())
    }

    private fun dismissed(screen: AbstractContainerScreen<*>): ContainerOverlay? = overlays.firstOrNull { it.isDismissed(screen) }

    @JvmStatic
    fun beginFrame(screen: AbstractContainerScreen<*>) {
        beginOverlayFrame(screen)
        chips.remove(screen)
    }

    internal fun reserveRestoreChip(screen: AbstractContainerScreen<*>, width: Int) {
        val bounds = placeUnoccupiedPanel(
            ContainerPanelBounds(screen.width - MARGIN - width, 4, width, TOP_BAR - 8),
            ContainerPanelBounds(0, 0, screen.width, screen.height), occupiedOverlayBounds(screen) + containerBounds(screen),
        ) ?: return
        chips[screen] = bounds
        reserveOverlayBounds(screen, bounds)
    }

    @JvmStatic
    fun drawRestoreChip(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val chip = chips[screen] ?: return
        val hovered = chip.contains(mouseX, mouseY)
        graphics.nextStratum()
        graphics.fill(chip.x, chip.y, chip.x + chip.width, chip.y + chip.height, if (hovered) UiTheme.hover else UiTheme.raised)
        graphics.text(Minecraft.getInstance().font, CUSTOM_LABEL, chip.x + 5, chip.y + 3, if (hovered) UiTheme.text else UiTheme.secondary, false)
    }

    fun captureInput(
        screen: AbstractContainerScreen<*>, overlay: ContainerOverlay, onClick: (OverlayClick) -> Unit, onScroll: (Double) -> Unit,
    ) = captureInput(screen, overlay, onClick, onScroll, null, null)

    fun captureInput(
        screen: AbstractContainerScreen<*>, overlay: ContainerOverlay, onClick: (OverlayClick) -> Unit, onScroll: (Double) -> Unit,
        onDrag: ((OverlayDrag) -> Unit)? = null, onRelease: ((OverlayRelease) -> Unit)? = null,
        shouldCapturePress: (Int, Int) -> Boolean = { _, _ -> true },
    ) {
        val presses = OverlayPresses()
        val chipPresses = OverlayPresses()
        ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
            val raw = event.button()
            val x = floor(event.x()).toInt()
            val y = floor(event.y()).toInt()
            val button = button(raw)
            val restore = button == OverlayButton.LEFT && chips[screen]?.contains(x, y) == true && dismissed(screen) === overlay
            val captured = presses.press(raw, covering(screen) === overlay && shouldCapturePress(x, y))
            if (chipPresses.press(raw, restore)) {
                overlay.restore(screen)
                SearchFocus.containers.clear()
                if (InputUtil.hasFocusedTextField(screen)) screen.setFocused(null)
                chips.remove(screen)
                return@register false
            }
            if (!captured) return@register true
            if (button != null) onClick(OverlayClick(x, y, button, event.hasShiftDown()))
            false
        }
        ScreenMouseEvents.allowMouseRelease(screen).register { _, event ->
            if (chipPresses.release(event.button())) return@register false
            if (!presses.release(event.button())) return@register true
            button(event.button())?.let { onRelease?.invoke(OverlayRelease(floor(event.x()).toInt(), floor(event.y()).toInt(), it)) }
            false
        }
        ScreenMouseEvents.allowMouseDrag(screen).register { _, event, dx, dy ->
            if (chipPresses.owns(event.button())) return@register false
            if (!presses.owns(event.button())) return@register true
            button(event.button())?.let { onDrag?.invoke(OverlayDrag(floor(event.x()).toInt(), floor(event.y()).toInt(), it, dx, dy)) }
            false
        }
        ScreenMouseEvents.allowMouseScroll(screen).register { _, _, _, _, vertical ->
            if (covering(screen) !== overlay) return@register true
            onScroll(vertical)
            false
        }
    }

    private fun button(raw: Int): OverlayButton? = when (raw) {
        InputConstants.MOUSE_BUTTON_LEFT -> OverlayButton.LEFT
        InputConstants.MOUSE_BUTTON_RIGHT -> OverlayButton.RIGHT
        else -> null
    }

    fun clickSlot(screen: AbstractContainerScreen<*>, slot: Int, button: OverlayButton, input: ContainerInput = ContainerInput.PICKUP) {
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        client.gameMode?.handleContainerInput(screen.menu.containerId, slot, button.containerButton, input, player)
    }

    fun drawFrame(graphics: GuiGraphicsExtractor, screen: AbstractContainerScreen<*>, title: String, hint: String, mouseX: Int, mouseY: Int) {
        val font = Minecraft.getInstance().font
        graphics.fill(0, 0, screen.width, screen.height, UiTheme.scrim)
        graphics.fill(0, 0, screen.width, TOP_BAR, UiTheme.panel)
        val buttonX = vanillaButtonX(screen)
        val shownTitle = font.plainSubstrByWidth(title, (buttonX - 2 * MARGIN).coerceAtLeast(0))
        graphics.text(font, shownTitle, MARGIN, 7, UiTheme.text, false)
        val hintX = MARGIN + font.width(shownTitle) + 8
        if (hintX + font.width(hint) < buttonX - MARGIN) graphics.text(font, hint, hintX, 7, UiTheme.muted, false)
        val hovered = hitsVanillaButton(screen, mouseX, mouseY)
        graphics.fill(buttonX, 4, screen.width - MARGIN, TOP_BAR - 4, if (hovered) UiTheme.hover else UiTheme.raised)
        graphics.text(font, VANILLA_LABEL, buttonX + 5, 7, if (hovered) UiTheme.text else UiTheme.secondary, false)
    }

    fun hitsVanillaButton(screen: AbstractContainerScreen<*>, x: Int, y: Int): Boolean =
        y in 4 until TOP_BAR - 4 && x in vanillaButtonX(screen) until screen.width - MARGIN

    private fun vanillaButtonX(screen: AbstractContainerScreen<*>): Int =
        screen.width - MARGIN - Minecraft.getInstance().font.width(VANILLA_LABEL) - 10
}
