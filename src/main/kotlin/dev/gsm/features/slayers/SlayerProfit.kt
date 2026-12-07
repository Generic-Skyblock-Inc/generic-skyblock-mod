package dev.gsm.features.slayers

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.EconomyPrices
import dev.gsm.features.slayers.SlayerBossLogic.FightUpdate
import dev.gsm.features.slayers.SlayerProfitLogic.Ledger
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.formatCoins
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.network.chat.HoverEvent
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.phys.AABB
import org.slf4j.LoggerFactory
import java.io.IOException

@GsmFeature
internal object SlayerProfit : Feature(
    "slayer_profit", "Slayer Profit", "drops and their value per boss", Category.SLAYERS,
) {
    private const val SAMPLE_INTERVAL_TICKS = 5
    private const val SAVE_INTERVAL_MS = 15_000L
    private const val GROUND_RANGE = 15.0
    private const val HUD_ITEM_LINES = 6
    private const val LABEL_COLOR = 0xFFFFD166.toInt()
    private const val SESSION = "Session"
    private const val TOTAL = "Total"

    private val display = hud("profit", "Slayer Profit", HudBounds(x = 8f, y = 86f),
        listOf("Voidgloom Seraph IV (Session)", "Bosses: 12", "Null Sphere x412: 1.1M", "Summoning Eye x1: 1.9M",
            "drop value: 3.0M", "per boss: 250k"))
    private val mode = dropdown("mode", "Show", listOf(SESSION, TOTAL), SESSION)
    private val groundLabels = group("Items on Ground") { toggle("ground_labels", "Label Valuable Drops", true) }
    private val minimumLabelValue = group("Items on Ground") { slider("minimum_value", "Minimum Value", 50_000.0, 0.0..5_000_000.0) }

    private data class GroundLabel(val item: ItemEntity, val text: String)

    private val logger = LoggerFactory.getLogger(SlayerProfit::class.java)
    private val store by lazy { SlayerProfitStore(with(GsmPaths.default) { resolveFile(slayerProfitFile) }) }
    private var totalsLoaded = false
    private var totalsDirty = false
    private var lastSaveAttemptMs = 0L
    private val session = Ledger()
    private val totals = Ledger()
    private var fight = SlayerBossLogic.Fight()
    private val attribution = SlayerProfitLogic.Attribution()
    private val inventory = SlayerProfitLogic.InventoryDelta()
    private var sampleDelay = 0

    @Volatile
    private var labels = emptyList<GroundLabel>()

    init {
        action("reset_session", "Reset Session", session::clear)
        action("reset_totals", "Reset Totals") {
            totals.clear()
            totalsDirty = true
            saveTotals()
        }
        listen<ScoreboardUpdateEvent>(GsmMod.events) { event ->
            val now = nowMs()
            onFightUpdate(fight.scoreboard(if (GsmMod.skyBlock.inSkyBlock) event.lines else emptyList(), now), now)
        }
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events, handler = ::tick)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { leaveWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            leaveWorld()
            fight = SlayerBossLogic.Fight()
            attribution.reset()
            inventory.reset()
        }
        HudManager.registerLineHud(this, display, preview = ::previewLines, lines = ::hudLines)
    }

    override fun onEnable() {
        if (!totalsLoaded) loadTotals()
        if (GsmMod.skyBlock.inSkyBlock) fight.scoreboard(GsmMod.skyBlock.scoreboardLines, nowMs())
    }

    override fun onDisable() {
        saveTotals()
        leaveWorld()
        fight = SlayerBossLogic.Fight()
        attribution.reset()
        inventory.reset()
        session.clear()
    }

    private fun loadTotals() {
        totalsLoaded = try {
            totals.replace(store.load())
            true
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read slayer profit totals", error)
            false
        }
    }

    private fun saveTotals() {
        if (!totalsLoaded || !totalsDirty) return
        lastSaveAttemptMs = nowMs()
        try {
            store.save(totals.all)
            totalsDirty = false
        } catch (error: IOException) {
            logger.warn("Could not save slayer profit totals", error)
        }
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !GsmMod.skyBlock.inSkyBlock) return
        val now = nowMs()
        onFightUpdate(fight.chat(event.plain, now), now)
        if (SlayerProfitLogic.isInventoryTransfer(event.plain)) inventory.externalTransfer(now)
        if (!SlayerProfitLogic.isSackMessage(event.plain)) return
        val boss = attribution.current(now) ?: return
        val family = SlayerProfitLogic.family(boss) ?: return
        for (part in event.formatted.toFlatList()) {
            val hover = part.style.hoverEvent as? HoverEvent.ShowText ?: continue
            for (gain in SlayerProfitLogic.sackGains(hover.value().string)) {
                val id = SlayerProfitLogic.dropForName(family, gain.name) ?: continue
                recordDrop(boss, id, gain.amount)
            }
        }
    }

    private fun onFightUpdate(update: FightUpdate?, now: Long) {
        val previous = attribution.current(now)
        attribution.quest(fight.quest?.title, now)
        if (update !is FightUpdate.Slain) return
        val boss = attribution.current(now) ?: previous ?: return
        session.recordBoss(boss)
        totals.recordBoss(boss)
        totalsDirty = true
        saveTotals()
    }

    private fun recordDrop(boss: String, id: String, amount: Int) {
        session.recordDrop(boss, id, amount.toLong())
        totals.recordDrop(boss, id, amount.toLong())
        totalsDirty = true
    }

    private fun tick(event: ClientTickEvent) {
        val now = nowMs()
        fight.expireSidebar(now)
        attribution.quest(fight.quest?.title, now)
        recordGains(inventory.settled(now))
        if (totalsDirty && now - lastSaveAttemptMs >= SAVE_INTERVAL_MS) saveTotals()
        if (sampleDelay > 0) {
            sampleDelay--
            return
        }
        sampleDelay = SAMPLE_INTERVAL_TICKS - 1
        val player = event.client.player
        val boss = attribution.current(now)
        val family = boss?.let(SlayerProfitLogic::family)
        val screen = event.client.gui.screen()
        if (player == null || !GsmMod.skyBlock.inSkyBlock || boss == null || family == null || (screen != null && screen !is ChatScreen)) {
            inventory.invalidate()
        } else {
            val counts = mutableMapOf<String, Int>()
            for (stack in player.inventory.nonEquipmentItems) {
                if (stack.isEmpty) continue
                val id = SkyBlockItemUtil.metadata(stack).marketId ?: continue
                if (SlayerProfitLogic.isDrop(family, id)) counts[id] = (counts[id] ?: 0) + stack.count
            }
            inventory.observe(boss, attribution.questNumber, counts, now)
        }
        labels = if (player != null && groundLabels.value && GsmMod.skyBlock.inSkyBlock && fight.quest != null) groundLabels(event.client) else emptyList()
    }

    private fun recordGains(gains: List<SlayerProfitLogic.Gain>) {
        for (gain in gains) recordDrop(gain.boss, gain.id, gain.amount)
    }

    private fun sellValues(): (String) -> Double? {
        val snapshot = GsmMod.prices.snapshot
        val npc = NeuRepo.npcSellPrices.value
        return { id -> EconomyPrices.sellValue(snapshot, id, npc?.price(id)) }
    }

    private fun groundLabels(client: Minecraft): List<GroundLabel> {
        val level = client.level ?: return emptyList()
        val player = client.player ?: return emptyList()
        val sellValue = sellValues()
        val area = AABB.ofSize(player.position(), 2 * GROUND_RANGE, 2 * GROUND_RANGE, 2 * GROUND_RANGE)
        return level.getEntitiesOfClass(ItemEntity::class.java, area) { it.isAlive }.mapNotNull { item ->
            val stack = item.item
            val metadata = SkyBlockItemUtil.metadata(stack)
            val unit = metadata.marketId?.let(sellValue) ?: return@mapNotNull null
            val value = unit * stack.count
            if (value < minimumLabelValue.value) return@mapNotNull null
            val count = if (stack.count > 1) " x${stack.count}" else ""
            GroundLabel(item, "${metadata.displayName}$count: ${formatCoins(value)}")
        }
    }

    private fun render(event: WorldRenderEvent) {
        val current = labels
        if (current.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for ((item, text) in current) {
                if (!item.isAlive) continue
                val position = item.getPosition(event.tickDelta)
                WorldRenderUtil.emitDistanceText(this, camera, position.x, position.y + 0.8, position.z, text, LABEL_COLOR)
            }
        }
    }

    private fun hudLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val boss = attribution.current(nowMs()) ?: attribution.last ?: return emptyList()
        val ledger = if (mode.value == TOTAL) totals else session
        val tally = ledger[boss]
        if (tally.bosses == 0L && tally.items.isEmpty()) return emptyList()
        val valuation = SlayerProfitLogic.value(tally, sellValues())
        return buildList {
            add(headerLine(boss, mode.value))
            add(HudText.line("Bosses", tally.bosses.toString()))
            for (line in valuation.lines.take(HUD_ITEM_LINES)) {
                add(itemLine(SlayerProfitLogic.displayName(line.id), line.amount, line.value?.let(::formatCoins)))
            }
            if (valuation.lines.size > HUD_ITEM_LINES) add(HudText.text("+${valuation.lines.size - HUD_ITEM_LINES} more", HudText.MUTED))
            add(dropValueLine(formatCoins(valuation.total), valuation.unpriced))
            valuation.perBoss(tally.bosses)?.let { add(HudText.line("per boss", formatCoins(it), HudText.COINS)) }
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        headerLine("Voidgloom Seraph IV", SESSION),
        HudText.line("Bosses", "12"),
        itemLine("Null Sphere", 412, "1.1M"),
        itemLine("Summoning Eye", 1, "1.9M"),
        dropValueLine("3.0M", 0),
        HudText.line("per boss", "250k", HudText.COINS),
    )

    private fun headerLine(boss: String, mode: String): HudLine = HudLine(listOf(
        HudSpan(boss, SlayerQuestLogic.tierColor(boss) ?: HudText.AQUA),
        HudSpan(" ($mode)", HudText.MUTED),
    ))

    private fun itemLine(name: String, amount: Long, value: String?): HudLine =
        if (value == null) HudText.line("$name x$amount", "?", HudText.MUTED) else HudText.line("$name x$amount", value, HudText.COINS)

    private fun dropValueLine(total: String, unpriced: Long): HudLine = HudLine(buildList {
        addAll(HudText.line("drop value", total, HudText.COINS).spans)
        if (unpriced > 0) add(HudSpan(" ($unpriced unpriced)", HudText.MUTED))
    })

    private fun leaveWorld() {
        recordGains(inventory.flush())
        saveTotals()
        inventory.reset()
        attribution.clearActiveQuest()
        fight.clearQuest()
        sampleDelay = 0
        labels = emptyList()
    }
}
