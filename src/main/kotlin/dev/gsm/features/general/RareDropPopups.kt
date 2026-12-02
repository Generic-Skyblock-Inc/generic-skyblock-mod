package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.fishing.FishingParsers
import dev.gsm.features.fishing.fishingPetRarity
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatCoins
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object RareDropPopups : Feature(
    "rare_drop_popup", "Rare Drop Popups", "shows rare drops and their value", Category.CHAT, defaultEnabled = true,
) {
    private val showChatValue = group("Display") { toggle("show_chat_value", "Show value in chat") }
    private val announceInParty = group("Party") { toggle("announce_in_party", "Announce in party") }
    private val minAnnounceValue = group("Party") {
        slider("min_announce_value", "Minimum announce value", 10_000_000.0, 0.0..1_000_000_000.0)
    }

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            val drop = RareDropParser.parse(event.plain, event.formatted.string) ?: return@listen
            val value = estimateValue(drop, event)
            val price = value?.let { "${formatCoins(it)} coins" }
            val subtitle = listOfNotNull(drop.magicFind?.let { "+$it Magic Find" }, price?.let { "Est. $it" }).joinToString(", ")
            PopupManager.banner("${drop.tier.label}! ${drop.displayItem}", subtitle, accentColor = drop.tier.accent,
                sound = if (drop.tier.announceByRarity) SoundEvents.PLAYER_LEVELUP else SoundEvents.EXPERIENCE_ORB_PICKUP)
            if (price != null && showChatValue.value) ClientFeedback.sendClientMessage("${drop.displayItem}: est. $price")
            if (announceInParty.value && (drop.tier.announceByRarity || (value != null && value >= minAnnounceValue.value))) {
                val valueSuffix = price?.let { " ($it)" }.orEmpty()
                ClientFeedback.sendPartyChat("[GSM] Rare Drop: ${drop.displayItem}$valueSuffix")
            }
        }
    }

    private fun estimateValue(drop: RareDropParser.Drop, event: ChatMessageEvent): Double? {
        val marketId = if (drop.tier == RareDropParser.Tier.PET) {
            val rarity = drop.petRarity ?: fishingPetRarity(event.formatted, drop.item)
            val type = RareDropParser.marketIds(drop.item).firstOrNull()
            if (type != null && rarity != null) SkyBlockItemUtil.petMarketId(type, rarity) else null
        } else {
            FishingParsers.drop(event.plain)?.id
        }
        return RareDropParser.estimateValue(drop, marketId, GsmMod.prices.currentSnapshot())
    }
}
