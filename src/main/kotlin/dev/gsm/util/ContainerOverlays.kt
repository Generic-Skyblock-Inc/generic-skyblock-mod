package dev.gsm.util

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.features.inventory.SearchFocus
import dev.gsm.features.inventory.itemlist.RecipeScreen
import dev.gsm.ui.skija.UiTheme
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.fabricmc.fabric.api.event.Event
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.resources.Identifier
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.ItemStack
import kotlin.math.floor

internal interface ContainerOverlay {
    fun covers(screen: AbstractContainerScreen<*>): Boolean
    fun hoveredStack(screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int): ItemStack?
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

    fun bind(screen: AbstractContainerScreen<*>) {
        bound = screen
        ScreenEvents.remove(screen).register {
            if (bound === screen) bound = null
        }
    }

    fun shows(screen: AbstractContainerScreen<*>): Boolean = screen === bound

    fun clear() {
        bound = null
    }
}

internal object ContainerOverlays {
    const val MARGIN = 8
    private val overlays = mutableListOf<ContainerOverlay>()

    init {
        GsmMod.keyClaims.screenOwnsKey = { key ->
            val client: Minecraft? = Minecraft.getInstance()
            val screen = client?.gui?.screen()
            screen != null && (key.isEscape || client.options.keyInventory.matches(key)) &&
                !SearchFocus.containers.hasOwner && !InputUtil.hasFocusedTextField(screen) &&
                (screen is RecipeScreen || screen is AbstractContainerScreen<*> && isCovered(screen))
        }
    }

    fun register(overlay: ContainerOverlay) {
        if (overlay !in overlays) overlays += overlay
    }

    fun covering(screen: AbstractContainerScreen<*>): ContainerOverlay? = overlays.firstOrNull { it.covers(screen) }

    fun isCovered(screen: AbstractContainerScreen<*>): Boolean = covering(screen) != null

    @JvmStatic
    fun hidesCrosshair(): Boolean {
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return false
        return isCovered(screen)
    }

    fun hoveredStack(screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int): ItemStack? =
        covering(screen)?.hoveredStack(screen, mouseX, mouseY)?.takeUnless { it.isEmpty }

    fun lastHoveredStack(screen: AbstractContainerScreen<*>): ItemStack? {
        val client = Minecraft.getInstance()
        if (client.gui.screen() !== screen) return null
        val mouse = client.mouseHandler
        return hoveredStack(screen, floor(mouse.getScaledXPos(client.window)).toInt(), floor(mouse.getScaledYPos(client.window)).toInt())
    }

    @JvmStatic
    fun beginFrame(screen: AbstractContainerScreen<*>) {
        beginOverlayFrame(screen)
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
        ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
            val raw = event.button()
            val x = floor(event.x()).toInt()
            val y = floor(event.y()).toInt()
            val button = button(raw)
            val captured = presses.press(raw, covering(screen) === overlay && shouldCapturePress(x, y))
            if (!captured) return@register true
            if (button != null) onClick(OverlayClick(x, y, button, event.hasShiftDown()))
            false
        }
        ScreenMouseEvents.allowMouseRelease(screen).register { _, event ->
            if (!presses.release(event.button())) return@register true
            button(event.button())?.let { onRelease?.invoke(OverlayRelease(floor(event.x()).toInt(), floor(event.y()).toInt(), it)) }
            false
        }
        ScreenMouseEvents.allowMouseDrag(screen).register { _, event, dx, dy ->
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

    fun clickSlot(screen: AbstractContainerScreen<*>, slot: Int, button: OverlayButton, input: ContainerInput = ContainerInput.PICKUP) =
        sendClick(screen, slot, button.containerButton, input)

    fun middleClickSlot(screen: AbstractContainerScreen<*>, slot: Int) =
        sendClick(screen, slot, InputConstants.MOUSE_BUTTON_MIDDLE, ContainerInput.CLONE)

    private fun sendClick(screen: AbstractContainerScreen<*>, slot: Int, button: Int, input: ContainerInput) {
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        client.gameMode?.handleContainerInput(screen.menu.containerId, slot, button, input, player)
    }

    fun drawBackdrop(graphics: GuiGraphicsExtractor, screen: AbstractContainerScreen<*>) {
        graphics.fill(0, 0, screen.width, screen.height, UiTheme.scrim)
    }
}
