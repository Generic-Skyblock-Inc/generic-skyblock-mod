package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.render.ContainerSearch
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.InputUtil
import dev.gsm.util.stripFormatting
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack

@GsmFeature
internal object ItemDataCopy : Feature("item_data_copy", "Copy Item Data", "keys that copy the hovered item", Category.GENERAL) {
    private val keys = ItemDataKind.entries.associateWith { kind -> keybind(kind.id, kind.label) }
    private val idInTooltip = toggle("id_in_tooltip", "Show SkyBlock ID in Tooltips")

    init {
        listen<TooltipEvent>(GsmMod.events, priority = TOOLTIP_PRIORITY) { event ->
            if (!idInTooltip.value || event.lines.isEmpty()) return@listen
            val id = SkyBlockItemUtil.metadata(event.stack).id ?: return@listen
            event.lines.add(Component.literal(id).withStyle(ChatFormatting.DARK_GRAY))
        }
        listen<KeyPressEvent>(GsmMod.events, priority = 19) { event ->
            if (event.consumed || ContainerSearch.screenTakesText()) return@listen
            val kind = keys.entries.firstOrNull { (_, key) -> InputUtil.matchesKey(key.value, event.key) }?.key ?: return@listen
            val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return@listen
            val slot = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return@listen
            if (!slot.hasItem()) return@listen
            event.consume()
            val text = extract(kind, slot.item)
            if (text == null) {
                PopupManager.toast("nothing to copy", kind.label.lowercase(), tag = "item_data_copy")
                return@listen
            }
            Minecraft.getInstance().keyboardHandler.clipboard = text
            PopupManager.toast("copied ${kind.shortLabel}", text.lineSequence().first().take(PREVIEW_LENGTH), tag = "item_data_copy")
        }
    }

    private fun extract(kind: ItemDataKind, stack: ItemStack): String? = when (kind) {
        ItemDataKind.ID -> SkyBlockItemUtil.metadata(stack).id ?: BuiltInRegistries.ITEM.getKey(stack.item).toString()
        ItemDataKind.NAME -> stripFormatting(stack.hoverName.string)
        ItemDataKind.LORE -> stack.get(DataComponents.LORE)?.lines()?.takeIf { it.isNotEmpty() }
            ?.joinToString("\n") { stripFormatting(it.string) }
        ItemDataKind.DATA -> stack.get(DataComponents.CUSTOM_DATA)?.copyTag()?.toString()
        ItemDataKind.SKULL -> stack.get(DataComponents.PROFILE)?.partialProfile()?.properties()?.get("textures")?.firstOrNull()?.value()
    }

    private const val PREVIEW_LENGTH = 60
    private const val TOOLTIP_PRIORITY = -900
}

internal enum class ItemDataKind(val id: String, val label: String, val shortLabel: String) {
    ID("copy_id_key", "Copy SkyBlock ID", "id"),
    NAME("copy_name_key", "Copy Name", "name"),
    LORE("copy_lore_key", "Copy Lore", "lore"),
    DATA("copy_data_key", "Copy Custom Data", "custom data"),
    SKULL("copy_skull_key", "Copy Skull Texture", "skull texture"),
}
