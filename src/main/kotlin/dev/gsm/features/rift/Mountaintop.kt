package dev.gsm.features.rift

import dev.gsm.GsmMod
import dev.gsm.core.event.BlockInteractEvent
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatSecondsTenths
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.level.block.Blocks

@GsmFeature
internal object Mountaintop : Feature(
    "mountaintop", "Mountaintop", "sun gecko fight and timite evolve timer", Category.RIFT,
    setOf(SkyBlockIsland.RIFT), defaultEnabled = true,
) {
    private val sunGecko = toggle("sun_gecko", "Sun Gecko Helper", true)
    private val timite = toggle("timite_timer", "Timite Evolve Timer", true)

    private val gecko = SunGeckoFight()
    private val timiteTimer = TimiteTimer()
    private var hasComboMania = false
    private var inTimeChamber = false
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ScoreboardUpdateEvent>(GsmMod.events) { event -> if (inTimeChamber) gecko.onScoreboard(event.lines) }
        listen<BlockInteractEvent>(GsmMod.events, handler = ::onBlockUse)
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearWorld() }
    }

    override fun onEnable() {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island != SkyBlockIsland.RIFT) return
        inTimeChamber = sunGecko.value && GsmMod.skyBlock.area?.trim() == SunGeckoFight.AREA
        if (inTimeChamber) gecko.onScoreboard(GsmMod.skyBlock.scoreboardLines)
    }

    override fun onDisable() = clearWorld()

    internal fun timiteLines(now: Long): List<HudLine> {
        if (!enabled || !timite.value) return emptyList()
        val remaining = timiteTimer.remainingMs(now) ?: return emptyList()
        return listOf(timiteLine(remaining))
    }

    internal fun timiteLine(remainingMs: Long): HudLine = HudText.line("Timite", formatSecondsTenths(remainingMs), HudText.AQUA)

    internal fun sunGeckoLines(now: Long): List<HudLine> =
        if (enabled && sunGecko.value && inTimeChamber) gecko.lines(now, hasComboMania) else emptyList()

    private fun clearWorld() {
        timiteTimer.reset()
        gecko.reset()
        hasComboMania = false
        inTimeChamber = false
        ticks = 0
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) {
            if (inTimeChamber && sunGecko.value) gecko.onActionbar(event.plain, nowMs())
            return
        }
        if (inTimeChamber) gecko.onChat(event.plain)
    }

    private fun onBlockUse(event: BlockInteractEvent) {
        if (!timite.value || SkyBlockItemUtil.metadata(event.player.getItemInHand(event.hand)).id != TIME_GUN) return
        val pos = event.hit.blockPos
        val state = event.player.level().getBlockState(pos)
        if (!state.`is`(Blocks.STAINED_GLASS_PANE.blue()) && !state.`is`(Blocks.STAINED_GLASS_PANE.lightBlue())) return
        timiteTimer.onShot(Position(pos.x, pos.y, pos.z), nowMs())
    }

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        if (ticks++ % SCAN_INTERVAL != 0) return
        updateSunGecko(level, player)
    }

    private fun updateSunGecko(level: ClientLevel, player: LocalPlayer) {
        val inChamber = sunGecko.value && GsmMod.skyBlock.area?.trim() == SunGeckoFight.AREA
        if (inChamber != inTimeChamber) gecko.reset()
        inTimeChamber = inChamber
        if (!inChamber) return
        hasComboMania = hasItem(player, SunGeckoFight.COMBO_MANIA_TALISMAN)
        level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(ENTITY_RANGE)) { stand ->
            stand.isAlive && stand.hasCustomName() && player.hasLineOfSight(stand)
        }.mapNotNull { stand -> stand.customName?.string?.let(SunGeckoFight::bossHealth)?.let { stand to it } }
            .minByOrNull { (stand, _) -> stand.distanceToSqr(player) }
            ?.let { (_, health) -> gecko.onBossHealth(health) }
    }

    private fun hasItem(player: LocalPlayer, id: String): Boolean =
        (0 until player.inventory.containerSize).any { SkyBlockItemUtil.metadata(player.inventory.getItem(it)).id == id }

    private const val TIME_GUN = "TIME_GUN"
    private const val SCAN_INTERVAL = 4
    private const val ENTITY_RANGE = 32.0
}
