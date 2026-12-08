package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager

@GsmFeature
internal object Ragnarock : Feature(
    "ragnarock", "Ragnarock", "strength buff and cancelled cast popups", Category.DUNGEONS, islands = emptySet(),
    defaultEnabled = true,
) {
    private val buffPopup = toggle("ragnarock_popup", "Strength Buff Popup", true)
    private val cancelPopup = toggle("ragnarock_cancel_alert", "Cancelled Cast Popup")

    init {
        RagnarockCast.trackWhile { enabled && buffPopup.value }
        RagnarockCast.onBuff {
            if (enabled && buffPopup.value) PopupManager.toast("Ragnarock Active", "10.0s Strength Buff")
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (cancelPopup.value && GsmMod.skyBlock.inSkyBlock && RagnarockCast.cancelledInChat(event)) {
                PopupManager.toast("ragnarock cancelled", accentColor = HudText.RED)
            }
        }
    }
}
