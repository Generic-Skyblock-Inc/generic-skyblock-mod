package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ClientFeedback

internal object MimicDetector : Feature(
    "mimic_detector", "Mimic Detector", "shows mimic and prince kills", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val title = toggle("title", "Title alert", true)
    private val announce = toggle("party_chat", "Announce in party chat")

    init {
        listen<DungeonBonusEvent>(GsmMod.events) { event ->
            val label = event.bonus.label
            if (title.value) ClientFeedback.sendTitle(label)
            if (announce.value && !event.reportedByParty) ClientFeedback.sendPartyChat(label)
        }
    }
}
