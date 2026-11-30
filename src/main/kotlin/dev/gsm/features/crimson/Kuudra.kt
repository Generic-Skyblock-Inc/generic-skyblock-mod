package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.data.PriceService
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.crimson.KuudraTracker.Phase
import dev.gsm.features.crimson.KuudraTracker.SupplyPile
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.drawChestHeader
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.util.ARGB
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.Giant
import net.minecraft.world.entity.monster.cubemob.MagmaCube
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.cos
import kotlin.math.sin

internal object Kuudra : Feature(
    "kuudra", "Kuudra Suite", "kuudra splits and chest profit", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.KUUDRA), defaultEnabled = true,
) {
    private const val OPEN_CHEST_SLOT = 31
    private const val FIRST_CONTROL_ROW = 27
    private const val ARENA_SCAN_RANGE = 80.0
    private const val KUUDRA_SIZE = 30
    private const val GIANT_MAX_Y = 67
    private const val SUPPLY_Y = 75.0
    private const val SLOT_LABEL_SCALE = 0.65f
    private const val PROFIT_COLOR = 0xFF94D3A4.toInt()
    private const val LOSS_COLOR = 0xFFF6A59A.toInt()
    private const val PANEL_ALPHA = 0xDF

    private val splitsHud = group("HUD") { toggle("splits_hud", "Splits HUD", true) }
    private val hudPosition = group("HUD") {
        hud("splits_position", "kuudra splits", HudBounds(x = 8f, y = 8f),
            listOf("Phase: Build, 00:08.4", "Elapsed: 00:32.1", "Supplies: 6/6", "Build: 72%, 3 building", "FRESH 8.2s, 2 active"))
    }
    private val chestProfitOverlay = group("HUD") { toggle("chest_profit_overlay", "Chest profit overlay", true) }
    private val phaseAlerts = group("Alerts") { toggle("phase_alerts", "Phase alerts", true) }
    private val freshTimer = group("Alerts") { toggle("fresh_timer", "Fresh Tools timer", true) }
    private val supplyWaypoints = group("World Highlights") { toggle("supply_waypoints", "Supply waypoints", true) }
    private val supplyColor = group("World Highlights") { color("supply_color", "Supply waypoint color", 0xFFFFD36C.toInt()) }
    private val buildPiles = group("World Highlights") { toggle("build_piles", "Build pile progress", true) }
    private val pileColor = group("World Highlights") { color("pile_color", "Build pile color", 0xFFFF5555.toInt()) }
    private val supplyTimes = group("Alerts") { toggle("supply_times", "supply pickup times in chat", true) }
    private val announceFresh = group("Party") { toggle("announce_fresh", "share fresh tools in party") }
    private val announceSupplyTime = group("Party") { toggle("announce_supply_time", "share your supply time in party") }

    private data class Marker(val position: BlockPos, val label: String)
    private data class RewardSlot(val slot: Slot, val reward: KuudraChestProfit.Reward)
    private data class SlotValue(val slot: Slot, val label: String, val color: Int)
    private data class ChestOverlay(val header: List<Component>, val color: Int, val slots: List<SlotValue>)

    private val tracker = KuudraTracker()
    private var scanDelay = 0
    private var bossHealth: Int? = null
    private var chestScreen: AbstractContainerScreen<*>? = null
    private var chestItems = emptyList<ItemStack>()
    private var chestPrices: PriceService.Snapshot? = null
    private var chestEssenceMultiplier = 1.0
    private var chestOverlay: ChestOverlay? = null

    @Volatile
    private var markers = emptyList<Marker>()

    @Volatile
    private var pileMarkers = emptyList<Marker>()

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ScoreboardUpdateEvent>(GsmMod.events) { event ->
            event.lines.forEach(tracker::observeBuildProgress)
        }
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (scanDelay-- <= 0) {
                scanArena(event.client)
                scanDelay = 4
            }
            updateChest(event.client.gui.screen() as? AbstractContainerScreen<*>)
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderWaypoints)
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderChest)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerTextHud(this, hudPosition, title = "Kuudra", everyFrame = true, linesProvider = ::hudLines)
    }

    override fun onDisable() = clear()

    private fun onChat(event: ChatMessageEvent) {
        tracker.observeBuildProgress(event.plain)
        if (event.actionbar) return
        val now = nowMs()
        val player = Minecraft.getInstance().player?.gameProfile?.name
        val update = tracker.onChat(event.plain, now, player, KuudraTiers.fromArea(GsmMod.skyBlock.area)) ?: return
        val phase = update.entered
        if (phase != null) {
            scanDelay = 0
            markers = emptyList()
            pileMarkers = emptyList()
            bossHealth = null
            if (phase == Phase.COMPLETE) KuudraTiers.fromArea(GsmMod.skyBlock.area)?.let(CrimsonDailies::kuudraComplete)
            if (phaseAlerts.value) {
                val title = when (phase) {
                    Phase.STUN -> "Kuudra stun"
                    Phase.DPS -> "Kuudra stunned, DPS ready"
                    Phase.COMPLETE -> "Kuudra down"
                    else -> phase.label
                }
                val detail = update.previousSplit?.let { "${it.phase.label}, ${splitTime(it.durationMs)}" }.orEmpty()
                PopupManager.banner(title, detail, tag = "kuudra_phase_${phase.name.lowercase()}")
            }
        }
        update.supply?.let(::onSupplyPickup)
        if (update.freshActivated) {
            if (freshTimer.value) PopupManager.toast("Fresh Tools", "10 seconds of double build speed", tag = "kuudra_fresh")
            if (announceFresh.value) ClientFeedback.sendPartyChat("FRESH")
        }
    }

    private fun onSupplyPickup(pickup: KuudraTracker.SupplyPickup) {
        val time = splitTime(pickup.elapsedMs)
        if (supplyTimes.value) ClientFeedback.sendClientMessage(KuudraSupplyTimes.chatLine(pickup, time))
        if (announceSupplyTime.value && pickup.own) ClientFeedback.sendPartyChat(KuudraSupplyTimes.partyLine(pickup, time))
    }

    private fun hudLines(): List<String> {
        if (!splitsHud.value || tracker.phase == Phase.NONE) return emptyList()
        val now = nowMs()
        return buildList {
            val phase = tracker.phase.label
            val split = tracker.phaseElapsedMs(now)
            add(if (split == null) "Phase: $phase" else "Phase: $phase, ${splitTime(split)}")
            tracker.elapsedMs(now)?.let { add("Elapsed: ${splitTime(it)}") }
            if (tracker.phase in Phase.SUPPLIES..Phase.BUILD) {
                add("Supplies: ${tracker.suppliesRecovered}/${SupplyPile.entries.size}")
            }
            if (tracker.phase == Phase.BUILD) {
                val builders = tracker.builders
                add(if (builders > 0) "Build: ${tracker.buildPercent}%, $builders building" else "Build: ${tracker.buildPercent}%")
            }
            if (freshTimer.value) {
                val remaining = tracker.freshRemainingMs(now)
                val freshers = tracker.activeFreshCount(now)
                if (remaining > 0) add("FRESH ${seconds(remaining)}s, $freshers active")
                else if (freshers > 0) add("Fresh Tools: $freshers active")
            }
            bossHealth?.let {
                val label = if (tracker.phase == Phase.KUUDRA_LAIR) "Lair HP" else "Kuudra HP"
                add("$label: $it%")
            }
            for (finished in tracker.splits) add("${finished.phase.label}: ${splitTime(finished.durationMs)}")
        }
    }

    private fun scanArena(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        val origin = player.position()
        val area = AABB.ofSize(origin, 2 * ARENA_SCAN_RANGE, 2 * ARENA_SCAN_RANGE, 2 * ARENA_SCAN_RANGE)
        when (tracker.phase) {
            Phase.SUPPLIES -> {
                markers = if (supplyWaypoints.value) scanSupplies(level, area) else emptyList()
            }
            Phase.BUILD -> {
                val stands = level.getEntitiesOfClass(ArmorStand::class.java, area) { it.isAlive && it.hasCustomName() }
                if (splitsHud.value) {
                    for (stand in stands) stand.customName?.string?.let(tracker::observeBuildProgress)
                }
                pileMarkers = if (buildPiles.value) stands.mapNotNull { stand ->
                    val percent = stand.customName?.string?.let(KuudraBuildPiles::percent) ?: return@mapNotNull null
                    Marker(BlockPos.containing(stand.x, stand.y, stand.z), "$percent%")
                } else emptyList()
            }
            Phase.DPS, Phase.KUUDRA_LAIR -> {
                bossHealth = if (splitsHud.value) {
                    level.getEntitiesOfClass(MagmaCube::class.java, area) {
                        it.isAlive && (it.size == KUUDRA_SIZE || it.customName?.string == "Kuudra")
                    }.minByOrNull { it.distanceToSqr(origin) }?.let { tracker.bossHealthPercent(it.health, it.maxHealth) }
                } else null
            }
            else -> Unit
        }
    }

    private fun scanSupplies(level: ClientLevel, area: AABB): List<Marker> {
        val drops = linkedSetOf<Marker>()
        for (giant in level.getEntitiesOfClass(Giant::class.java, area) {
            it.isAlive && it.y < GIANT_MAX_Y && it.mainHandItem.hoverName.string.endsWith("Head")
        }) {
            val angle = Math.toRadians(giant.yRot + 115.0)
            val position = BlockPos.containing(giant.x + 4.5 * cos(angle), SUPPLY_Y, giant.z + 4.5 * sin(angle))
            drops.add(Marker(position, "Pick up supply"))
        }
        for (stand in level.getEntitiesOfClass(ArmorStand::class.java, area) { it.isAlive && it.hasCustomName() }) {
            val name = stripFormatting(stand.name.string)
            val received = "SUPPLIES RECEIVED" in name
            if (!received && "BRING SUPPLY CHEST HERE" !in name) continue
            val pile = SupplyPile.entries.firstOrNull {
                Vec3(it.x + 0.5, stand.y, it.z + 0.5).distanceToSqr(stand.position()) <= 4.0
            }
            if (received) {
                pile?.let(tracker::markSupplyPlaced)
            } else if (pile == null) {
                drops.add(Marker(stand.blockPosition(), "Place supply"))
            }
        }
        return buildList {
            addAll(drops)
            for (pile in tracker.missingSupplyPiles) {
                add(Marker(BlockPos(pile.x, pile.y, pile.z), "Place supply, ${pile.label}"))
            }
        }
    }

    private fun renderWaypoints(event: WorldRenderEvent) {
        if (supplyWaypoints.value) renderMarkers(event, markers, ARGB.opaque(supplyColor.value))
        if (buildPiles.value && tracker.phase == Phase.BUILD) renderMarkers(event, pileMarkers, ARGB.opaque(pileColor.value))
    }

    private fun renderMarkers(event: WorldRenderEvent, current: List<Marker>, color: Int) {
        if (current.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        val labelHeight = 1.0
        val labelScaleOrigin = camera.add(0.0, labelHeight, 0.0)
        val fill = ColorUtil.withAlpha(color, 0x26)
        WorldRenderUtil.drawGizmos(event.context) {
            for (marker in current) {
                val pos = marker.position
                val centerX = pos.x + 0.5
                val centerY = pos.y + 0.5
                val centerZ = pos.z + 0.5
                if (camera.distanceToSqr(centerX, centerY, centerZ) > 256.0 * 256.0) continue
                WorldRenderUtil.emitBlockBox(this, pos.x, pos.y, pos.z, color, fill)
                WorldRenderUtil.emitDistanceText(this, labelScaleOrigin, centerX, centerY + labelHeight, centerZ, marker.label, color)
            }
        }
    }

    private fun updateChest(screen: AbstractContainerScreen<*>?) {
        val chest = screen?.title?.string?.let(KuudraChestProfit.Chest::fromTitle)
        if (!chestProfitOverlay.value || screen == null || chest == null) {
            if (chestScreen != null) clearChest()
            return
        }
        val slots = screen.chestSlots()
        val prices = GsmMod.prices.currentSnapshot()
        val essenceMultiplier = CrimsonHelpers.kuudraEssenceMultiplier
        val sameItems = slots.size == chestItems.size && slots.indices.all { ItemStack.matches(slots[it].item, chestItems[it]) }
        if (screen === chestScreen && sameItems && prices === chestPrices && chestEssenceMultiplier == essenceMultiplier) return
        if (screen !== chestScreen || !sameItems) chestItems = slots.map { it.item.copy() }
        chestScreen = screen
        chestPrices = prices
        chestEssenceMultiplier = essenceMultiplier
        chestOverlay = buildChestOverlay(chest, slots, prices, essenceMultiplier)
    }

    private fun buildChestOverlay(
        chest: KuudraChestProfit.Chest, slots: List<Slot>, prices: PriceService.Snapshot, essenceMultiplier: Double,
    ): ChestOverlay? {
        val open = slots.getOrNull(OPEN_CHEST_SLOT)?.takeIf { !it.item.isEmpty } ?: return null
        val openData = SkyBlockItemUtil.metadata(open.item)
        if (openData.displayName !in setOf("Open Reward Chest", "Free Chest", "Paid Chest")) return null
        val cost = KuudraChestProfit.openCost(chest, openData.lore) ?: return null
        val rewardSlots = slots.take(FIRST_CONTROL_ROW).mapNotNull { slot ->
            if (slot.item.isEmpty) return@mapNotNull null
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            val reward = KuudraChestProfit.Reward(metadata.displayName, metadata.marketId, slot.item.count, metadata.lore)
            if (metadata.id == null && !KuudraChestProfit.isRewardPreview(reward)) return@mapNotNull null
            RewardSlot(slot, reward)
        }
        val rewards = if (rewardSlots.isEmpty()) KuudraChestProfit.rewardsFromLore(openData.lore) else rewardSlots.map(RewardSlot::reward)
        if (rewards.isEmpty()) return null
        val profit = KuudraChestProfit.calculate(rewards, cost, prices::unitPrice, essenceMultiplier) { id ->
            prices.bazaar[id]?.buyPrice?.takeIf { it.isFinite() && it > 0 } ?: prices.unitPrice(id)
        }
        val sign = if (profit.net > 0) "+" else ""
        val estimate = if (profit.estimated) " est" else ""
        val label = "profit: $sign${formatCoins(profit.net)}$estimate, cost: ${formatCoins(profit.cost)}"
        val values = rewardSlots.zip(profit.rewardValues) { reward, value ->
            SlotValue(reward.slot, value?.let(::formatCoins) ?: "?", if (value == null) LOSS_COLOR else PROFIT_COLOR)
        }
        val costLabel = if (profit.cost == 0.0) "Free" else "-${formatCoins(profit.cost)}"
        val color = if (profit.net >= 0) PROFIT_COLOR else LOSS_COLOR
        val header = listOf(Component.literal(label).withColor(ColorUtil.rgb(color)))
        return ChestOverlay(header, color, values + SlotValue(open, costLabel, LOSS_COLOR))
    }

    private fun renderChest(event: ContainerRenderEvent) {
        if (!chestProfitOverlay.value || event.screen !== chestScreen) return
        val overlay = chestOverlay ?: return
        val graphics = event.graphics
        drawChestHeader(graphics, event.screen, overlay.header, overlay.color, bgAlpha = PANEL_ALPHA)

        for (value in overlay.slots) {
            val slotX = slotScreenX(event.screen, value.slot)
            val slotY = slotScreenY(event.screen, value.slot)
            drawFittedSlotBadge(graphics, slotX, slotY, value.label, value.color, SLOT_LABEL_SCALE, topLeft = false)
        }
    }

    private fun clearChest() {
        chestScreen = null
        chestItems = emptyList()
        chestPrices = null
        chestOverlay = null
    }

    private fun clear() {
        tracker.reset()
        markers = emptyList()
        pileMarkers = emptyList()
        scanDelay = 0
        bossHealth = null
        clearChest()
    }

    private fun splitTime(ms: Long): String = "${formatDuration(ms)}.${ms / 100 % 10}"

    private fun seconds(ms: Long): String {
        val tenths = (ms + 99) / 100
        return "${tenths / 10}.${tenths % 10}"
    }
}
