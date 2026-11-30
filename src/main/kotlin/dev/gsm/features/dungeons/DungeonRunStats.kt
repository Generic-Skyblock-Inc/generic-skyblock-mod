package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager
import net.minecraft.client.Minecraft

internal object DungeonRunStats : Feature(
    "dungeon_run_stats", "Dungeon Run Stats", "class milestone and essence for the run", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val milestones = group("milestone") { toggle("milestone", "class milestone", true) }
    private val milestoneHud = group("milestone") {
        hud("milestone_hud", "class milestone", HudBounds(x = 8f, y = 240f, anchor = HudAnchor.CENTER_LEFT), listOf("mage milestone: 3/9"))
    }
    private val essence = group("essence") { toggle("essence", "essence this run", true) }
    private val essenceHud = group("essence") {
        hud("essence_hud", "essence", HudBounds(x = 8f, y = 260f, anchor = HudAnchor.CENTER_LEFT),
            listOf("wither essence: 14", "undead essence: 6", "bonus wither found: 2"))
    }

    private val runEssence = RunEssence()
    private var milestone: ClassMilestone? = null
    private var run = -1

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event.plain) }
        listen<ClientTickEvent>(GsmMod.events) {
            if (run != DungeonState.run) {
                run = DungeonState.run
                clear()
            }
        }
        HudManager.registerTextHud(this, milestoneHud) {
            val current = milestone?.takeIf { milestones.value } ?: return@registerTextHud emptyList()
            listOf("${current.dungeonClass.name.lowercase()} milestone: ${current.number}/${ClassMilestoneParser.MAX_MILESTONE}")
        }
        HudManager.registerTextHud(this, essenceHud) {
            if (!essence.value) return@registerTextHud emptyList()
            runEssence.totals.map { (type, amount) -> "$type essence: $amount" } +
                listOfNotNull(runEssence.bonusWitherFound.takeIf { it > 0 }?.let { "bonus wither found: $it" })
        }
    }

    override fun onDisable() = clear()

    private fun clear() {
        runEssence.clear()
        milestone = null
    }

    private fun onChat(line: String) {
        ClassMilestoneParser.parse(line)?.let { milestone = it }
        Minecraft.getInstance().player?.let { runEssence.observe(line, it.gameProfile.name()) }
    }
}
