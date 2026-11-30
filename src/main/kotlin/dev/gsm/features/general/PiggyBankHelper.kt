package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.util.stripFormatting
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent

internal object PiggyBankHelper : Feature(
    "piggy_bank_helper", "piggy bank repair", "click to grab pork when your piggy bank breaks", Category.GENERAL,
) {
    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && PiggyBankParser.broke(event.plain)) sendRepairPrompt()
        }
    }

    private fun sendRepairPrompt() {
        val client = Minecraft.getInstance()
        client.execute {
            val message = Component.literal("GSM · ").withStyle(ChatFormatting.GRAY).append(
                Component.literal("piggy bank broke, click to get ${PiggyBankParser.PORK_NEEDED} enchanted pork from sacks").withStyle {
                    it.withColor(ChatFormatting.YELLOW)
                        .withClickEvent(ClickEvent.RunCommand(PiggyBankParser.REPAIR_COMMAND))
                        .withHoverEvent(HoverEvent.ShowText(Component.literal(PiggyBankParser.REPAIR_COMMAND)))
                },
            )
            client.player?.sendSystemMessage(message)
        }
    }
}

internal object PiggyBankParser {
    const val PORK_NEEDED = 8
    const val REPAIR_COMMAND = "/gfs ENCHANTED_PORK $PORK_NEEDED"
    private val broken = Regex("""^You died(?: and your piggy bank cracked!|, lost [\d.,]* coins and your piggy bank broke!)$""")

    fun broke(message: String): Boolean = broken.matches(stripFormatting(message).trim())
}
