package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.ClientFeedback
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.stripFormatting
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.Items

internal object SpiritLeap : Feature(
    "spirit_leap", "Spirit Leap", "colors leap slots by class", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val announce = toggle("party_chat", "Announce in party chat")
    private val unavailable = Regex("""\b(?:dead|offline|unavailable|disconnected)\b""", RegexOption.IGNORE_CASE)
    private val teleported = Regex("""You have teleported to ([A-Za-z0-9_]{1,16})!""")
    private var currentScreen: AbstractContainerScreen<*>? = null
    private var leapMenu = false
    private val destinations = DungeonSlotAnalysis { stack ->
        if (!stack.`is`(Items.PLAYER_HEAD)) null else Destination(
            stripFormatting(stack.hoverName.string).trim().lowercase(),
            SkyBlockItemUtil.metadata(stack).lore.any(unavailable::containsMatchIn),
        )
    }

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            val screen = event.client.gui.screen() as? AbstractContainerScreen<*>
            if (isLeapMenu(screen) && screen != null) {
                for (slot in screen.chestSlots()) destinations.forSlot(slot)
            }
        }
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events) { event ->
            if (!isLeapMenu(event.screen)) return@listen
            for (slot in event.screen.chestSlots()) {
                val destination = destinations.forSlot(slot) ?: continue
                val role = DungeonState.teammates[destination.name]
                val color = if (destination.blocked) 0xA15757 else role?.color ?: continue
                event.highlightSlot(slot, color, fillAlpha = 0x58, borderAlpha = 0xA0)
            }
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || !announce.value) return@listen
            val player = teleported.matchEntire(event.plain.trim())?.groupValues?.get(1) ?: return@listen
            ClientFeedback.sendPartyChat("Leaping to $player")
        }
        GsmMod.events.subscribe<WorldChangeEvent> { onDisable() }
    }

    override fun onDisable() {
        isLeapMenu(null)
    }

    private fun isLeapMenu(screen: AbstractContainerScreen<*>?): Boolean {
        if (screen !== currentScreen) {
            currentScreen = screen
            destinations.clear()
            val title = screen?.title?.string
            leapMenu = title == "Spirit Leap" || title == "Teleport to Player"
        }
        return leapMenu
    }

    private data class Destination(val name: String, val blocked: Boolean)
}
