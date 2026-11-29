package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.mining.MiningSuiteLogic.Crystal
import dev.gsm.features.mining.MiningSuiteLogic.CrystalStatus
import dev.gsm.features.mining.MiningSuiteLogic.ForgeStatus
import dev.gsm.features.mining.MiningSuiteLogic.Powder
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.formatCoins
import dev.gsm.util.nowMs
import net.minecraft.core.BlockPos

internal object MiningSuite : Feature(
    "mining_suite", "Mining Suite", "mining trackers and alerts", Category.MINING,
    glaciteIslands, defaultEnabled = true,
) {
    private val forgeHud = group("Forge") {
        hud("forge_hud", "Forge and Sky Mall", HudBounds(x = 8f, y = 38f))
    }
    private val forgeReadyAlerts = group("Forge") { toggle("forge_ready_alerts", "Forge ready alerts", true) }
    private val nucleusHud = group("Display") {
        hud("nucleus_hud", "Crystal Nucleus", HudBounds(y = 52f, anchor = HudAnchor.TOP_CENTER))
    }
    private val powderHud = group("Powder Session") {
        hud("powder_hud", "Powder session", HudBounds(x = 8f, y = 132f), listOf(
            "Mithril: +2,500 (5,000/hr)",
            "Gemstone: +15,000 (30,000/hr)",
            "Glacite: +0 (0/hr)",
            "Chests opened: 12",
        ))
    }
    private val fetchurSolver = group("Solvers") { toggle("fetchur_solver", "Fetchur solver", true) }
    private val puzzlerSolver = group("Solvers") { toggle("puzzler_solver", "Puzzler solver", true) }
    private val miningEventAlerts = group("Alerts") { toggle("mining_event_alerts", "Mining event alerts", true) }
    private val forge = MiningSuiteLogic.ForgeTracker()
    private val nucleus = MiningSuiteLogic.NucleusTracker()
    private val powder = MiningSuiteLogic.PowderSession()
    private var skymallPerk: String? = null

    @Volatile
    private var puzzlerTarget: BlockPos? = null

    init {
        group("Powder Session") { action("reset_session", "Reset powder session") { powder.reset(nowMs()) } }
        listen<TabListUpdateEvent>(GsmMod.events) { updateTab(it.lines) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) updateChat(event.plain)
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderPuzzler)
        GsmMod.events.subscribe<WorldChangeEvent> { leaveWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }

        HudManager.registerCustomHud(this, forgeHud, ::forgeDisplay)
        HudManager.registerCustomHud(this, nucleusHud, ::nucleusDisplay)
        HudManager.registerTextHud(this, powderHud, "Powder session", ::powderDisplay)
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island in islands) updateTab(GsmMod.skyBlock.tabLines)
    }

    override fun onDisable() = clear()

    private fun updateTab(lines: List<String>) {
        val ready = forge.updateTab(lines)
        if (forgeReadyAlerts.value) {
            for (slot in ready) PopupManager.toast("Forge Ready", slot.item)
        }
        if (GsmMod.skyBlock.island == SkyBlockIsland.CRYSTAL_HOLLOWS) nucleus.updateTab(lines)
        powder.updateTab(lines, nowMs())
    }

    private fun updateChat(line: String) {
        when (GsmMod.skyBlock.island) {
            SkyBlockIsland.DWARVEN_MINES -> updatePuzzles(line)
            SkyBlockIsland.CRYSTAL_HOLLOWS -> nucleus.updateChat(line)
            else -> Unit
        }
        powder.updateChat(line, nowMs())
        MiningSuiteLogic.skymallPerk(line)?.let { perk ->
            skymallPerk = perk
            if (miningEventAlerts.value) PopupManager.banner("Sky Mall", perk, tag = "mining_suite_sky_mall")
        }
        if (miningEventAlerts.value) {
            MiningSuiteLogic.miningAnnouncement(line)?.let { PopupManager.banner(it.title, it.subtitle) }
        }
    }

    private fun updatePuzzles(line: String) {
        if (fetchurSolver.value) {
            MiningSuiteLogic.solveFetchur(line)?.let { answer ->
                val item = "${answer.count}× ${answer.item}"
                ClientFeedback.sendClientMessage("Fetchur: $item")
                PopupManager.banner("Fetchur", item, tag = "mining_suite_fetchur")
            }
        }
        if (MiningSuiteLogic.puzzlerFinished(line)) puzzlerTarget = null
        if (!puzzlerSolver.value) return
        MiningSuiteLogic.solvePuzzler(line)?.let { (x, y, z) ->
            puzzlerTarget = BlockPos(x, y, z)
            val coordinates = "$x, $y, $z"
            ClientFeedback.sendClientMessage("Puzzler: mine $coordinates")
            PopupManager.banner("Puzzler", "Mine $coordinates", tag = "mining_suite_puzzler")
        }
    }

    private fun renderPuzzler(event: WorldRenderEvent) {
        if (!puzzlerSolver.value || GsmMod.skyBlock.island != SkyBlockIsland.DWARVEN_MINES) return
        val target = puzzlerTarget ?: return
        WorldRenderUtil.drawGizmos(event.context, throughWalls = true) {
            WorldRenderUtil.emitBlockBox(this, target.x, target.y, target.z, HudText.AQUA)
        }
    }

    private fun forgeDisplay(preview: Boolean): HudContent? {
        val slots = if (preview) listOf(
            MiningSuiteLogic.ForgeSlot(1, "Refined Mithril", ForgeStatus.Running("1h 12m")),
            MiningSuiteLogic.ForgeSlot(2, "Gemstone Mixture", ForgeStatus.Ready),
        ) else forge.slots
        val perk = if (preview) "+50 Mining Fortune" else skymallPerk
        if (slots.isEmpty() && perk == null) return null
        return HudContent(buildList {
            if (slots.isNotEmpty()) addAll(HudText.lines(emptyList(), "Forge").lines)
            for (slot in slots) {
                val label = "${slot.number}) ${slot.item}"
                val row = when (val status = slot.status) {
                    ForgeStatus.Ready -> HudText.value(label, "Ready", HudText.GREEN)
                    is ForgeStatus.Running -> HudText.value(label, status.remaining, HudText.YELLOW)
                }
                addAll(row.lines)
            }
            if (perk != null) addAll(HudText.value("Sky Mall", perk, HudText.AQUA).lines)
        })
    }

    private fun nucleusDisplay(preview: Boolean): HudContent? {
        if (!preview && GsmMod.skyBlock.island != SkyBlockIsland.CRYSTAL_HOLLOWS) return null
        return HudContent(buildList {
            addAll(HudText.lines(emptyList(), "Crystal Nucleus").lines)
            for (crystal in Crystal.entries) {
                val status = if (preview) CrystalStatus.entries[crystal.ordinal % CrystalStatus.entries.size] else nucleus.status(crystal)
                val color = when (status) {
                    CrystalStatus.NOT_FOUND -> HudText.RED
                    CrystalStatus.FOUND -> HudText.YELLOW
                    CrystalStatus.PLACED -> HudText.GREEN
                }
                addAll(HudText.value(crystal.label, status.label, color).lines)
            }
        })
    }

    private fun powderDisplay(): List<String> {
        if (!powder.hasActivity) return emptyList()
        val now = nowMs()
        return Powder.entries.map { type ->
            val gain = formatCoins(powder.gained(type).toDouble())
            val rate = powder.hourlyRate(type, now)?.let { "${formatCoins(it)}/hr" } ?: "—"
            "${type.label}: +$gain ($rate)"
        } + "Chests opened: ${powder.chestsOpened}"
    }

    private fun leaveWorld() {
        puzzlerTarget = null
        nucleus.clear()
        powder.leaveWorld(nowMs())
    }

    private fun clear() {
        leaveWorld()
        powder.reset(nowMs())
        forge.clear()
        skymallPerk = null
    }
}
