package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import net.minecraft.ChatFormatting
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack

@GsmFeature
internal object PetExtras : Feature(
    "pet_extras", "Pet Tooltips", "active pet highlight and pet exp, candy and item value in tooltips", Category.GENERAL,
    defaultEnabled = true,
) {
    private val activeHighlight = toggle("active_highlight", "Highlight Active Pet", true)
    private val expProgress = toggle("exp_progress", "Exp to Next and Max Level", true)
    private val candyCount = toggle("candy_count", "Pet Candy Used", true)
    private val heldItemValue = toggle("held_item_value", "Pet Item Value", true)
    private val georgePrice = toggle("george_price", "George Sell Price", true)

    init {
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::highlightActive)
        listen<TooltipEvent>(GsmMod.events) { event ->
            if (GsmMod.skyBlock.inSkyBlock) tooltipLines(event.stack).forEach { event.lines.add(Component.literal(it).withStyle(ChatFormatting.GRAY)) }
        }
    }

    private fun highlightActive(event: ContainerRenderEvent) {
        if (!activeHighlight.value || !PetExtrasLogic.isPetsMenu(event.screen.title.string)) return
        for (slot in event.screen.chestSlots()) {
            if (!slot.isActive || !slot.hasItem()) continue
            val item = SkyBlockItemUtil.metadata(slot.item)
            if (item.id == PET_ID && PetExtrasLogic.isActivePet(item.lore)) event.highlightSlot(slot, ACTIVE_COLOR, fillAlpha = 0x50)
        }
    }

    private fun tooltipLines(stack: ItemStack): List<String> {
        if (!expProgress.value && !candyCount.value && !heldItemValue.value && !georgePrice.value) return emptyList()
        if (SkyBlockItemUtil.metadata(stack).id != PET_ID) return emptyList()
        val raw = stack.get(DataComponents.CUSTOM_DATA)?.copyTag()?.getString("petInfo")?.orElse(null) ?: return emptyList()
        val pet = PetExtrasLogic.readPetInfo(raw) ?: return emptyList()
        val repo = NeuRepo.index
        val progress = if (expProgress.value) repo?.let { PetExtrasLogic.progress(it.petLeveling, pet.type, pet.tier, pet.exp) } else null
        val candy = if (candyCount.value) pet.candyUsed else 0
        val held = pet.heldItem?.takeIf { heldItemValue.value && it.isNotBlank() }?.let { id ->
            GsmMod.prices.currentSnapshot().unitPrice(id)?.let { value ->
                PetExtrasLogic.HeldItem(repo?.item(id)?.plainName ?: id, value)
            }
        }
        val george = if (georgePrice.value) repo?.let { PetExtrasLogic.georgePrice(it.georgePrices, pet.type, pet.tier) } else null
        return PetExtrasLogic.tooltipLines(progress, candy, held, george)
    }

    private const val PET_ID = "PET"
    private const val ACTIVE_COLOR = 0x55FF55
}
