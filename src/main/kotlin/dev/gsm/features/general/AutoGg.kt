package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft

@GsmFeature
internal object AutoGg : Feature(
    "auto_gg", "Auto GG", "says gg when a dungeon or kuudra run ends", Category.CHAT,
    setOf(SkyBlockIsland.CATACOMBS, SkyBlockIsland.KUUDRA),
) {
    private val cooldown = ChatCooldown()
    private var sentInWorld = false

    init {
        GsmMod.events.subscribe<WorldChangeEvent> { sentInWorld = false }
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || sentInWorld || !RunEndParser.isRunEnd(event.plain)) return@listen
            val connection = Minecraft.getInstance().connection ?: return@listen
            if (cooldown.tryAcquire(nowMs(), 10_000)) {
                connection.sendChat("gg")
                sentInWorld = true
            }
        }
    }

    override fun onDisable() = reset()

    private fun reset() {
        cooldown.reset()
        sentInWorld = false
    }
}

internal object RunEndParser {
    private const val KUUDRA_END = "[NPC] Elle: Good job everyone. A hard fought battle come to an end. Let's get out of here before we run into any more trouble!"

    fun isRunEnd(line: String): Boolean {
        val clean = stripFormatting(line).trim().replace('’', '\'')
        return clean == "> EXTRA STATS <" || clean == KUUDRA_END
    }
}
