package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.ClientFeedback
import dev.gsm.util.stripFormatting

@GsmFeature
internal object PiggyBankHelper : Feature(
    "piggy_bank_helper", "Piggy Bank Repair", "click to grab pork when your piggy bank breaks", Category.GENERAL,
) {
    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && PiggyBankParser.broke(event.plain)) sendRepairPrompt()
        }
    }

    private fun sendRepairPrompt() {
        ClientFeedback.sendClickable(
            "piggy bank broke, click to get ${PiggyBankParser.PORK_NEEDED} enchanted pork from sacks",
            PiggyBankParser.REPAIR_COMMAND,
        )
    }
}

internal object PiggyBankParser {
    const val PORK_NEEDED = 8
    const val REPAIR_COMMAND = "/gfs ENCHANTED_PORK $PORK_NEEDED"
    private val broken = Regex("""^You died(?: and your piggy bank cracked!|, lost [\d.,]* coins and your piggy bank broke!)$""")

    fun broke(message: String): Boolean = broken.matches(stripFormatting(message).trim())
}
