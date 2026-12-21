package dev.gsm.features.combat

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.decoration.ArmorStand
import org.slf4j.LoggerFactory
import java.io.IOException

@GsmFeature
internal object EndDragonFight : Feature(
    "dragon_fight", "Dragon Fight", "dragon health, damage, weight and loot profit", Category.COMBAT,
    setOf(SkyBlockIsland.THE_END), defaultEnabled = true,
) {
    private val dragonInfo = toggle("dragon_info", "Dragon Fight Info", true).describedAs("health, your damage, place and weight")
    private val dragonProfit = toggle("dragon_profit", "Dragon Profit Tracker", true)
    private val dragonWeightChat = toggle("dragon_weight_chat", "Weight in Chat", true)
    private val superiorAlert = toggle("superior_alert", "Superior Dragon Alert", true)
    private val display = hud(
        "dragon_hud", "Dragon Fight", HudBounds(x = 8f, y = 76f),
        listOf("Old Dragon: 4,824,217 hp", "Damage: 1.2M, #2", "Weight: ~412", "Dragons: 14, +38.2M", "Since rare drop: 6"),
        onToggle = { on ->
            dragonInfo.value = on
            dragonProfit.value = on
        },
    ) { dragonInfo.value || dragonProfit.value }

    private enum class StatsState { UNLOADED, LOADED, UNAVAILABLE }

    private val logger = LoggerFactory.getLogger("GSM Dragons")
    private val dragonFight = DragonFight()
    private val dragonStore by lazy { DragonStatsStore(GsmPaths.default.run { resolveFile(dragonsFile) }) }
    private var dragonStats = DragonStats()
    private var dragonStatsState = StatsState.UNLOADED
    private var pendingDragon: DragonFight.PendingResult? = null
    private var pendingDragonUntil = 0L

    init {
        action("reset_dragons", "Reset Dragon Tracker") { resetDragonStats() }
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event.plain) }
        listen<ScoreboardUpdateEvent>(GsmMod.events) { dragonFight.onScoreboard(it.lines) }
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            dragonFight.onTab(event.lines, Minecraft.getInstance().player?.gameProfile?.name)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearWorld() }
        HudManager.registerLineHud(this, display, preview = ::previewLines, lines = ::hudLines)
    }

    override fun onEnable() {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island != SkyBlockIsland.THE_END) return
        dragonFight.onScoreboard(GsmMod.skyBlock.scoreboardLines)
        dragonFight.onTab(GsmMod.skyBlock.tabLines, Minecraft.getInstance().player?.gameProfile?.name)
    }

    override fun onDisable() {
        clearWorld()
    }

    private fun clearWorld() {
        pendingDragon?.let { finishDragon(it, null) }
        dragonFight.reset()
    }

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        val pending = pendingDragon ?: return
        val unique = findDragonLoot(level, player)
        if (unique != null || nowMs() > pendingDragonUntil) finishDragon(pending, unique)
    }

    private fun onChat(message: String) {
        if (superiorAlert.value && (DragonChat.parse(message) as? DragonChat.Event.Spawned)?.type == DragonType.SUPERIOR) {
            PopupManager.banner("Superior Dragon", "spawned", accentColor = SUPERIOR_COLOR, sound = SoundEvents.NOTE_BLOCK_PLING.value(),
                tag = "end_superior")
        }
        dragonFight.onChat(message)?.let(::onDragonDown)
    }

    private fun onDragonDown(pending: DragonFight.PendingResult) {
        if (dragonWeightChat.value) ClientFeedback.sendClientMessage("your weight: ${pending.weight.toInt()}")
        if (!pending.damaged || !dragonProfit.value) return
        pendingDragon = pending
        pendingDragonUntil = nowMs() + DRAGON_LOOT_WAIT_MS
    }

    private fun findDragonLoot(level: ClientLevel, player: LocalPlayer): DragonLoot.Unique? =
        level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(DRAGON_LOOT_RANGE)) { it.isAlive && it.hasCustomName() }
            .firstNotNullOfOrNull { stand ->
                DragonLoot.unique(stand.customName?.string.orEmpty())?.takeIf { canSeeBlock(level, player, stand.blockPosition()) }
            }

    private fun finishDragon(pending: DragonFight.PendingResult, unique: DragonLoot.Unique?) {
        pendingDragon = null
        val result = pending.finish(unique)
        ensureDragonStatsLoaded()
        if (dragonStatsState != StatsState.LOADED) return
        dragonStats = dragonStats.record(result)
        saveDragonStats()
    }

    private fun ensureDragonStatsLoaded() {
        if (dragonStatsState != StatsState.UNLOADED) return
        dragonStatsState = try {
            dragonStats = dragonStore.load()
            StatsState.LOADED
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read dragon stats", error)
            StatsState.UNAVAILABLE
        }
    }

    private fun resetDragonStats() {
        ensureDragonStatsLoaded()
        if (dragonStatsState != StatsState.LOADED) return
        dragonStats = DragonStats()
        saveDragonStats()
    }

    private fun saveDragonStats() {
        try {
            dragonStore.save(dragonStats)
        } catch (error: IOException) {
            logger.warn("Could not save dragon stats", error)
        }
    }

    private fun hudLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island != SkyBlockIsland.THE_END) return emptyList()
        return buildList {
            if (dragonInfo.value && dragonFight.active) {
                add(dragonLine(dragonFight.type, dragonFight.health))
                add(damageLine(dragonFight.ownDamage, dragonFight.place))
                add(weightLine(dragonFight.liveWeight().toInt()))
            }
            if (dragonProfit.value) {
                ensureDragonStatsLoaded()
                if (dragonStatsState == StatsState.LOADED && dragonStats.totalKills > 0) {
                    val prices = GsmMod.prices.currentSnapshot()
                    val profit = dragonStats.profit(prices::unitPrice) { id ->
                        prices.bazaar[id]?.buyPrice?.takeIf { it.isFinite() && it > 0 } ?: prices.unitPrice(id)
                    }
                    add(dragonsLine(dragonStats.totalKills, profit))
                    add(HudText.line("Since rare drop", dragonStats.sinceUnique.toString(), HudText.AQUA))
                }
            }
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        dragonLine(DragonType.OLD, 4_824_217),
        damageLine(1_200_000.0, 2),
        weightLine(412),
        dragonsLine(14, 38_200_000.0),
        HudText.line("Since rare drop", "6", HudText.AQUA),
    )

    private fun dragonLine(type: DragonType?, health: Long?): HudLine {
        val name = "${type?.label ?: "Dragon"} Dragon"
        val nameColor = if (type == DragonType.SUPERIOR) SUPERIOR_COLOR else HudText.LABEL
        if (health == null) return HudText.text(name, nameColor)
        return HudLine(listOf(HudSpan("$name: ", nameColor), HudSpan("${formatInteger(health)} hp", HudText.RED)))
    }

    private fun damageLine(damage: Double, place: Int?): HudLine {
        val line = HudText.line("Damage", formatCoins(damage))
        if (place == null) return line
        val color = when {
            place == 1 -> HudText.GOOD
            place <= TOP_PLACES -> HudText.WARN
            else -> HudText.MUTED
        }
        return HudLine(line.spans + HudSpan(", #$place", color))
    }

    private fun weightLine(weight: Int): HudLine = HudText.line("Weight", "~$weight", HudText.AQUA)

    private fun dragonsLine(kills: Int, profit: Double): HudLine = HudLine(HudText.line("Dragons", kills.toString()).spans +
        HudSpan(", ${if (profit > 0) "+" else ""}${formatCoins(profit)}", if (profit < 0) HudText.BAD else HudText.COINS))

    private const val SUPERIOR_COLOR = 0xFFFFD700.toInt()
    private const val TOP_PLACES = 3
    private const val DRAGON_LOOT_WAIT_MS = 8_000L
    private const val DRAGON_LOOT_RANGE = 32.0
}
