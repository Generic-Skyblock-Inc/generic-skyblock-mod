package dev.gsm.features.chat

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.ActiveTextCollector
import net.minecraft.client.gui.components.ChatComponent
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component

@GsmFeature
internal object NpcPromptConfirm : Feature(
    "npc_prompt_confirm", "NPC Prompt Confirm", "click anywhere in chat to accept npc yes prompts", Category.CHAT,
) {
    private val state = NpcPromptState()

    init {
        ClientReceiveMessageEvents.GAME.register { message, overlay ->
            if (overlay || !enabled || !GsmMod.skyBlock.inSkyBlock) return@register
            state.onSystemMessage(message.string, clickCommands(message), nowMs())
        }
        ClientSendMessageEvents.COMMAND.register { command ->
            if (!enabled) return@register
            state.onPromptAnswered(command)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { state.clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { state.clear() }
        ScreenEvents.AFTER_INIT.register { client, screen, _, _ ->
            if (screen !is ChatScreen) return@register
            var clickedPromptCommand: String? = null
            ScreenMouseEvents.beforeMouseClick(screen).register { _, click ->
                clickedPromptCommand = null
                if (!enabled || !GsmMod.skyBlock.inSkyBlock) return@register
                if (click.button() != InputConstants.MOUSE_BUTTON_LEFT || click.hasShiftDown() || !state.hasPending(nowMs())) return@register
                clickedPromptCommand = hoveredRunCommand(client, click.x(), click.y())
            }
            ScreenMouseEvents.afterMouseClick(screen).register { _, click, consumed ->
                val clicked = clickedPromptCommand
                clickedPromptCommand = null
                if (!enabled || !GsmMod.skyBlock.inSkyBlock) return@register consumed
                if (click.button() != InputConstants.MOUSE_BUTTON_LEFT) return@register consumed
                if (consumed) {
                    if (clicked != null) state.onPromptAnswered(clicked)
                    return@register true
                }
                if (click.hasControlDown() || click.hasShiftDown() || click.hasAltDown()) return@register false
                val command = state.takeAcceptCommand(nowMs()) ?: return@register false
                ClientFeedback.sendServerCommand(command)
                true
            }
        }
    }

    override fun onDisable() = state.clear()

    private fun hoveredRunCommand(client: Minecraft, mouseX: Double, mouseY: Double): String? {
        val finder = ActiveTextCollector.ClickableStyleFinder(client.font, mouseX.toInt(), mouseY.toInt())
        client.gui.hud.chat.captureClickableText(
            finder,
            client.window.guiScaledHeight,
            client.gui.hud.guiTicks,
            ChatComponent.DisplayMode.FOREGROUND,
        )
        return (finder.result()?.clickEvent as? ClickEvent.RunCommand)?.command()
    }

    private fun clickCommands(component: Component): List<String> = buildList {
        fun visit(node: Component) {
            (node.style.clickEvent as? ClickEvent.RunCommand)?.let { add(it.command()) }
            node.siblings.forEach(::visit)
        }
        visit(component)
    }
}
