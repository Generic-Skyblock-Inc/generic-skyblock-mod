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
import dev.gsm.features.mining.MiningWaypointRender
import dev.gsm.features.mining.MiningWaypointRender.Mark
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.UUID

@GsmFeature
internal object CrimsonReputation : Feature(
    "crimson_reputation", "Crimson Reputation", "reputation hud, quest waypoints, daily bosses and npc sack hints", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.CRIMSON_ISLE), defaultEnabled = true,
) {
    private const val QUEST_SCAN_INTERVAL = 5
    private const val QUEST_COLOR = 0xFFFFFFFF.toInt()

    private val reputationHelper =
        toggle("reputation_helper", "Reputation Helper", false).describedAs("reputation and daily quest status from the tab list")
    private val reputationHud = hud("reputation_hud", "Reputation HUD", HudBounds(x = 8f, y = 86f), listOf(
        "Barbarian Reputation: 19,130", "Quests ready: 2/5", "Rescue Mission: ready", "Slugfish: todo",
        "Minibosses: 3/5", " Ashfang: todo", "Kuudra: 4/5", " T5 Infernal: todo",
    ))
    private val questWaypoints = toggle("quest_waypoints", "Quest Waypoints", true).describedAs("marks where to do your accepted daily quests")
    private val hideReadyQuests = toggle("hide_ready_quests", "Hide Finished Quests")
    private val dailyMinibosses = toggle("daily_minibosses", "Daily Minibosses", true)
    private val dailyKuudra = toggle("daily_kuudra", "Daily Kuudra Tiers", true)
    private val npcSackHints =
        toggle("npc_sack_hints", "Sack Hints", true).describedAs("click to get what pablo, sirih or avorius ask for from sacks")

    private val reputation = ReputationTracker()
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
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            clearWorld()
            CrimsonDailies.forget()
        }
        HudManager.registerLineHud(this, reputationHud, title = "Reputation", preview = ::previewLines) {
            val quests = if (reputationHelper.value) reputation.hudLines(hideReadyQuests.value) else emptyList()
            quests + CrimsonDailies.hudLines(dailyMinibosses.value, dailyKuudra.value)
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
        if (reputation.questWidgetFound) CrimsonDailies.questsSeen(reputation.quests.mapTo(mutableSetOf()) { it.name })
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
        CrimsonDailies.onChat(event.plain)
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
        ClientFeedback.prefillChat("${request.npc.label.lowercase()} wants ${request.itemName.lowercase()}, click to grab it from sacks",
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
        if (marks.isNotEmpty()) MiningWaypointRender.render(event, marks, MiningWaypointRender.Style.BOX, beacon = true)
    }
}

internal object CrimsonDailies {
    private val logger = LoggerFactory.getLogger("GSM Crimson")
    private var owner: UUID? = null
    private var store: DailyBossesStore? = null
    private var bosses: DailyBosses? = null

    fun onChat(message: String) = update { it.onChat(message) }

    fun kuudraComplete(tier: KuudraChestProfit.Key) = update { it.kuudraComplete(tier) }

    fun questsSeen(names: Set<String>) = update { it.questsSeen(names) }

    fun hudLines(showMinibosses: Boolean, showKuudra: Boolean): List<HudLine> =
        if (!showMinibosses && !showKuudra) emptyList() else loaded()?.hudLines(showMinibosses, showKuudra).orEmpty()

    fun forget() {
        owner = null
        store = null
        bosses = null
    }

    private fun update(change: (DailyBosses) -> Boolean) {
        val current = loaded() ?: return
        if (!change(current)) return
        try {
            store?.save(current.data)
        } catch (error: IOException) {
            logger.warn("Could not save crimson dailies", error)
        }
    }

    private fun loaded(): DailyBosses? {
        val uuid = Minecraft.getInstance().player?.uuid ?: return null
        if (owner == uuid) return bosses
        forget()
        owner = uuid
        bosses = try {
            val next = DailyBossesStore(GsmPaths.default, uuid).also { store = it }
            DailyBosses(next.load())
        } catch (corrupt: IllegalArgumentException) {
            logger.warn("Crimson dailies were corrupt, starting fresh", corrupt)
            DailyBosses()
        } catch (unreadable: IOException) {
            logger.warn("Could not read crimson dailies, tracking this session only", unreadable)
            store = null
            DailyBosses()
        }
        return bosses
    }
}
