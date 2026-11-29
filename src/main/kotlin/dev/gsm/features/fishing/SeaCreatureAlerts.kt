package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.crimson.CrimsonIsle
import dev.gsm.util.ClientFeedback
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents

internal object SeaCreatureAlerts : Feature(
    "sea_creature_alert", "Sea Creature Alerts", "alerts for rare catches and double hooks", Category.FISHING,
) {
    private val rare = toggle("rare", "Rare creatures", true)
    private val double = toggle("double_hook", "Double hooks", true)
    private val party = toggle("party_chat", "Party chat share")

    private val vanquisher = toggle("vanquisher", "Crimson Isle Vanquisher")

    fun alertsFor(catch: FishingCatch): Boolean =
        enabled && ((catch.rare && rare.value) || (catch.quantity > 1 && double.value))

    init {
        listen<FishingCatch>(GsmMod.events) { catch ->
            if (!alertsFor(catch)) return@listen
            val doubled = catch.quantity > 1 && double.value
            ClientFeedback.sendTitle(catch.creature, if (doubled) "Double Hook!" else "")
            ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            if (catch.rare && rare.value && party.value) {
                val player = Minecraft.getInstance().player ?: return@listen
                val pos = player.blockPosition()
                val coords = "[GSM] ${catch.creature} at ${ClientFeedback.formatCoords(pos.x, pos.y, pos.z)}"
                ClientFeedback.prefillChat(coords, "/pc $coords")
            }
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && vanquisher.value && GsmMod.skyBlock.island == SkyBlockIsland.CRIMSON_ISLE &&
                FishingParsers.isVanquisher(event.plain) && !CrimsonIsle.vanquisherAlertActive
            ) {
                ClientFeedback.sendTitle("Vanquisher", "Crimson Isle")
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            }
        }
    }
}
