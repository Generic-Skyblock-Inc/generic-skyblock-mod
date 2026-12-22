package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.mining.CommissionWaypointsLogic.MobInfo
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ColorUtil
import dev.gsm.util.WaypointMarks
import dev.gsm.util.WaypointMarks.Mark
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.interpolatedBox
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.util.ARGB
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.LivingEntity

@GsmFeature
internal object Commissions : Feature(
    "commission_waypoints", "Commissions", "commission hud and waypoints", Category.MINING, glaciteIslands, defaultEnabled = true,
) {
    private val showHud = group(HUD) { toggle("show_commissions", "Show Commissions", true) }
    private val hideDoneInHud = group(HUD) { toggle("hide_done_commissions", "Hide Done Commissions", visibleWhen = { showHud.value }) }
    private val hud = group(HUD) {
        hud("commissions", "Commissions", HudBounds(x = -8f, y = 8f, anchor = HudAnchor.TOP_RIGHT),
            listOf("Titanium Miner: 62%", "Glacite Walker Slayer: DONE"), toggle = showHud)
    }
    private val dwarven = group(SHOW) { toggle("dwarven", "Dwarven Mines", true) }
    private val glacite = group(SHOW) { toggle("glacite", "Glacite Tunnels", true) }
    private val emissaries = group(SHOW) {
        toggle("emissaries", "Emissaries After Completing a Commission", true, visibleWhen = { dwarven.value })
    }
    private val hideEmissariesWithPigeon = group(SHOW) {
        toggle("hide_emissaries_with_pigeon", "Hide Emissaries with Royal Pigeon", true, visibleWhen = { dwarven.value && emissaries.value })
    }
    private val baseCamp = group(SHOW) { toggle("base_camp", "Base Camp", true, visibleWhen = { glacite.value }) }
    private val beacon = group(LOOK) { toggle("beacon", "Beacon Line", true, visibleWhen = { dwarven.value || glacite.value }) }
    private val highlightMobs = group(MOBS) {
        toggle("highlight_mobs", "Highlight Commission Mobs")
    }
    private val mobColor = group(MOBS) { color("mob_color", "Mob Color", 0xFFFFFF55.toInt(), visibleWhen = { highlightMobs.value }) }
    private val highlightDone = group(MENU) { toggle("highlight_done", "Highlight Done Commissions", true) }
    private val highlightProgress = group(MENU) { toggle("highlight_progress", "Highlight In-Progress Commissions", true) }

    @Volatile
    private var marks = emptyList<Mark>()

    @Volatile
    private var mobs = emptyList<LivingEntity>()
    private var hasPigeon = false
    private var ticks = 0
    private val waypointIslands = setOf(SkyBlockIsland.DWARVEN_MINES, SkyBlockIsland.GLACITE_TUNNELS, SkyBlockIsland.CRYSTAL_HOLLOWS)

    init {
        GsmMod.events.subscribe<ClientTickEvent>(islandScope = waypointIslands, enabledCheck = { enabled }) { tick(it.client) }
        GsmMod.events.subscribe<WorldRenderEvent>(islandScope = waypointIslands, enabledCheck = { enabled }) { event ->
            WaypointMarks.render(event, marks, WaypointMarks.Style.LABEL, beacon.value)
            renderMobs(event)
        }
        GsmMod.events.subscribe<ContainerRenderEvent.BeforeSlots>(enabledCheck = { enabled }, handler = ::renderMenu)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        HudManager.registerLineHud(this, hud, "Commissions", preview = ::previewLines) {
            if (!showHud.value) emptyList()
            else GsmMod.skyBlock.commissions
                .filterNot { (_, progress) -> hideDoneInHud.value && CommissionWaypointsLogic.isDone(progress) }
                .map { (name, progress) -> commissionLine(name, progress) }
        }
    }

    override fun onDisable() = clear()

    private fun previewLines(): List<HudLine> =
        listOf(commissionLine("Titanium Miner", "62%"), commissionLine("Glacite Walker Slayer", "DONE"))

    private fun commissionLine(name: String, progress: String): HudLine =
        HudText.line(name, progress, if (CommissionWaypointsLogic.isDone(progress)) HudText.GOOD else HudText.WARN)

    private fun clear() {
        marks = emptyList()
        mobs = emptyList()
        hasPigeon = false
        ticks = 0
    }

    private fun tick(client: Minecraft) {
        val player = client.player
        if (player == null) {
            clear()
            return
        }
        if (ticks++ % SCAN_INTERVAL == 0) {
            hasPigeon = player.inventory.nonEquipmentItems.any { SkyBlockItemUtil.metadata(it).id == ROYAL_PIGEON }
            mobs = if (highlightMobs.value) scanMobs(player) else emptyList()
        }
        refresh()
    }

    private fun refresh() {
        val state = GsmMod.skyBlock
        val region = CommissionWaypointsLogic.region(state.island, state.area)
        val shown = when (region) {
            CommissionWaypointsLogic.Region.DWARVEN -> dwarven.value
            CommissionWaypointsLogic.Region.GLACITE -> glacite.value
            null -> false
        }
        val showEmissaries = emissaries.value && !(hideEmissariesWithPigeon.value && hasPigeon)
        marks = if (region == null || !shown) emptyList()
        else CommissionWaypointsLogic.spots(state.commissions, region, baseCamp.value, showEmissaries)
            .map { Mark(it.position, it.label, it.color) }
    }

    private fun scanMobs(player: LocalPlayer): List<LivingEntity> {
        val active = CommissionWaypointsLogic.activeMobCommissions(GsmMod.skyBlock.commissions)
        if (active.isEmpty()) return emptyList()
        return player.level().getEntitiesOfClass(LivingEntity::class.java, player.boundingBox.inflate(MOB_RANGE)) {
            it.isAlive && it !== player && CommissionWaypointsLogic.isCommissionMob(mobInfo(it), active)
        }
    }

    private fun mobInfo(entity: LivingEntity) =
        MobInfo(EntityType.getKey(entity.type).path, entity.name.string, entity.maxHealth)

    private fun renderMobs(event: WorldRenderEvent) {
        val shown = mobs
        if (shown.isEmpty() || !highlightMobs.value) return
        val color = ARGB.opaque(mobColor.value)
        WorldRenderUtil.drawGizmos(event.context) {
            for (entity in shown) {
                if (!entity.isAlive) continue
                WorldRenderUtil.emitBox(this, entity.interpolatedBox(event.tickDelta, inflate = 0.05), color, ColorUtil.withAlpha(color, 0x30))
            }
        }
    }

    private fun renderMenu(event: ContainerRenderEvent.BeforeSlots) {
        if (!GsmMod.skyBlock.inSkyBlock || (!highlightDone.value && !highlightProgress.value)) return
        if (event.screen.title.string.trim() != COMMISSIONS_MENU) return
        for (slot in event.screen.chestSlots()) {
            if (!slot.hasItem()) continue
            val color = when (CommissionWaypointsLogic.menuStatus(SkyBlockItemUtil.metadata(slot.item).lore)) {
                CommissionWaypointsLogic.MenuStatus.COMPLETED -> DONE_COLOR.takeIf { highlightDone.value }
                CommissionWaypointsLogic.MenuStatus.IN_PROGRESS -> IN_PROGRESS_COLOR.takeIf { highlightProgress.value }
                CommissionWaypointsLogic.MenuStatus.NOT_STARTED -> NOT_STARTED_COLOR.takeIf { highlightProgress.value }
                null -> null
            } ?: continue
            event.highlightSlot(slot, color)
        }
    }

    private const val HUD = "HUD"
    private const val SHOW = "Show"
    private const val LOOK = "Rendering"
    private const val MOBS = "Mobs"
    private const val MENU = "Menu"
    private const val COMMISSIONS_MENU = "Commissions"
    private const val ROYAL_PIGEON = "ROYAL_PIGEON"
    private const val SCAN_INTERVAL = 10
    private const val MOB_RANGE = 48.0
    private const val DONE_COLOR = 0x55FF55
    private const val IN_PROGRESS_COLOR = 0xFFFF55
    private const val NOT_STARTED_COLOR = 0xFF5555
}
