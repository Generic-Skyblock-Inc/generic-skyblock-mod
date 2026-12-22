package dev.gsm.features.inventory

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.mixin.InventoryButtonsScreenAccess
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.InputUtil
import dev.gsm.util.captureOverlayLeftClick
import dev.gsm.util.fittedContainerTextScale
import dev.gsm.util.nowMs
import dev.gsm.util.occupiedOverlayBounds
import dev.gsm.util.reserveOverlayBounds
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.WeakHashMap

@GsmFeature
internal object InventoryButtons : Feature(
    "inventory_buttons", "Inventory Buttons", "command buttons you place around menus", Category.INVENTORY,
) {
    private val onlyInventory = toggle("only_inventory", "Only in Your Inventory")
    private val editKey = keybind("edit_key", "Edit Buttons Key")
    private val logger = LoggerFactory.getLogger(InventoryButtons::class.java)
    private val store by lazy { InventoryButtonStore(GsmPaths.default.let { paths -> paths.resolveFile(paths.inventoryButtonsFile) }) }
    private var loaded: List<InventoryButton>? = null
    private data class Control(val button: InventoryButton, val box: InventoryButtonsLogic.Box)
    private val controls = WeakHashMap<AbstractContainerScreen<*>, List<Control>>()
    private var lastCommandAt: Long? = null
    private var editor: InventoryButtonsEditor? = null

    val buttons: List<InventoryButton>
        get() = loaded ?: read().also { loaded = it }

    fun reloadButtons() {
        loaded = null
    }

    init {
        action("open_editor", "Edit Buttons", ::openEditor)
        listen<KeyPressEvent>(GsmMod.events, priority = 200) { event ->
            val screen = Minecraft.getInstance().gui.screen()
            val session = editor
            when {
                session != null && session.screen === screen -> session.keyPressed(event)
                event.consumed || !GsmMod.skyBlock.inSkyBlock || !InputUtil.matchesKey(editKey.value, event.key) -> Unit
                screen == null || screen is InventoryScreen && !ContainerSearch.screenTakesText() -> {
                    event.consumeWithText()
                    openEditor()
                }
            }
        }
        listen<ContainerRenderEvent>(GsmMod.events, priority = 10, handler = ::render)
        listen<ContainerRenderEvent>(GsmMod.events, priority = -1000) { event ->
            editor?.takeIf { it.screen === event.screen }?.render(event)
        }
        listen<TooltipEvent>(GsmMod.events) { event -> if (editor?.coversMouse == true) event.lines.clear() }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is AbstractContainerScreen<*> || screen is CreativeModeInventoryScreen) return@register
            editor?.takeIf { screen is InventoryScreen && (it.screen == null || it.screen === screen) }?.let { session ->
                session.attach(screen)
                ScreenEvents.remove(screen).register { if (editor === session) editor = null }
            }
            captureOverlayLeftClick(screen) { x, y ->
                if (!shown(screen)) return@captureOverlayLeftClick false
                val hit = controls[screen]?.lastOrNull { it.box.contains(x, y) } ?: return@captureOverlayLeftClick false
                run(hit.button)
                true
            }
        }
    }

    override fun onDisable() {
        editor = null
    }

    private fun openEditor() {
        val client = Minecraft.getInstance()
        client.execute {
            val player = client.player ?: return@execute ClientFeedback.sendClientMessage("join a world to edit buttons")
            if (!enabled || !GsmMod.skyBlock.inSkyBlock) {
                return@execute ClientFeedback.sendClientMessage("enable inventory buttons on skyblock to edit")
            }
            editor = InventoryButtonsEditor(client.gui.screen())
            client.gui.setScreen(InventoryScreen(player))
        }
    }

    fun update(next: List<InventoryButton>): Boolean {
        val clean = next.take(InventoryButtonsLogic.MAX_BUTTONS)
        try {
            store.save(clean)
        } catch (error: Exception) {
            if (error !is IOException && error !is SecurityException) throw error
            logger.warn("Could not save inventory buttons", error)
            return false
        }
        loaded = clean
        return true
    }

    fun drawButton(graphics: GuiGraphicsExtractor, button: InventoryButton, box: InventoryButtonsLogic.Box, hovered: Boolean, selected: Boolean) {
        RoundedBoxes.outlined(graphics, box.x, box.y, box.right, box.bottom, if (hovered) UiTheme.hover else UiTheme.raised,
            if (selected) UiTheme.accent else UiTheme.outline, RoundedBoxes.CONTROL_RADIUS)
        if (!button.textOnly) drawIcon(graphics, InventoryButtonIcons.stack(button.icon), box.x + 1, box.y + 1, box.side - 2)
        if (button.label.isNotBlank()) drawLabel(graphics, button, box)
    }

    fun drawIcon(graphics: GuiGraphicsExtractor, stack: ItemStack, x: Int, y: Int, size: Int) {
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(x.toFloat(), y.toFloat())
        pose.scale(size / 16f, size / 16f)
        graphics.item(stack, 0, 0)
        pose.popMatrix()
    }

    private fun drawLabel(graphics: GuiGraphicsExtractor, button: InventoryButton, box: InventoryButtonsLogic.Box) {
        val font = Minecraft.getInstance().font
        val space = box.side - 2 * LABEL_INSET
        val width = font.width(button.label)
        val scale = fittedContainerTextScale(
            width, font.lineHeight, space, if (button.textOnly) space else box.side / 2, box.side / InventoryButtonsLogic.SIZE.toFloat(),
        )
        if (scale <= 0f) return
        val height = font.lineHeight * scale
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(box.x + (box.side - width * scale) / 2, if (button.textOnly) box.y + (box.side - height) / 2 else box.bottom - height)
        pose.scale(scale, scale)
        graphics.text(font, button.label, 0, 0, UiTheme.text, true)
        pose.popMatrix()
    }

    private fun read(): List<InventoryButton> = try {
        store.load()
    } catch (error: IOException) {
        logger.warn("Could not read inventory buttons", error)
        emptyList()
    } catch (error: IllegalArgumentException) {
        logger.warn("Inventory buttons were corrupt, starting fresh", error)
        emptyList()
    }

    private fun shown(screen: AbstractContainerScreen<*>): Boolean =
        enabled && GsmMod.skyBlock.inSkyBlock && screen !is CreativeModeInventoryScreen &&
            !StorageOverlay.hidesBackground(screen) &&
            Minecraft.getInstance().gui.screen() === screen

    fun frame(screen: AbstractContainerScreen<*>): InventoryButtonsLogic.Frame {
        val access = screen as AbstractContainerScreenAccess
        return InventoryButtonsLogic.Frame(
            access.`gsm$getLeftPos`(), access.`gsm$getTopPos`(), access.`gsm$getImageWidth`(),
            (screen as InventoryButtonsScreenAccess).`gsm$getImageHeight`(),
        )
    }

    private fun run(button: InventoryButton) {
        val now = nowMs()
        if (lastCommandAt?.let { now - it < COMMAND_COOLDOWN_MS } == true) return
        lastCommandAt = now
        ClientFeedback.sendServerCommand(button.command)
    }

    private fun render(event: ContainerRenderEvent) {
        val screen = event.screen
        controls.remove(screen)
        editor?.takeIf { it.screen === screen }?.let { session ->
            session.claimScreen(screen)
            return
        }
        if (!shown(screen)) return
        val frame = frame(screen)
        val occupied = occupiedOverlayBounds(screen).toMutableList()
        occupied += screen.menu.slots.filter { it.isActive }.map {
            ContainerPanelBounds(slotScreenX(screen, it) - 1, slotScreenY(screen, it) - 1, InventoryButtonsLogic.SIZE, InventoryButtonsLogic.SIZE)
        }
        val inventory = screen is InventoryScreen
        val title = if (inventory) "Inventory" else stripFormatting(screen.title.string)
        val visible = buttons.asReversed().mapNotNull { button ->
            if (!button.runnable || !InventoryButtonsLogic.showsIn(button, title, inventory, onlyInventory.value)) return@mapNotNull null
            val box = InventoryButtonsLogic.box(button, frame)
            if (!InventoryButtonsLogic.canPlace(box, frame, occupied) || !box.onScreen(screen.width, screen.height)) return@mapNotNull null
            occupied += box.bounds
            reserveOverlayBounds(screen, box.bounds)
            Control(button, box)
        }.asReversed()
        controls[screen] = visible
        var hovered: InventoryButton? = null
        for ((button, box) in visible) {
            val hover = box.contains(event.mouseX, event.mouseY)
            if (hover) hovered = button
            drawButton(event.graphics, button, box, hover, selected = false)
        }
        hovered?.let {
            event.graphics.setTooltipForNextFrame(Minecraft.getInstance().font, Component.literal("/${it.command}"), event.mouseX, event.mouseY)
        }
    }

    private const val COMMAND_COOLDOWN_MS = 400L
    private const val LABEL_INSET = 2
}
