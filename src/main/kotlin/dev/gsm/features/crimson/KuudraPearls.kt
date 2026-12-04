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
import dev.gsm.features.crimson.KuudraTracker.Phase
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.gizmos.GizmoPrimitives
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

@GsmFeature
internal object KuudraPearls : Feature(
    "kuudra_pearls", "Kuudra Pearls", "pearl lineups, crate priority and safe spots", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.KUUDRA), defaultEnabled = true,
) {
    private const val SPOT_LABEL_RANGE_SQ = 48.0 * 48.0
    private const val AIM_MARKER_SIZE = 0.12

    private val pearlWaypoints = toggle("pearl_waypoints", "Pearl Lineups", true)
    private val hideFarPearls =
        toggle("hide_far_pearls", "Only Closest Lineup", true).describedAs("only shows targets for the pre spot youre nearest to")
    private val dynamicPearls = toggle("dynamic_pearls", "Dynamic Pearl Aim", false).describedAs("aim markers that land on the drop off")
    private val cratePriority =
        toggle("crate_priority", "Crate Priority", true).describedAs("tells you which crate to grab when someone has no pre")
    private val safeSpots = toggle("safe_spots", "Safe and Pearl Spots", false)

    private val tracker = KuudraTracker()
    private var missing: PearlLineup? = null
    private var preSpot: PreSpot? = null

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
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        PearlLineup.missingFromPartyChat(event.plain)?.let { lineup ->
            missing = lineup
            announceCrate(lineup)
        }
        val player = Minecraft.getInstance().player?.gameProfile?.name
        val update = tracker.onChat(event.plain, nowMs(), player, KuudraTiers.fromArea(GsmMod.skyBlock.area)) ?: return
        if (update.entered == Phase.SUPPLIES) {
            missing = null
            preSpot = null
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

    private fun onTick(event: ClientTickEvent) {
        if (event.client.level == null) return
        val player = event.client.player ?: return
        if (preSpot != null || tracker.phase != Phase.SUPPLIES) return
        preSpot = PreSpot.at(player.x, player.y, player.z)
        if (preSpot != null) missing?.let(::announceCrate)
    }

    private fun render(event: WorldRenderEvent) {
        val player = Minecraft.getInstance().player ?: return
        val showPearls = pearlWaypoints.value && tracker.phase == Phase.SUPPLIES
        val showSpots = safeSpots.value && tracker.phase != Phase.NONE && tracker.phase != Phase.COMPLETE
        if (!showPearls && !showSpots) return
        val camera = WorldRenderUtil.cameraPos(event.context)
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
