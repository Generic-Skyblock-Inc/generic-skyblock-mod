package dev.gsm.features.foraging

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.foraging.ForagingLogic.SweepTree
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.tags.BlockTags
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult

@GsmFeature
internal object TreeProgress : Feature(
    "tree_progress", "Tree Progress", "tree break progress, sweep overlay and details", Category.FORAGING,
    ForagingLogic.skyBlockIslands + setOf(SkyBlockIsland.HUB, SkyBlockIsland.THE_PARK), defaultEnabled = true,
) {
    private val treeFelledAlert = toggle("tree_felled_alert", "Tree Felled Alert")
    private val sweepOverlay = toggle("sweep_overlay", "Sweep Overlay", true)
    private val sweepOverlayColor = color("sweep_overlay_color", "Sweep Overlay Color", 0xFFFF9600.toInt())
    private val sweepDetails = toggle("sweep_details", "Sweep Details", true)
    private val hideSweepChat = toggle("hide_sweep_chat", "Hide Sweep Details Chat")
    private val sweepDetailsHud = hud("sweep_details_hud", "Sweep Details", HudBounds(x = 8f, y = 8f), listOf(
        "Fig Tree", "Toughness: 3.5", "Sweep: 157.5 (210)", "Logs: 12", "Wrong style: -25%",
    ))
    private val treeProgress = toggle("tree_progress", "Tree Break Progress", true)
    private val treeProgressAxeOnly = toggle("tree_progress_axe_only", "Only Show Tree Progress with an Axe")
    private val muteTreeBreaking = toggle("mute_tree_breaking", "Mute Tree Breaking")
    private val treeProgressHud = hud(
        "tree_progress_hud", "Tree Break Progress", HudBounds(x = 0f, y = 24f, anchor = HudAnchor.CENTER), listOf("Fig Tree: 37%"),
    )

    private enum class SweepSite { GALATEA, TORRHUS_CANYON, HUB, THE_PARK }

    private data class SweepPreview(val target: BlockPos, val logs: List<BlockCoord>)

    private val sweepTracker = SweepDetailsTracker()
    private var sweepStat: Double? = null
    private var sweepStatWarned = false
    private var ticks = 0

    @Volatile
    private var island: ForagingIsland? = null

    @Volatile
    private var treeProgressValue: ForagingLogic.TreeProgress? = null

    @Volatile
    private var sweepPreview: SweepPreview? = null

    private val figLogs = setOf(Blocks.STRIPPED_SPRUCE_LOG, Blocks.STRIPPED_SPRUCE_WOOD)
    private val mangroveLogs = setOf(Blocks.MANGROVE_LOG, Blocks.MANGROVE_WOOD)
    private val helixBirchLogs = setOf(Blocks.STRIPPED_BIRCH_LOG, Blocks.STRIPPED_BIRCH_WOOD)
    private val helixMangroveLogs = setOf(Blocks.STRIPPED_MANGROVE_LOG, Blocks.STRIPPED_MANGROVE_WOOD)
    private val oakLogs = setOf(Blocks.OAK_LOG, Blocks.OAK_WOOD)

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<TabListUpdateEvent>(GsmMod.events) { sweepStat = ForagingLogic.sweepStat(it.lines) }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event.plain) }
        listen<ChatReceiveCheck>(GsmMod.events) { check ->
            if (hideSweepChat.value && sweepDetails.value && sweepTracker.isSweepLine(check.message.plain, nowMs())) check.hide()
        }
        listen<SoundPlayCheck>(GsmMod.events) { check ->
            if (muteTreeBreaking.value && ForagingLogic.isTreeBreakSound(check.sound.identifier.toString())) check.cancel()
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderSweepOverlay)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, sweepDetailsHud, ::sweepDetailsDisplay)
        HudManager.registerTextHud(this, treeProgressHud) {
            if (GsmMod.skyBlock.island !in ForagingLogic.skyBlockIslands) return@registerTextHud emptyList()
            treeProgressValue?.takeIf { treeProgress.value }?.let { listOf("${it.tree}: ${it.progress}") }.orEmpty()
        }
    }

    override fun onDisable() = clear()

    private fun clear() {
        sweepTracker.clear()
        sweepStat = null
        sweepStatWarned = false
        island = null
        treeProgressValue = null
        sweepPreview = null
        ticks = 0
    }

    private fun tick(client: Minecraft) {
        val current = ForagingLogic.island(GsmMod.skyBlock.island)
        island = current
        val level = client.level ?: return
        val player = client.player ?: return
        sweepPreview = if (sweepOverlay.value) findSweepPreview(client, level, current) else null
        if (current == null) {
            treeProgressValue = null
            return
        }
        ticks++
        if (ticks % TREE_SCAN_INTERVAL == 0) treeProgressValue = if (showTreeProgress(player)) scanTreeProgress(client) else null
    }

    private fun showTreeProgress(player: LocalPlayer): Boolean =
        treeProgress.value && (!treeProgressAxeOnly.value || ForagingLogic.isAxe(SkyBlockItemUtil.metadata(player.mainHandItem).id))

    private fun onChat(line: String) {
        if (treeFelledAlert.value && island != null) {
            ForagingLogic.felledTree(line)?.let { PopupManager.banner("Tree felled", "$it Tree", tag = "foraging_tree_felled") }
        }
        if (sweepDetails.value) sweepTracker.observe(line, nowMs())
    }

    private fun scanTreeProgress(client: Minecraft): ForagingLogic.TreeProgress? {
        val level = client.level ?: return null
        val player = client.player ?: return null
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(TREE_SCAN_RANGE)) { it.hasCustomName() }
            .map { ForagingLogic.TreeStand(it.x, it.y, it.z, it.customName?.string.orEmpty()) }
        return ForagingLogic.treeProgress(stands, player.name.string, player.x, player.y, player.z)
    }

    private fun findSweepPreview(client: Minecraft, level: ClientLevel, current: ForagingIsland?): SweepPreview? {
        val player = client.player ?: return null
        val site = when {
            current == ForagingIsland.GALATEA -> SweepSite.GALATEA
            current == ForagingIsland.TORRHUS_CANYON -> SweepSite.TORRHUS_CANYON
            GsmMod.skyBlock.island == SkyBlockIsland.HUB -> SweepSite.HUB
            GsmMod.skyBlock.island == SkyBlockIsland.THE_PARK -> SweepSite.THE_PARK
            else -> return null
        }
        if (SkyBlockItemUtil.metadata(player.mainHandItem).id !in ForagingLogic.sweepAxes) return null
        val target = targetedBlock(client) ?: return null
        val tree = sweepTree(level.getBlockState(target), site) ?: return null
        val sweep = sweepStat
        if (sweep == null) {
            if (!sweepStatWarned) {
                sweepStatWarned = true
                ClientFeedback.sendClientMessage("sweep overlay needs the sweep stat in your tab list (/tablist)")
            }
            return null
        }
        val limit = ForagingLogic.maxSweptLogs(sweep, tree)
        val logs = ForagingLogic.connectedLogs(
            BlockCoord(target.x, target.y, target.z), limit,
            isLog = { sweepTree(level.getBlockState(it.toBlockPos()), site) != null },
            sameTree = { a, b -> site != SweepSite.TORRHUS_CANYON || helixBirch(level, a) == helixBirch(level, b) },
        )
        return if (logs.isEmpty()) null else SweepPreview(target, logs)
    }

    private fun targetedBlock(client: Minecraft): BlockPos? {
        val hit = client.hitResult as? BlockHitResult ?: return null
        return hit.blockPos.takeIf { hit.type == HitResult.Type.BLOCK }
    }

    private fun renderSweepOverlay(event: WorldRenderEvent) {
        if (!sweepOverlay.value) return
        val client = Minecraft.getInstance()
        if (client.level == null) return
        val preview = sweepPreview ?: return
        if (targetedBlock(client) != preview.target) return
        val color = sweepOverlayColor.value
        WorldRenderUtil.drawGizmos(event.context) {
            for (log in preview.logs) {
                WorldRenderUtil.emitBlockBox(this, log.x, log.y, log.z, ColorUtil.withAlpha(color, 0xFF), ColorUtil.withAlpha(color, 0x40))
            }
        }
    }

    private fun sweepTree(state: BlockState, site: SweepSite): SweepTree? {
        val block = state.block
        return when (site) {
            SweepSite.GALATEA -> when (block) {
                in figLogs -> SweepTree.FIG
                in mangroveLogs -> SweepTree.MANGROVE
                else -> null
            }
            SweepSite.TORRHUS_CANYON -> if (block in helixBirchLogs || block in helixMangroveLogs) SweepTree.HELIX else null
            SweepSite.HUB -> if (block in oakLogs) SweepTree.BASIC else null
            SweepSite.THE_PARK -> if (state.`is`(BlockTags.LOGS)) SweepTree.BASIC else null
        }
    }

    private fun helixBirch(level: ClientLevel, coord: BlockCoord): Boolean =
        level.getBlockState(coord.toBlockPos()).block in helixBirchLogs

    private fun sweepDetailsDisplay(preview: Boolean): HudContent? {
        if (preview) return HudText.lines(sweepDetailsHud.previewLines, "Sweep Details")
        if (!sweepDetails.value) return null
        val details = sweepTracker.visible(nowMs()) ?: return null
        return HudContent(buildList {
            add(HudText.title("Sweep Details"))
            details.tree?.let { addAll(HudText.value("Tree", it, HudText.VALUE).lines) }
            details.toughness?.let { addAll(HudText.value("Toughness", it, HudText.VALUE).lines) }
            val sweep = if (details.effectiveSweep < details.maxSweep) {
                "${formatSweep(details.effectiveSweep)} (${formatSweep(details.maxSweep)})"
            } else formatSweep(details.maxSweep)
            val sweepColor = if (details.effectiveSweep < details.maxSweep) HudText.BAD else HudText.GOOD
            addAll(HudText.value("Sweep", sweep, sweepColor).lines)
            details.logs?.let { addAll(HudText.value("Logs", it, HudText.VALUE).lines) }
            details.throwPenalty?.let { addAll(HudText.value("Axe throw", "$it%", HudText.BAD).lines) }
            details.stylePenalty?.let { addAll(HudText.value("Wrong style", "$it%", HudText.BAD).lines) }
            details.correctStyle?.let { addAll(HudText.value("Use", it, HudText.WARN).lines) }
        })
    }

    private fun formatSweep(value: Double): String = if (value % 1.0 == 0.0) value.toInt().toString() else "%.1f".format(java.util.Locale.ROOT, value)

    private const val TREE_SCAN_INTERVAL = 4
    private const val TREE_SCAN_RANGE = 24.0
}
