package dev.gsm.features.chat

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ContainerClickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.ClientFeedback
import dev.gsm.util.chestSlots
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.inventory.ContainerInput

@GsmFeature
internal object AbiphoneHelper : Feature(
    "abiphone_helper", "Abiphone Helper", "click to redial failed calls and call mismyla", Category.CHAT, defaultEnabled = true,
) {
    private val redialBadSignal = toggle("redial_bad_signal", "Click to Redial", true)
        .describedAs("when an abiphone call hits bad signal")
    private val callMismyla = toggle("call_mismyla", "Click to Call Mismyla")
        .describedAs("after completing a commission")

    private val redial = AbiphoneHelperLogic.CallRedialTracker()
    private val commissions = AbiphoneHelperLogic.CommissionCallTracker()

    init {
        ClientSendMessageEvents.COMMAND.register { command ->
            if (!enabled || !redialBadSignal.value || !GsmMod.skyBlock.inSkyBlock) return@register
            redial.recordCommand(command, nowMs())
        }
        listen<ContainerClickEvent>(GsmMod.events, handler = ::onContainerClick)
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) onChat(event.plain)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        redial.reset()
        commissions.reset()
    }

    private fun onContainerClick(event: ContainerClickEvent) {
        if (!redialBadSignal.value || event.button != 0 || event.input != ContainerInput.PICKUP) return
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        if (screen.menu.containerId != event.containerId) return
        val slot = screen.chestSlots().firstOrNull { it.index == event.slot } ?: return
        if (!slot.hasItem()) return
        redial.recordMenuClick(screen.title.string, slot.item.hoverName.string, nowMs())
    }

    private fun onChat(plain: String) {
        val now = nowMs()
        if (redialBadSignal.value) {
            redial.onChat(plain, now)?.let { ClientFeedback.sendClickable(it.text, it.command) }
        }
        if (callMismyla.value) {
            val state = GsmMod.skyBlock
            commissions.onChat(plain, state.island, state.area, now)?.let { ClientFeedback.sendClickable(it.text, it.command) }
        }
    }
}
