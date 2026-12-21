package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.inventory.ProfileScoped
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WaypointMarks
import dev.gsm.util.WaypointMarks.Mark
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import org.slf4j.LoggerFactory
import java.io.IOException

@GsmFeature
internal object CrimsonReputation : Feature(
    "crimson_reputation", "Crimson Reputation", "reputation hud, quest waypoints, daily bosses and npc sack hints", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.CRIMSON_ISLE), defaultEnabled = true,
) {
    private const val HUD = "HUD"
    private const val QUESTS = "Quests"
    private const val DAILY_TASKS = "Daily Tasks"
    private const val HELPERS = "Helpers"
    private const val QUEST_SCAN_INTERVAL = 5
    private const val QUEST_COLOR = 0xFFFFFFFF.toInt()

    private val reputationHelper = group(HUD) {
        toggle("reputation_helper", "Reputation Helper", false).describedAs("reputation and daily quest status from the tab list")
    }
    private val reputationHud = group(HUD) {
        hud(
            "reputation_hud", "Reputation HUD", HudBounds(x = 8f, y = 86f), listOf(
                "Barbarian Reputation: 19,130", "Quests ready: 2/5", "Rescue Mission: ready", "Slugfish: todo",
                "Minibosses: 3/5", " Ashfang: todo", "Kuudra: 4/5", " T5 Infernal: todo",
            ),
            onToggle = { on ->
                if (on) {
                    reputationHelper.value = true
                } else {
                    reputationHelper.value = false
                    dailyMinibosses.value = false
                    dailyKuudra.value = false
                }
            },
            visibleWhen = { reputationHelper.value || dailyMinibosses.value || dailyKuudra.value },
        )
    }
    private val questWaypoints = group(QUESTS) {
        toggle("quest_waypoints", "Quest Waypoints", true).describedAs("marks where to do your accepted daily quests")
    }
    private val hideReadyQuests = group(QUESTS) {
        toggle("hide_ready_quests", "Hide Finished Quests", visibleWhen = { reputationHelper.value })
    }
    private val dailyMinibosses = group(DAILY_TASKS) {
        toggle("daily_minibosses", "Daily Minibosses", true).describedAs("tracks the 5 daily crimson minibosses on the hud")
    }
    private val dailyKuudra = group(DAILY_TASKS) {
        toggle("daily_kuudra", "Daily Kuudra Tiers", true).describedAs("tracks daily kuudra tier completions on the hud")
    }
    private val npcSackHints = group(HELPERS) {
        toggle("npc_sack_hints", "Sack Hints", true).describedAs("click to get what pablo, sirih or avorius ask for from sacks")
    }

    private val reputation = ReputationTracker()
    private val dailies = CrimsonDailies
    private val questCatalog = SkyHanniRepo.constant("CrimsonIsleReputation", ReputationQuestCatalog::parse)
    private val npcHintAt = mutableMapOf<CrimsonNpc, Long>()
    private var questScanDelay = 0

    @Volatile
    private var questMarks = emptyList<Mark>()

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<TabListUpdateEvent>(GsmMod.events) { updateTab(it.lines) }
        listen<ClientTickEvent>(GsmMod.events) { updateQuestMarks() }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderQuestMarks)
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearWorld() }
        HudManager.registerLineHud(this, reputationHud, title = "Reputation", preview = ::previewLines) {
            val quests = if (reputationHelper.value) reputation.hudLines(hideReadyQuests.value) else emptyList()
            quests + dailies.hudLines(dailyMinibosses.value, dailyKuudra.value)
        }
    }

    private fun previewLines(): List<HudLine> {
        val tracker = ReputationTracker()
        tracker.updateTab(listOf("Barbarian Reputation:", " 19,130", "Faction Quests:", " ✔ Rescue Mission", " ✖ Slugfish x1"))
        val dailies = DailyBosses(DailyBossesData(
            minibosses = CrimsonIsleParser.Boss.entries.take(3).toSet(),
            kuudra = KuudraChestProfit.Key.entries.take(4).toSet(),
        ))
        return tracker.hudLines() + dailies.hudLines(showMinibosses = true, showKuudra = true)
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island == SkyBlockIsland.CRIMSON_ISLE) updateTab(GsmMod.skyBlock.tabLines)
    }

    override fun onDisable() {
        clearWorld()
    }

    private fun updateTab(lines: List<String>) {
        reputation.updateTab(lines)
        if (reputation.questWidgetFound) dailies.questsSeen(lines, reputation.quests.mapTo(mutableSetOf()) { it.name })
    }

    private fun clearWorld() {
        reputation.reset()
        npcHintAt.clear()
        questScanDelay = 0
        questMarks = emptyList()
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        reputation.onChat(event.plain)
        dailies.onChat(event.plain)
        CrimsonNpcRequests.parse(event.plain)?.let(::onNpcRequest)
    }

    private fun onNpcRequest(request: NpcRequest) {
        if (!npcSackHints.value) return
        val faction = reputation.faction
        if (request.npc.faction != null && faction != null && faction != request.npc.faction) return
        val now = nowMs()
        val last = npcHintAt[request.npc]
        if (last != null && now - last < request.npc.cooldownMs) return
        val player = Minecraft.getInstance().player ?: return
        val carried = player.inventory.nonEquipmentItems.any { stack ->
            !stack.isEmpty && (SkyBlockItemUtil.metadata(stack).id == request.itemId || request.itemName in stack.hoverName.string)
        }
        if (carried) return
        npcHintAt[request.npc] = now
        ClientFeedback.sendClickable("${request.npc.label.lowercase()} wants ${request.itemName.lowercase()}, click to grab it from sacks",
            CrimsonNpcRequests.sackCommand(request))
    }

    private fun updateQuestMarks() {
        if (questScanDelay-- > 0) return
        questScanDelay = QUEST_SCAN_INTERVAL - 1
        questMarks = if (questWaypoints.value) findQuestMarks() else emptyList()
    }

    private fun findQuestMarks(): List<Mark> {
        val catalog = questCatalog.value ?: return emptyList()
        return reputation.quests.filter { it.status == ReputationTracker.Status.ACCEPTED }.mapNotNull { quest ->
            catalog.locationOf(quest.name)?.let { Mark(it, quest.name, QUEST_COLOR) }
        }.distinctBy { it.position }
    }

    private fun renderQuestMarks(event: WorldRenderEvent) {
        val marks = questMarks
        if (marks.isNotEmpty()) WaypointMarks.render(event, marks, WaypointMarks.Style.BOX, beacon = true)
    }
}

