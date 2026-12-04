package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.dungeons.DungeonUtilityLogic.RagnarockTracker.Phase
import dev.gsm.features.dungeons.run.BreakerCharges
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import net.minecraft.client.player.LocalPlayer

@GsmFeature
internal object DungeonItemCooldowns : Feature(
    "dungeon_item_cooldowns", "Dungeon Item Cooldowns", "cooldown hud for dungeon items",
    Category.DUNGEONS, islands = emptySet(), defaultEnabled = true,
) {
    private val breakerCharges = toggle("breaker_charges", "Dungeonbreaker Charges", true)
    private val cooldownHud = hud("utility_hud", "Item Cooldowns", HudBounds(x = -8f, y = 140f, anchor = HudAnchor.TOP_RIGHT))

    private const val BREAKER_SCAN_INTERVAL = 10L

    private val hudPreview = HudContent(listOf(
        timerLine("Ragnarock", "Casting", 47, HudText.WARN),
        timerLine("Gyro", null, 365, HudText.WARN),
        timerLine("Tac", null, 42, HudText.WARN),
        breakerLine(BreakerCharges(14, 20)),
    ))
    private var currentHud: HudContent? = null
    private var tick = 0L
    private var breaker: BreakerCharges? = null
    private var holdingBreaker = false

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        HudManager.registerCustomHud(this, cooldownHud) { preview ->
            if (preview) hudPreview else currentHud?.takeIf { GsmMod.skyBlock.inSkyBlock }
        }
    }

    override fun onDisable() = clear()

    private fun onTick(event: ClientTickEvent) {
        val player = event.client.player
        if (!GsmMod.skyBlock.inSkyBlock || player == null || event.client.level == null) {
            clear()
            return
        }
        tick++
        if (GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS && breakerCharges.value) updateBreaker(player) else breaker = null
        currentHud = content()
    }

    private fun updateBreaker(player: LocalPlayer) {
        holdingBreaker = DungeonItemUse.heldId(player) == BreakerCharges.ITEM_ID
        if (tick % BREAKER_SCAN_INTERVAL != 0L) return
        breaker = (0 until player.inventory.containerSize).asSequence()
            .map(player.inventory::getItem)
            .map(SkyBlockItemUtil::metadata)
            .firstOrNull { it.id == BreakerCharges.ITEM_ID }
            ?.let { BreakerCharges.parse(it.lore) }
    }

    private fun content(): HudContent? {
        val rows = buildList {
            Ragnarock.hudTimer()?.let { timer ->
                add(when (timer.phase) {
                    Phase.CAST -> timerLine("Ragnarock", "Casting", timer.remainingTicks, HudText.WARN)
                    Phase.BUFF -> timerLine("Ragnarock", "Strength", timer.remainingTicks, HudText.GOOD)
                })
            }
            GyrokineticWand.hudCooldownTicks()?.let { add(timerLine("Gyro", null, it, HudText.WARN)) }
            TacticalInsertion.hudRemainingTicks()?.let { add(timerLine("Tac", null, it, HudText.WARN)) }
            breaker?.takeIf { !it.full || holdingBreaker }?.let { add(breakerLine(it)) }
        }
        return if (rows.isEmpty()) null else HudContent(rows)
    }

    private fun timerLine(label: String, phase: String?, ticks: Long, tint: Int): HudLine {
        val tenths = (ticks + 1) / 2
        val duration = "${tenths / 10}.${tenths % 10}s"
        val timer = if (phase == null) duration else "$phase $duration"
        return HudLine(listOf(HudSpan("$label: ", HudText.LABEL), HudSpan(timer, tint)))
    }

    private fun breakerLine(charges: BreakerCharges): HudLine {
        val spans = mutableListOf(
            HudSpan("breaker: ", HudText.LABEL),
            HudSpan("${charges.current}/${charges.max}", if (charges.full) HudText.GOOD else HudText.WARN),
        )
        if (!charges.full) spans += HudSpan(" full in ${charges.secondsToFull}s", HudText.MUTED)
        return HudLine(spans)
    }

    private fun clear() {
        currentHud = null
        tick = 0
        breaker = null
        holdingBreaker = false
    }
}
