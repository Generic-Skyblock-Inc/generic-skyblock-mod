package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.crimson.KuudraTracker.Phase
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.gizmos.GizmoPrimitives
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.entity.monster.cubemob.MagmaCube
import net.minecraft.world.item.DyeColor
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.roundToInt

@GsmFeature
internal object KuudraHelpers : Feature(
    "kuudra_helpers", "Kuudra Helpers", "pearl lineups, safe spots, hitbox and fight alerts", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.KUUDRA), defaultEnabled = true,
) {
    private const val KUUDRA_SIZE = 30
    private const val KUUDRA_SCAN_RANGE = 200.0
    private const val KUUDRA_SCAN_INTERVAL = 10
    private const val DANGER_SCAN_INTERVAL = 5
    private const val DANGER_DEPTH = 5
    private const val LOW_HEALTH_REARM_PERCENT = 5.0
    private const val SPOT_LABEL_RANGE_SQ = 48.0 * 48.0
    private const val AIM_MARKER_SIZE = 0.12

    private val pearlWaypoints = group("Pearls") { toggle("pearl_waypoints", "Pearl Lineups", true) }
    private val hideFarPearls = group("Pearls") {
        toggle("hide_far_pearls", "Only Closest Lineup", true).describedAs("only shows targets for the pre spot youre nearest to")
    }
    private val dynamicPearls = group("Pearls") {
        toggle("dynamic_pearls", "Dynamic Pearl Aim", false).describedAs("aim markers that land on the drop off")
    }
    private val cratePriority = group("Pearls") {
        toggle("crate_priority", "Crate Priority", true).describedAs("tells you which crate to grab when someone has no pre")
    }
    private val safeSpots = group("Waypoints") { toggle("safe_spots", "Safe and Pearl Spots", false) }
    private val kuudraHighlight = group("Highlight") { toggle("kuudra_highlight", "Kuudra Hitbox", true) }
    private val kuudraColor = group("Highlight") { color("kuudra_color", "Kuudra Color", 0xFFF7510F.toInt()) }
    private val arrowPoisonWarning = group("Alerts") {
        toggle("arrow_poison_warning", "Arrow Poison Warning", true).describedAs("checks for toxic arrow poison at run start and before dps")
    }
    private val arrowPoisonMinimum = group("Alerts") { slider("arrow_poison_minimum", "Low Arrow Poison Below", 32.0, 1.0..256.0) }
    private val dangerWarning = group("Alerts") {
        toggle("danger_warning", "Danger Warning", true).describedAs("warns when standing over a tentacle slam")
    }
    private val lowHealthWarning = group("Alerts") { toggle("low_health_warning", "Low Health Warning", true) }
    private val lowHealthPercent = group("Alerts") { slider("low_health_percent", "Low Health Below %", 30.0, 5.0..90.0) }

    private val tracker = KuudraTracker()
    private val terracottaColors: Map<Block, DyeColor> = DyeColor.entries.associateBy { Blocks.DYED_TERRACOTTA.pick(it) }
    private var missing: PearlLineup? = null
    private var preSpot: PreSpot? = null
    private var kuudraScanDelay = 0
    private var dangerScanDelay = 0
    private var dangerShown = false
    private var lowHealthArmed = true

    @Volatile
    private var kuudra: MagmaCube? = null

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        tracker.reset()
        missing = null
        preSpot = null
        kuudra = null
        kuudraScanDelay = 0
        dangerScanDelay = 0
        dangerShown = false
        lowHealthArmed = true
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        PearlLineup.missingFromPartyChat(event.plain)?.let { lineup ->
            missing = lineup
            announceCrate(lineup)
        }
        val player = Minecraft.getInstance().player?.gameProfile?.name
        val update = tracker.onChat(event.plain, nowMs(), player, KuudraTiers.fromArea(GsmMod.skyBlock.area)) ?: return
        when (update.entered) {
            Phase.SUPPLIES -> {
                missing = null
                preSpot = null
                checkArrowPoison()
            }
            Phase.CANNONS, Phase.EATEN -> checkArrowPoison()
            else -> Unit
        }
    }

    private fun announceCrate(missingPile: PearlLineup) {
        if (!cratePriority.value || tracker.phase != Phase.SUPPLIES) return
        val pre = preSpot ?: return
        showCratePriority(pre, missingPile)
    }

    internal fun showCratePriority(pre: PreSpot, missingPile: PearlLineup) {
        PopupManager.banner(CratePriority.advice(pre, missingPile), "no ${missingPile.label.lowercase()}", HudText.WARN,
            sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "kuudra_crate_priority")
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
        val client = event.client
        val level = client.level ?: return
        val player = client.player ?: return
        if (preSpot == null && tracker.phase == Phase.SUPPLIES) {
            preSpot = PreSpot.at(player.x, player.y, player.z)
            if (preSpot != null) missing?.let(::announceCrate)
        }
        if (kuudraScanDelay-- <= 0) {
            kuudraScanDelay = KUUDRA_SCAN_INTERVAL - 1
            kuudra = if (kuudraHighlight.value) {
                val area = AABB.ofSize(player.position(), 2 * KUUDRA_SCAN_RANGE, 2 * KUUDRA_SCAN_RANGE, 2 * KUUDRA_SCAN_RANGE)
                level.getEntitiesOfClass(MagmaCube::class.java, area) { it.isAlive && it.size == KUUDRA_SIZE }
                    .minByOrNull { it.distanceToSqr(player) }
            } else null
        }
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

    private fun render(event: WorldRenderEvent) {
        val player = Minecraft.getInstance().player ?: return
        val camera = WorldRenderUtil.cameraPos(event.context)
        val showPearls = pearlWaypoints.value && tracker.phase == Phase.SUPPLIES
        val showSpots = safeSpots.value && tracker.phase != Phase.NONE && tracker.phase != Phase.COMPLETE
        val boss = kuudra?.takeIf { kuudraHighlight.value && it.isAlive }
        if (!showPearls && !showSpots && boss == null) return
        val eye = player.getEyePosition(event.tickDelta)
        val lineups = if (showPearls) PearlLineup.visible(player.blockPosition(), missing, hideFarPearls.value) else emptyList()
        WorldRenderUtil.drawGizmos(event.context) {
            for (visible in lineups) renderLineup(this, camera, eye, visible)
            if (showSpots) {
                for (spot in KuudraSpots.all) {
                    val pos = spot.position
                    WorldRenderUtil.emitBlockBox(this, pos.x, pos.y, pos.z, spot.kind.color, ColorUtil.withAlpha(spot.kind.color, 0x30))
                    WorldRenderUtil.emitDistanceText(this, camera, pos.x + 0.5, pos.y + 1.5, pos.z + 0.5, spot.kind.label,
                        spot.kind.color, maxDistanceSq = SPOT_LABEL_RANGE_SQ)
                }
            }
            if (boss != null) {
                val color = ARGB.opaque(kuudraColor.value)
                WorldRenderUtil.emitBox(this, boss.interpolatedBox(event.tickDelta), color, ColorUtil.withAlpha(color, 0x1C), lineWidth = 3f)
            }
        }
    }

    private fun renderLineup(primitives: GizmoPrimitives, camera: Vec3, eye: Vec3, visible: VisibleLineup) {
        val color = visible.lineup.color
        for (start in visible.lineup.starts) {
            WorldRenderUtil.emitBlockBox(primitives, start.x, start.y, start.z, color)
            WorldRenderUtil.emitDistanceText(primitives, camera, start.x + 0.5, start.y + 1.5, start.z + 0.5,
                visible.lineup.label, color, maxDistanceSq = SPOT_LABEL_RANGE_SQ)
        }
        for (target in visible.targets) {
            WorldRenderUtil.emitBlockBox(primitives, target.x, target.y, target.z, color, ColorUtil.withAlpha(color, 0x60))
        }
        if (!dynamicPearls.value) return
        val pile = visible.dropOff ?: return
        val dropOff = PearlAim.dropOffTarget(pile)
        WorldRenderUtil.emitBox(primitives, AABB.ofSize(dropOff.add(0.0, 0.5, 0.0), 1.0, 1.0, 1.0), color)
        for (aim in PearlAim.solve(eye, dropOff)) {
            WorldRenderUtil.emitBox(primitives, AABB.ofSize(aim.marker, AIM_MARKER_SIZE, AIM_MARKER_SIZE, AIM_MARKER_SIZE), color, color)
        }
    }
}