internal object CrimsonDailies {
    private val logger = LoggerFactory.getLogger("GSM Crimson")

    private class ProfileDailies(val store: DailyBossesStore, val bosses: DailyBosses)

    private val profiles = ProfileScoped.tracked("crimson dailies") { uuid, profile ->
        val store = DailyBossesStore(GsmPaths.default, uuid, profile)
        try {
            ProfileDailies(store, DailyBosses(store.load()))
        } catch (corrupt: IllegalArgumentException) {
            logger.warn("Crimson dailies were corrupt, starting fresh", corrupt)
            ProfileDailies(store, DailyBosses())
        }
    }

    fun onChat(message: String) = update(profiles.writable) { it.onChat(message) }

    fun kuudraComplete(tier: KuudraChestProfit.Key) = update(profiles.writable) { it.kuudraComplete(tier) }

    fun questsSeen(tabLines: List<String>, names: Set<String>) = update(profiles.writableFor(tabLines)) { it.questsSeen(names) }

    fun hudLines(showMinibosses: Boolean, showKuudra: Boolean): List<HudLine> =
        if (!showMinibosses && !showKuudra) emptyList() else profiles.current?.bosses?.hudLines(showMinibosses, showKuudra).orEmpty()

    private fun update(target: ProfileDailies?, change: (DailyBosses) -> Boolean) {
        val current = target ?: return
        if (!change(current.bosses)) return
        try {
            current.store.save(current.bosses.data)
        } catch (error: IOException) {
            logger.warn("Could not save crimson dailies", error)
        }
    }
}
