package dev.gsm.features.dungeons.boss

import dev.gsm.features.dungeons.DungeonBoss
import dev.gsm.features.dungeons.FloorBossSolvers
import dev.gsm.features.dungeons.TerminalProgressHud
import dev.gsm.features.general.IslandHelpers
import net.minecraft.client.gui.components.LerpingBossEvent
import net.minecraft.network.chat.Component

internal object BossHudHooks {
    @JvmStatic
    fun bossBarName(event: LerpingBossEvent): Component {
        val name = event.name
        val label = DungeonBoss.bossBarHealth(name.string, event.progress) ?: return name
        return name.copy().append(Component.literal(" §8- §a$label"))
    }

    @JvmStatic
    fun title(text: Component): Component {
        FloorBossSolvers.observeTitle(text.string)
        if (IslandHelpers.hidesTitle(text.string)) return Component.empty()
        return TerminalProgressHud.replaceTitle(text) ?: text
    }
}
