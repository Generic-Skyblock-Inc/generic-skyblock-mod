package dev.gsm.core.skyblock

import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.CustomData

object SkyBlockItemData {
    private const val ID_KEY = "id"
    private const val PET_INFO_KEY = "petInfo"

    fun component(stack: ItemStack): CustomData? = stack.get(DataComponents.CUSTOM_DATA)

    fun tag(stack: ItemStack): CompoundTag? = component(stack)?.let(::tag)

    fun tag(component: CustomData): CompoundTag = component.copyTag()

    fun id(stack: ItemStack): String? = tag(stack)?.let(::id)

    fun id(tag: CompoundTag): String? = tag.getString(ID_KEY).orElse(null)?.takeIf(String::isNotBlank)

    fun petInfo(stack: ItemStack): String? = tag(stack)?.let(::petInfo)

    fun petInfo(tag: CompoundTag): String? = tag.getString(PET_INFO_KEY).orElse(null)

    fun write(stack: ItemStack, tag: CompoundTag) {
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag))
    }
}
