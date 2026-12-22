package dev.gsm.features.inventory

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.CoreShutdown
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.mixin.CustomDataAccess
import dev.gsm.ui.GsmUiInit
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.core.component.DataComponentType
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.StringTag
import net.minecraft.network.chat.Component
import net.minecraft.util.ARGB
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.concurrent.Executors

@GsmFeature
internal object ItemCustomization : Feature(
    "item_customization", "Item Customization", "rename, dye and trim your own items, only you see it", Category.INVENTORY,
    defaultEnabled = true,
) {
    private val key = keybind("customize_key", "Customize Key")
    private val logger = LoggerFactory.getLogger(ItemCustomization::class.java)
    private val writer = Executors.newSingleThreadExecutor { task -> Thread(task, "GSM Item Customization").apply { isDaemon = true } }
    internal val store by lazy {
        ItemLookStore(with(GsmPaths.default) { resolveFile(itemLooksFile) }, writer) { error ->
            logger.warn("Could not save item customization", error)
            ClientFeedback.sendClientError("couldnt save item customization")
        }
    }
    private var readable = false

    init {
        listen<KeyPressEvent>(GsmMod.events, priority = 40) { event ->
            if (!event.consumed && handleKey(event.key)) event.consume()
        }
        CoreShutdown.onStop { writer.close() }
    }

    override fun onEnable() {
        if (readable) return
        readable = try {
            store.load()
            true
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read item customization", error)
            error is IllegalArgumentException
        }
    }

    @GsmCommand
    fun command(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("customize", "renames, dyes or trims the held item")
        .executes { context ->
            val stack = context.source.player.mainHandItem
            val problem = when {
                !enabled -> "turn on item customization first"
                !GsmMod.skyBlock.inSkyBlock -> "join skyblock first"
                stack.isEmpty -> "hold an item to customize it"
                else -> problem(stack)
            }
            if (problem != null) {
                context.source.sendError(ClientFeedback.chatError(problem))
                return@executes 0
            }
            val held = stack.copy()
            context.source.client.schedule {
                GsmUiInit.openWhenSkijaReady { it.gui.setScreen(ItemCustomizationScreen(null, checkNotNull(uuid(held)), held)) }
            }
            1
        }

    private fun handleKey(event: KeyEvent): Boolean {
        if (!enabled || !InputUtil.matchesKey(key.value, event) || ContainerSearch.screenTakesText()) return false
        val client = Minecraft.getInstance()
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return false
        val player = client.player ?: return false
        val slot = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`()?.takeIf(Slot::hasItem) ?: return false
        val problem = when {
            slot.container !== player.inventory -> "only items in your inventory can be customized"
            !screen.menu.carried.isEmpty -> "put down the item on your cursor first"
            else -> problem(slot.item)
        }
        if (problem != null) {
            ClientFeedback.sendActionbar(problem)
            return true
        }
        val target = slot.item.copy()
        val parent = if (screen is InventoryScreen) InventoryScreen(player) else null
        client.schedule {
            if (client.gui.screen() !== screen || !screen.menu.carried.isEmpty) return@schedule
            GsmUiInit.openWhenSkijaReady {
                screen.onClose()
                it.gui.setScreen(ItemCustomizationScreen(parent, checkNotNull(uuid(target)), target))
            }
        }
        return true
    }

    private fun problem(stack: ItemStack): String? {
        val uuid = uuid(stack)
        return when {
            uuid == null -> "this item cant be customized"
            !readable -> "couldnt read item customization"
            !store.accepts(uuid) -> "too many customized items"
            else -> null
        }
    }

    fun uuid(stack: ItemStack): String? {
        val data = stack.get(DataComponents.CUSTOM_DATA) ?: return null
        return ((data as Any as CustomDataAccess).`gsm$tag`().get(UUID_KEY) as? StringTag)?.value()
            ?.takeIf(ItemProtectionStore::validUuid)
    }

    fun look(stack: ItemStack): ItemLook? {
        if (!enabled) return null
        val looks = store.looks
        if (looks.isEmpty()) return null
        val data = stack.get(DataComponents.CUSTOM_DATA) ?: return null
        val uuid = ((data as Any as CustomDataAccess).`gsm$tag`().get(UUID_KEY) as? StringTag)?.value() ?: return null
        return looks[uuid]
    }

    @JvmStatic
    fun name(stack: ItemStack): Component? {
        val look = look(stack) ?: return null
        look.customName?.let { return it }
        val color = look.nameColor ?: return null
        return ItemNameFormat.recolored(stripFormatting(stack.hoverName.string), color)
    }

    @JvmStatic
    fun tooltip(stack: ItemStack, lines: List<Component>): List<Component> {
        if (lines.isEmpty()) return lines
        val name = name(stack) ?: return lines
        return ArrayList(lines).also { it[0] = name }
    }

    @JvmStatic
    fun itemDye(stack: ItemStack, owner: LivingEntity?, color: Int): Int {
        val dye = look(stack)?.dye ?: return color
        return if (isLocal(owner)) ARGB.opaque(dye) else color
    }

    @JvmStatic
    fun itemTrim(stack: ItemStack, owner: LivingEntity?, type: DataComponentType<*>, original: Any?): Any? {
        if (type !== DataComponents.TRIM) return original
        val trim = look(stack)?.trim ?: return original
        if (!isLocal(owner)) return original
        return resolve(trim) ?: original
    }

    @JvmStatic
    fun wornDye(stack: ItemStack, state: Any?, color: Int): Int {
        val dye = look(stack)?.dye ?: return color
        return if (isLocalAvatar(state)) ARGB.opaque(dye) else color
    }

    @JvmStatic
    fun wornTrim(stack: ItemStack, state: Any?, type: DataComponentType<*>, original: Any?): Any? {
        if (type !== DataComponents.TRIM) return original
        val trim = look(stack)?.trim ?: return original
        if (!isLocalAvatar(state)) return original
        return resolve(trim) ?: original
    }

    private fun resolve(trim: ItemTrim) = Minecraft.getInstance().connection?.registryAccess()?.let(trim::resolve)

    private fun isLocal(owner: LivingEntity?): Boolean = owner != null && owner === Minecraft.getInstance().player

    private fun isLocalAvatar(state: Any?): Boolean {
        val player = Minecraft.getInstance().player ?: return false
        return state is AvatarRenderState && state.id == player.id
    }

    private const val UUID_KEY = "uuid"
}
