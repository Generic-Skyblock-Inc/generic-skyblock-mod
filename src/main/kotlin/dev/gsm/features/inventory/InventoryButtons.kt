package dev.gsm.features.inventory

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.mixin.InventoryButtonsScreenAccess
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.captureOverlayLeftClick
import dev.gsm.util.nowMs
import dev.gsm.util.occupiedOverlayBounds
import dev.gsm.util.reserveOverlayBounds
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.WeakHashMap

@GsmFeature
internal object InventoryButtons : Feature(
    "inventory_buttons", "Inventory Buttons", "command buttons you place around menus", Category.INVENTORY,
) {
    private val onlyInventory = toggle("only_inventory", "Only in Your Inventory")
    private val logger = LoggerFactory.getLogger(InventoryButtons::class.java)
    private val store by lazy { InventoryButtonStore(GsmPaths.default.let { paths -> paths.resolveFile(paths.inventoryButtonsFile) }) }
    private val icons = HashMap<String, ItemStack>()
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
        action("open_editor", "Edit Buttons") {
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
        listen<ContainerRenderEvent>(GsmMod.events, priority = 10, handler = ::render)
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

    fun icon(id: String): ItemStack = icons.getOrPut(id) {
        val item = Identifier.tryParse(id)?.let { BuiltInRegistries.ITEM.getOptional(it).orElse(null) }
        ItemStack(item?.takeUnless { it == Items.AIR } ?: Items.BARRIER)
    }

    fun drawButton(graphics: GuiGraphicsExtractor, button: InventoryButton, box: InventoryButtonsLogic.Box, hovered: Boolean, selected: Boolean) {
        val size = InventoryButtonsLogic.SIZE
        RoundedBoxes.outlined(graphics, box.x, box.y, box.x + size, box.y + size, if (hovered) UiTheme.hover else UiTheme.raised,
            if (selected) UiTheme.accent else UiTheme.outline, RoundedBoxes.CONTROL_RADIUS)
        graphics.item(icon(button.icon), box.x + 1, box.y + 1)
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

    private fun runnable(): List<InventoryButton> = buttons.filter { it.runnable }

    private fun shown(screen: AbstractContainerScreen<*>): Boolean =
        enabled && GsmMod.skyBlock.inSkyBlock && screen !is CreativeModeInventoryScreen &&
            (!onlyInventory.value || screen is InventoryScreen) && !StorageOverlay.hidesBackground(screen) &&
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
            session.render(event)
            return
        }
        if (!shown(screen)) return
        val frame = frame(screen)
        val occupied = occupiedOverlayBounds(screen).toMutableList()
        occupied += screen.menu.slots.filter { it.isActive }.map {
            ContainerPanelBounds(slotScreenX(screen, it) - 1, slotScreenY(screen, it) - 1, InventoryButtonsLogic.SIZE, InventoryButtonsLogic.SIZE)
        }
        val visible = runnable().asReversed().mapNotNull { button ->
            val box = InventoryButtonsLogic.box(button, frame)
            if (!InventoryButtonsLogic.canPlace(box, frame, occupied) || box.x < 0 || box.y < 0 ||
                box.x + InventoryButtonsLogic.SIZE > screen.width || box.y + InventoryButtonsLogic.SIZE > screen.height
            ) return@mapNotNull null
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
}
