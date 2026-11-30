package dev.gsm.features.general

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.features.overlay.StorageOverlay
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.mixin.InventoryButtonsScreenAccess
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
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
import kotlin.math.floor

internal object InventoryButtons : Feature(
    "inventory_buttons", "Inventory Buttons", "command buttons you place around menus", Category.GENERAL,
) {
    private val onlyInventory = toggle("only_inventory", "only in your inventory")
    private val logger = LoggerFactory.getLogger(InventoryButtons::class.java)
    private val store by lazy { InventoryButtonStore(GsmPaths.default.let { paths -> paths.resolveFile(paths.inventoryButtonsFile) }) }
    private val icons = HashMap<String, ItemStack>()
    private var loaded: List<InventoryButton>? = null
    private var lastCommandAt: Long? = null

    val buttons: List<InventoryButton>
        get() = loaded ?: read().also { loaded = it }

    fun reloadButtons() {
        loaded = null
    }

    init {
        action("open_editor", "edit buttons") {
            val client = Minecraft.getInstance()
            client.execute { client.gui.setScreen(InventoryButtonsEditor(client.gui.screen())) }
        }
        listen<ContainerRenderEvent>(GsmMod.events, priority = -110, handler = ::render)
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is AbstractContainerScreen<*> || screen is CreativeModeInventoryScreen) return@register
            ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
                if (event.button() != InputConstants.MOUSE_BUTTON_LEFT || !shown(screen)) return@register true
                val frame = frame(screen)
                val visible = runnable()
                val index = InventoryButtonsLogic.hit(visible, frame, floor(event.x()).toInt(), floor(event.y()).toInt())
                    ?: return@register true
                run(visible[index])
                false
            }
        }
    }

    fun update(next: List<InventoryButton>) {
        val clean = next.take(InventoryButtonsLogic.MAX_BUTTONS)
        loaded = clean
        try {
            store.save(clean)
        } catch (error: IOException) {
            logger.warn("Could not save inventory buttons", error)
            ClientFeedback.sendClientMessage("couldnt save inventory buttons")
        }
    }

    fun icon(id: String): ItemStack = icons.getOrPut(id) {
        val item = Identifier.tryParse(id)?.let { BuiltInRegistries.ITEM.getOptional(it).orElse(null) }
        ItemStack(item?.takeUnless { it == Items.AIR } ?: Items.BARRIER)
    }

    fun drawButton(graphics: GuiGraphicsExtractor, button: InventoryButton, box: InventoryButtonsLogic.Box, hovered: Boolean, selected: Boolean) {
        val size = InventoryButtonsLogic.SIZE
        graphics.fill(box.x, box.y, box.x + size, box.y + size, if (hovered) UiTheme.hover else UiTheme.raised)
        graphics.outline(box.x, box.y, size, size, if (selected) UiTheme.accent else UiTheme.outline)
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

    private fun frame(screen: AbstractContainerScreen<*>): InventoryButtonsLogic.Frame {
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
        if (!shown(screen)) return
        val frame = frame(screen)
        var hovered: InventoryButton? = null
        for (button in runnable()) {
            val box = InventoryButtonsLogic.box(button, frame)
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
