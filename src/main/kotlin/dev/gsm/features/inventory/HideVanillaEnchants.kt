package dev.gsm.features.inventory

import dev.gsm.GsmMod
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import net.minecraft.core.component.DataComponentType
import net.minecraft.core.component.DataComponents

@GsmFeature
internal object HideVanillaEnchants : Feature(
    "hide_vanilla_enchants", "Hide Vanilla Enchants", "hides the extra enchant lines right under the item name", Category.INVENTORY,
    defaultEnabled = true,
) {
    @JvmStatic
    fun hides(type: DataComponentType<*>): Boolean =
        type === DataComponents.ENCHANTMENTS && enabled && GsmMod.skyBlock.inSkyBlock
}
