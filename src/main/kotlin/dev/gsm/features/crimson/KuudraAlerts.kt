package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.crimson.KuudraTracker.Phase
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.item.DyeColor
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import kotlin.math.roundToInt

@GsmFeature
internal object KuudraAlerts : Feature(
    "kuudra_alerts", "Kuudra Alerts", "arrow poison, slam and low health warnings", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.KUUDRA), defaultEnabled = true,
) {
    private const val DANGER_SCAN_INTERVAL = 5
    private const val DANGER_DEPTH = 5
    private const val LOW_HEALTH_REARM_PERCENT = 5.0

    private val arrowPoisonWarning = toggle("arrow_poison_warning", "Arrow Poison Warning", true)
        .describedAs("checks for toxic arrow poison at run start and before dps")
    private val arrowPoisonMinimum = slider("arrow_poison_minimum", "Low Arrow Poison Below", 32.0, 1.0..256.0)
    private val dangerWarning = toggle("danger_warning", "Danger Warning", true).describedAs("warns when standing over a tentacle slam")
    private val lowHealthWarning = toggle("low_health_warning", "Low Health Warning", true)
    private val lowHealthPercent = slider("low_health_percent", "Low Health Below %", 30.0, 5.0..90.0)

    private val tracker = KuudraTracker()
    private val terracottaColors: Map<Block, DyeColor> = DyeColor.entries.associateBy { Blocks.DYED_TERRACOTTA.pick(it) }
    private var dangerScanDelay = 0
    private var dangerShown = false
    private var lowHealthArmed = true

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        tracker.reset()
        dangerScanDelay = 0
        dangerShown = false
        lowHealthArmed = true
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        val player = Minecraft.getInstance().player?.gameProfile?.name
        val update = tracker.onChat(event.plain, nowMs(), player, KuudraTiers.fromArea(GsmMod.skyBlock.area)) ?: return
        when (update.entered) {
            Phase.SUPPLIES, Phase.CANNONS, Phase.EATEN -> checkArrowPoison()
            else -> Unit
        }
    }

    private fun checkArrowPoison() {
        if (!arrowPoisonWarning.value) return
        val player = Minecraft.getInstance().player ?: return
        val count = player.inventory.nonEquipmentItems.sumOf { stack ->
            if (!stack.isEmpty && SkyBlockItemUtil.metadata(stack).id == KuudraWarnings.TOXIC_ARROW_POISON) stack.count else 0
        }
        showArrowPoison(KuudraWarnings.arrowPoison(count, arrowPoisonMinimum.value.roundToInt()), count)
    }

    internal fun showArrowPoison(status: ArrowPoisonStatus, count: Int) {
        val (title, subtitle, color) = when (status) {
            ArrowPoisonStatus.NONE -> Triple("No Arrow Poison!", "$count Toxic Arrow Poison", HudText.BAD)
            ArrowPoisonStatus.LOW -> Triple("Low on Arrow Poison!", "$count Toxic Arrow Poison", HudText.WARN)
            ArrowPoisonStatus.ENOUGH -> return
        }
        PopupManager.banner(title, subtitle, color, sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "kuudra_arrow_poison")
    }

    private fun onTick(event: ClientTickEvent) {
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        if (dangerScanDelay-- <= 0) {
            dangerScanDelay = DANGER_SCAN_INTERVAL - 1
            val color = if (dangerWarning.value && tracker.phase != Phase.NONE) dangerBelow(player.blockPosition()) { level.getBlockState(it).block } else null
            if (color != null && !dangerShown) {
                PopupManager.banner("DANGER!", "Move off the slam", HudText.BAD,
                    durationMs = 1_500L, sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "kuudra_danger")
            }
            dangerShown = color != null
        }
        updateLowHealth()
    }

    private fun dangerBelow(feet: BlockPos, blockAt: (BlockPos) -> Block): DyeColor? {
        for (depth in 1..DANGER_DEPTH) {
            val color = terracottaColors[blockAt(feet.below(depth))] ?: continue
            if (KuudraWarnings.isDangerColor(color)) return color
        }
        return null
    }

    private fun updateLowHealth() {
        if (!lowHealthWarning.value || tracker.phase == Phase.NONE || tracker.phase == Phase.COMPLETE) {
            lowHealthArmed = true
            return
        }
        val state = GsmMod.skyBlock
        val threshold = lowHealthPercent.value
        if (KuudraWarnings.isLowHealth(state.health, state.maxHealth, threshold)) {
            if (lowHealthArmed) {
                PopupManager.banner("Low health", "${state.health}/${state.maxHealth}", HudText.BAD,
                    durationMs = 2_000L, sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "kuudra_low_health")
            }
            lowHealthArmed = false
        } else if (!KuudraWarnings.isLowHealth(state.health, state.maxHealth, threshold + LOW_HEALTH_REARM_PERCENT)) {
            lowHealthArmed = true
        }
    }
}
