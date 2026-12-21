package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import net.minecraft.client.Minecraft
import net.minecraft.util.ARGB

@GsmFeature
internal object DungeonRunStats : Feature(
    "dungeon_run_stats", "Dungeon Run Stats", "class milestone and essence for the run", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private const val ESSENCE_COLOR = 0xFFFF55FF.toInt()
    private val milestones = group("Milestone") { toggle("milestone", "Class Milestone", true) }
    private val milestoneHud = group("Milestone") {
        hud("milestone_hud", "Class Milestone", HudBounds(x = 8f, y = 208f), listOf("mage milestone: 3/9"), toggle = milestones)
    }
    private val essence = group("Essence") { toggle("essence", "Essence This Run", true) }
    private val essenceHud = group("Essence") {
        hud("essence_hud", "Essence", HudBounds(x = 8f, y = 224f),
            listOf("wither essence: 14", "undead essence: 6", "bonus wither found: 2"), toggle = essence)
    }

    private val runEssence = RunEssence()
    private var milestone: ClassMilestone? = null
    private var run = -1

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event.plain) }
        listen<ClientTickEvent>(GsmMod.events) { syncRun() }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, milestoneHud, preview = { listOf(milestoneLine(ClassMilestone(DungeonClass.MAGE, 3))) }) {
            listOfNotNull(milestone?.takeIf { milestones.value }?.let(::milestoneLine))
        }
        HudManager.registerLineHud(this, essenceHud, preview = ::essencePreview) {
            if (!essence.value) return@registerLineHud emptyList()
            runEssence.totals.map { (type, amount) -> essenceLine(type, amount) } +
                listOfNotNull(runEssence.bonusWitherFound.takeIf { it > 0 }?.let(::bonusWitherLine))
        }
    }

    private fun milestoneLine(current: ClassMilestone): HudLine = HudLine(listOf(
        HudSpan(current.dungeonClass.name.lowercase(), ARGB.opaque(current.dungeonClass.color)),
        HudSpan(" milestone: ", HudText.LABEL),
        HudSpan(
            "${current.number}/${ClassMilestoneParser.MAX_MILESTONE}",
            HudText.progressColor(current.number, ClassMilestoneParser.MAX_MILESTONE),
        ),
    ))

    private fun essencePreview(): List<HudLine> =
        listOf(essenceLine("wither", 14), essenceLine("undead", 6), bonusWitherLine(2))

    private fun essenceLine(type: String, amount: Int): HudLine = HudText.line("$type essence", amount.toString(), ESSENCE_COLOR)

    private fun bonusWitherLine(found: Int): HudLine = HudText.line("bonus wither found", found.toString(), HudText.GOOD)

    override fun onDisable() = clear()

    private fun clear() {
        runEssence.clear()
        milestone = null
    }

    private fun syncRun() {
        if (run == DungeonState.run) return
        run = DungeonState.run
        clear()
    }

    private fun onChat(line: String) {
        syncRun()
        ClassMilestoneParser.parse(line)?.let { milestone = it }
        Minecraft.getInstance().player?.let { runEssence.observe(line, it.gameProfile.name()) }
    }
}
