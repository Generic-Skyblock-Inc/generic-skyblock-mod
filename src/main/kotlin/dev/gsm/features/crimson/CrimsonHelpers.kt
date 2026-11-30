package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.repo.SkullTextures
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.mining.MiningWaypointRender
import dev.gsm.features.mining.MiningWaypointRender.Mark
import dev.gsm.features.rift.ParkourRoute
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.drawChestHeader
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.formatCoins
import dev.gsm.util.highlightSlot
import dev.gsm.util.nowMs
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.util.ARGB
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.cubemob.Slime
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.FishingRodItem
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.UUID

internal object CrimsonHelpers : Feature(
    "crimson_helpers", "Crimson Helpers", "small crimson isle helpers", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.CRIMSON_ISLE), defaultEnabled = true,
) {
    private const val SCAN_RANGE = 64.0
    private const val ENTITY_SCAN_INTERVAL = 5

    private val matriarchHelper = group("Matriarch") {
        toggle("matriarch_helper", "Heavy pearl highlight", true)
    }
    private val pearlColor = group("Matriarch") { color("pearl_color", "Pearl color", 0xFF7EFF29.toInt()) }
    private val ashfangFreeze = group("Ashfang") {
        toggle("ashfang_freeze", "Freeze timer", true).describedAs("cryogenic blast freeze countdown")
    }
    private val ashfangReset = group("Ashfang") {
        toggle("ashfang_reset", "Next reset timer", true).describedAs("counts down to the next ashfang reset")
    }
    private val ashfangHud = group("Ashfang") {
        hud("ashfang_hud", "Ashfang HUD", HudBounds(x = 0f, y = 24f, anchor = HudAnchor.CENTER), listOf("Ashfang freeze: 2.4s", "Ashfang reset: 31.7s"))
    }
    private val blazingSouls = group("Ashfang") { toggle("ashfang_blazing_souls", "Blazing soul highlight", true) }
    private val gravityOrbs = group("Ashfang") { toggle("ashfang_gravity_orbs", "Gravity orb highlight", true) }
    private val reputationHelper = group("Reputation") {
        toggle("reputation_helper", "Reputation helper", false).describedAs("reputation and daily quest status from the tab list")
    }
    private val reputationHud = group("Reputation") {
        hud("reputation_hud", "Reputation HUD", HudBounds(x = 8f, y = 86f), listOf(
            "Barbarian Reputation: 19,130", "Quests ready: 2/5", "Rescue Mission: ready", "Slugfish: todo",
            "Minibosses: 3/5", " Ashfang: todo", "Kuudra: 4/5", " T5 Infernal: todo",
        ))
    }
    private val questWaypoints = group("Reputation") {
        toggle("quest_waypoints", "Quest waypoints", true).describedAs("marks where to do your accepted daily quests")
    }
    private val hideReadyQuests = group("Reputation") { toggle("hide_ready_quests", "hide finished quests") }
    private val dailyMinibosses = group("Reputation") { toggle("daily_minibosses", "Daily minibosses", true) }
    private val dailyKuudra = group("Reputation") { toggle("daily_kuudra", "Daily kuudra tiers", true) }
    private val rescueRoute = group("Rescue Mission") {
        toggle("rescue_route", "Hostage route", true).describedAs("open the rescue quest on the town board first so the tier is known")
    }
    private val rescueVariant = group("Rescue Mission") { dropdown("rescue_variant", "S rank route", listOf("1", "2"), "1") }
    private val rescueColor = group("Rescue Mission") { color("rescue_color", "Route color", 0xFFFFFF55.toInt()) }
    private val npcSackHints = group("NPCs") {
        toggle("npc_sack_hints", "Sack hints", true).describedAs("click to get what pablo, sirih or avorius ask for from sacks")
    }
    private val vesuviusSolver = group("Vesuvius") {
        toggle("vesuvius_solver", "Vesuvius chest profit", true).describedAs("marks unopened runs and the best kuudra chest")
    }
    private val keyPriceTooltip = group("Vesuvius") { toggle("key_price_tooltip", "Kuudra key cost tooltip", true) }
    private val kuudraPetBonus = group("Vesuvius") { slider("kuudra_pet_bonus", "kuudra pet essence bonus %", 0.0, 0.0..20.0) }
    private val lavaLeechBonus = group("Vesuvius") { slider("lava_leech_bonus", "lava leech essence bonus %", 0.0, 0.0..13.0) }
    internal val kuudraEssenceMultiplier: Double
        get() = KuudraChestProfit.essenceMultiplier(kuudraPetBonus.value, lavaLeechBonus.value)
    private val sulphurSkitterBox = group("Fishing") {
        toggle("sulphur_skitter_box", "Sulphur skitter box", false).describedAs("shows the fishing area around the nearest sponge")
    }
    private val skitterColor = group("Fishing") { color("skitter_color", "skitter box color", SKITTER_COLOR) }

    private val ashfang = AshfangTimers()
    private val reputation = ReputationTracker()
    private val questCatalog = SkyHanniRepo.constant("CrimsonIsleReputation", ReputationQuestCatalog::parse)
    private val rescueRoutes = SkyHanniRepo.constant("RescueMissionWaypoints", RescueRoutes::parse)
    private val rescue = RescueMission()
    private val npcHintAt = mutableMapOf<CrimsonNpc, Long>()
    private var rescueParkour: ParkourRoute? = null
    private var vesuvius: VesuviusOverlay? = null
    private var spongeScanDelay = 0
    private val seenAshfangMobs = mutableSetOf<Int>()
    private var entityScanDelay = 0

    @Volatile
    private var pearls = emptyList<Slime>()

    @Volatile
    private var ashfangObjects = emptyList<Pair<ArmorStand, AshfangObject>>()

    @Volatile
    private var questMarks = emptyList<Mark>()

    @Volatile
    private var skitterBox: AABB? = null

    private data class VesuviusSlot(val slot: Slot, val color: Int, val label: String?)
    private data class VesuviusOverlay(val screen: AbstractContainerScreen<*>, val slots: List<VesuviusSlot>, val header: Component?)

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<TabListUpdateEvent>(GsmMod.events) { updateTab(it.lines) }
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderPearls)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderAshfangObjects)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderReputation)
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events, handler = ::highlightVesuvius)
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::badgeVesuvius)
        listen<TooltipEvent>(GsmMod.events, handler = ::keyTooltip)
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            clearWorld()
            CrimsonDailies.forget()
        }
        HudManager.registerTextHud(this, ashfangHud) { ashfang.hudLines(nowMs(), ashfangFreeze.value, ashfangReset.value) }
        HudManager.registerTextHud(this, reputationHud, title = "Reputation") {
            val quests = if (reputationHelper.value) reputation.hudLines(hideReadyQuests.value) else emptyList()
            quests + CrimsonDailies.hudLines(dailyMinibosses.value, dailyKuudra.value)
        }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island == SkyBlockIsland.CRIMSON_ISLE) updateTab(GsmMod.skyBlock.tabLines)
    }

    override fun onDisable() {
        clearWorld()
    }

    private fun updateTab(lines: List<String>) {
        reputation.updateTab(lines)
        if (reputation.questWidgetFound) CrimsonDailies.questsSeen(reputation.quests.mapTo(mutableSetOf()) { it.name })
    }

    private fun clearWorld() {
        ashfang.clear()
        reputation.reset()
        rescue.reset()
        npcHintAt.clear()
        seenAshfangMobs.clear()
        entityScanDelay = 0
        pearls = emptyList()
        ashfangObjects = emptyList()
        questMarks = emptyList()
        skitterBox = null
        spongeScanDelay = 0
        rescueParkour = null
        vesuvius = null
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        ashfang.onChat(event.plain, nowMs())
        reputation.onChat(event.plain)
        CrimsonDailies.onChat(event.plain)
        onRescueChat(event.plain)
        CrimsonNpcRequests.parse(event.plain)?.let(::onNpcRequest)
    }

    private fun onRescueChat(message: String) {
        when (rescue.onChat(message)) {
            RescueMission.Event.START -> startRescue()
            RescueMission.Event.CAUGHT -> rescueParkour?.reset()
            RescueMission.Event.STOP -> rescueParkour = null
            null -> Unit
        }
    }

    private fun startRescue() {
        if (!rescueRoute.value) return
        val faction = reputation.faction
        val key = rescue.routeKey(rescueVariant.value)
        val route = if (faction != null && key != null) rescueRoutes.value?.route(faction, key) else null
        if (route == null) {
            ClientFeedback.sendClientMessage("rescue tier unknown, check the town board quest first")
            return
        }
        rescueParkour = ParkourRoute(route, RESCUE_DETECTION_RANGE, inOrder = false)
    }

    private fun onNpcRequest(request: NpcRequest) {
        if (!npcSackHints.value) return
        val faction = reputation.faction
        if (request.npc.faction != null && faction != null && faction != request.npc.faction) return
        val now = nowMs()
        val last = npcHintAt[request.npc]
        if (last != null && now - last < request.npc.cooldownMs) return
        val player = Minecraft.getInstance().player ?: return
        val carried = player.inventory.nonEquipmentItems.any { stack ->
            !stack.isEmpty && (SkyBlockItemUtil.metadata(stack).id == request.itemId || request.itemName in stack.hoverName.string)
        }
        if (carried) return
        npcHintAt[request.npc] = now
        ClientFeedback.prefillChat("${request.npc.label.lowercase()} wants ${request.itemName.lowercase()}, click to grab it from sacks",
            CrimsonNpcRequests.sackCommand(request))
    }

    private fun onTick(event: ClientTickEvent) {
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        if (entityScanDelay-- > 0) return
        entityScanDelay = ENTITY_SCAN_INTERVAL - 1
        val area = AABB.ofSize(player.position(), 2 * SCAN_RANGE, 2 * SCAN_RANGE, 2 * SCAN_RANGE)
        pearls = if (matriarchHelper.value && GsmMod.skyBlock.area == MatriarchPearls.AREA) findPearls(level, area) else emptyList()
        if (ashfangReset.value) scanAshfang(level, player, area)
        ashfangObjects = findAshfangObjects(level, area)
        questMarks = if (questWaypoints.value) findQuestMarks() else emptyList()
        updateRescue(event.client.gui.screen(), player)
        updateVesuvius(event.client.gui.screen())
        updateSkitterBox(level, player)
    }

    private fun findQuestMarks(): List<Mark> {
        val catalog = questCatalog.value ?: return emptyList()
        return reputation.quests.filter { it.status == ReputationTracker.Status.ACCEPTED }.mapNotNull { quest ->
            catalog.locationOf(quest.name)?.let { Mark(it, quest.name, QUEST_COLOR) }
        }.distinctBy { it.position }
    }

    private fun updateRescue(screen: Screen?, player: LocalPlayer) {
        if (screen is AbstractContainerScreen<*>) {
            rescue.readMenu(screen.title.string, screen.chestSlots().getOrNull(RESCUE_TIER_SLOT)?.item?.hoverName?.string)
        }
        val route = rescueParkour ?: return
        if (!rescueRoute.value) {
            rescueParkour = null
            return
        }
        route.update(player.x, player.y, player.z)
        if (route.finished) rescueParkour = null
    }

    private fun updateSkitterBox(level: ClientLevel, player: LocalPlayer) {
        if (spongeScanDelay-- > 0) return
        spongeScanDelay = SPONGE_SCAN_INTERVAL - 1
        if (!sulphurSkitterBox.value || player.mainHandItem.item !is FishingRodItem) {
            skitterBox = null
            return
        }
        val feet = player.blockPosition()
        val sponge = BlockPos.betweenClosed(feet.offset(-SPONGE_RANGE, -SPONGE_RANGE, -SPONGE_RANGE), feet.offset(SPONGE_RANGE, SPONGE_RANGE, SPONGE_RANGE))
            .filter { level.getBlockState(it).`is`(Blocks.SPONGE) }
            .minByOrNull { it.distSqr(feet) }
        skitterBox = sponge?.let {
            AABB(it.x - SKITTER_RADIUS, it.y - SKITTER_RADIUS, it.z - SKITTER_RADIUS,
                it.x + SKITTER_RADIUS + 1.0, it.y + SKITTER_RADIUS + 1.0, it.z + SKITTER_RADIUS + 1.0)
        }
    }

    private fun updateVesuvius(screen: Screen?) {
        val container = screen as? AbstractContainerScreen<*>
        val title = container?.title?.string
        vesuvius = when {
            !vesuviusSolver.value || container == null || title == null -> null
            VesuviusMenu.isLootMenu(title) -> VesuviusOverlay(container, lootSlots(container), null)
            VesuviusMenu.isRunMenu(title) -> runOverlay(container)
            else -> null
        }
    }

    private fun lootSlots(screen: AbstractContainerScreen<*>): List<VesuviusSlot> = screen.chestSlots().mapNotNull { slot ->
        if (slot.item.isEmpty) return@mapNotNull null
        val metadata = SkyBlockItemUtil.metadata(slot.item)
        val color = when (VesuviusMenu.lootState(metadata.displayName, metadata.lore)) {
            VesuviusMenu.LootState.UNOPENED -> UNOPENED_COLOR
            VesuviusMenu.LootState.OPENED -> OPENED_COLOR
            null -> return@mapNotNull null
        }
        VesuviusSlot(slot, color, VesuviusMenu.tierLabel(metadata.lore))
    }

    private fun runOverlay(screen: AbstractContainerScreen<*>): VesuviusOverlay? {
        val prices = GsmMod.prices.currentSnapshot()
        val chests = screen.chestSlots().mapNotNull { slot ->
            if (slot.item.isEmpty) return@mapNotNull null
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            val chest = VesuviusMenu.chest(metadata.displayName) ?: return@mapNotNull null
            val cost = KuudraChestProfit.openCost(chest, metadata.lore) ?: return@mapNotNull null
            val rewards = KuudraChestProfit.rewardsFromLore(metadata.lore).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val profit = KuudraChestProfit.calculate(rewards, cost, prices::unitPrice, kuudraEssenceMultiplier) { id ->
                prices.bazaar[id]?.buyPrice?.takeIf { it.isFinite() && it > 0 } ?: prices.unitPrice(id)
            }
            slot to profit
        }
        if (chests.isEmpty()) return null
        val best = chests.maxBy { it.second.net }
        val slots = chests.map { (slot, profit) ->
            val color = when {
                slot === best.first && profit.net > 0 -> BEST_COLOR
                profit.net >= 0 -> UNOPENED_COLOR
                else -> OPENED_COLOR
            }
            VesuviusSlot(slot, color, estimatedProfit(profit))
        }
        val header = Component.literal("best: ${estimatedProfit(best.second)}, cost ${formatCoins(best.second.cost)}")
            .withColor(ColorUtil.rgb(if (best.second.net >= 0) BEST_COLOR else OPENED_COLOR))
        return VesuviusOverlay(screen, slots, header)
    }

    private fun signedCoins(amount: Double): String = (if (amount > 0) "+" else "") + formatCoins(amount)

    private fun estimatedProfit(profit: KuudraChestProfit.Profit): String =
        signedCoins(profit.net) + if (profit.estimated) " est" else ""

    private fun highlightVesuvius(event: ContainerRenderEvent.BeforeSlots) {
        val overlay = vesuvius?.takeIf { it.screen === event.screen } ?: return
        for (entry in overlay.slots) event.highlightSlot(entry.slot, entry.color, fillAlpha = 0x50, borderAlpha = 0xB0)
    }

    private fun badgeVesuvius(event: ContainerRenderEvent) {
        val overlay = vesuvius?.takeIf { it.screen === event.screen } ?: return
        overlay.header?.let { drawChestHeader(event.graphics, event.screen, listOf(it), BEST_COLOR, bgAlpha = PANEL_ALPHA) }
        for (entry in overlay.slots) {
            val label = entry.label ?: continue
            drawFittedSlotBadge(event.graphics, slotScreenX(event.screen, entry.slot), slotScreenY(event.screen, entry.slot), label,
                entry.color, BADGE_SCALE, topLeft = false)
        }
    }

    private fun keyTooltip(event: TooltipEvent) {
        if (!keyPriceTooltip.value) return
        val key = KuudraChestProfit.keyById(SkyBlockItemUtil.metadata(event.stack).id) ?: return
        val prices = GsmMod.prices.currentSnapshot()
        val price = KuudraChestProfit.keyPrice(key, prices::unitPrice) { id ->
            prices.bazaar[id]?.buyPrice?.takeIf { it.isFinite() && it > 0 } ?: prices.unitPrice(id)
        }
        val label = if (price.crafted) "craft cost" else "key cost"
        event.lines.add(Component.literal("$label: ${formatCoins(price.coins)}").withColor(ColorUtil.rgb(KEY_COLOR)))
    }

    private fun renderReputation(event: WorldRenderEvent) {
        val marks = questMarks
        if (marks.isNotEmpty()) MiningWaypointRender.render(event, marks, MiningWaypointRender.Style.BOX, beacon = true)
        rescueParkour?.render(event, RESCUE_LOOK_AHEAD, ARGB.opaque(rescueColor.value))
        val box = skitterBox ?: return
        if (WorldRenderUtil.cameraPos(event.context).distanceToSqr(box.center) > SKITTER_RENDER_RANGE * SKITTER_RENDER_RANGE) return
        val color = ARGB.opaque(skitterColor.value)
        WorldRenderUtil.drawGizmos(event.context) { WorldRenderUtil.emitBox(this, box, color, ColorUtil.withAlpha(color, 0x18)) }
    }

    private fun findAshfangObjects(level: ClientLevel, area: AABB): List<Pair<ArmorStand, AshfangObject>> {
        val shown = buildSet {
            if (blazingSouls.value) add(AshfangObject.BLAZING_SOUL)
            if (gravityOrbs.value) add(AshfangObject.GRAVITY_ORB)
        }
        if (shown.isEmpty()) return emptyList()
        val skulls = SkyHanniRepo.skulls.value ?: return emptyList()
        return level.getEntitiesOfClass(ArmorStand::class.java, area) { it.isAlive }.mapNotNull { stand ->
            AshfangObject.of(skulls, SkullTextures.headTextureHash(stand))?.takeIf { it in shown }?.let { stand to it }
        }
    }

    private fun findPearls(level: ClientLevel, area: AABB): List<Slime> {
        val slimes = level.getEntitiesOfClass(Slime::class.java, area) { it.isAlive }
        if (slimes.isEmpty()) return emptyList()
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, area) { it.getItemBySlot(EquipmentSlot.HEAD).`is`(Items.PLAYER_HEAD) }
        val found = slimes.filter { slime -> stands.any { it.boundingBox.intersects(slime.boundingBox) } }
        return MatriarchPearls.route(found) { it.y }
    }

    private fun scanAshfang(level: ClientLevel, player: LocalPlayer, area: AABB) {
        val now = nowMs()
        val mobs = level.getEntitiesOfClass(ArmorStand::class.java, area) { stand ->
            stand.hasCustomName() && stand.distanceToSqr(player) <= SCAN_RANGE * SCAN_RANGE &&
                AshfangTimers.isAshfangMob(stand.customName?.string.orEmpty())
        }
        if (mobs.isEmpty()) ashfang.onAshfangGone()
        for (mob in mobs) if (seenAshfangMobs.add(mob.id)) ashfang.onFollowerSeen(now)
        seenAshfangMobs.retainAll(mobs.map { it.id }.toSet())
    }

    private fun renderAshfangObjects(event: WorldRenderEvent) {
        val current = ashfangObjects
        if (current.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for ((stand, kind) in current) {
                if (!stand.isAlive) continue
                val position = stand.getPosition(event.tickDelta)
                val color = kind.color
                when (kind) {
                    AshfangObject.BLAZING_SOUL -> WorldRenderUtil.emitBox(this,
                        AABB.ofSize(position.add(0.0, SOUL_HEAD_HEIGHT, 0.0), SOUL_SIZE, SOUL_SIZE, SOUL_SIZE), color,
                        ColorUtil.withAlpha(color, 0x60))
                    AshfangObject.GRAVITY_ORB -> for (height in ORB_RING_HEIGHTS) {
                        WorldRenderUtil.emitCircle(this, position.x, position.y + height, position.z, ORB_RADIUS, ORB_SEGMENTS, color)
                    }
                }
                WorldRenderUtil.emitDistanceText(this, camera, position.x, position.y + LABEL_HEIGHT, position.z, kind.label, color,
                    maxDistanceSq = LABEL_RANGE * LABEL_RANGE)
            }
        }
    }

    private fun renderPearls(event: WorldRenderEvent) {
        val current = pearls
        if (current.isEmpty()) return
        val fill = ARGB.opaque(pearlColor.value)
        WorldRenderUtil.drawGizmos(event.context) {
            for (slime in current) {
                if (!slime.isAlive) continue
                val position = slime.getPosition(event.tickDelta)
                WorldRenderUtil.emitBox(this, slime.boundingBox.move(position.subtract(slime.position())).inflate(1.0), fill,
                    ColorUtil.withAlpha(fill, 0x72))
            }
        }
    }

    private const val SOUL_HEAD_HEIGHT = 1.6
    private const val SOUL_SIZE = 0.7
    private const val ORB_RADIUS = 3.5
    private const val ORB_SEGMENTS = 40
    private const val LABEL_HEIGHT = 2.6
    private const val LABEL_RANGE = 15.0
    private val ORB_RING_HEIGHTS = listOf(-2.0, 2.5)
    private const val RESCUE_TIER_SLOT = 22
    private const val RESCUE_DETECTION_RANGE = 3.5
    private const val RESCUE_LOOK_AHEAD = 4
    private const val SPONGE_SCAN_INTERVAL = 20
    private const val SPONGE_RANGE = 15
    private const val SKITTER_RADIUS = 4.0
    private const val SKITTER_RENDER_RANGE = 50.0
    private const val SKITTER_COLOR = 0xFFFFAA00.toInt()
    private const val QUEST_COLOR = 0xFFFFFFFF.toInt()
    private const val UNOPENED_COLOR = 0xFF55FF55.toInt()
    private const val OPENED_COLOR = 0xFFFF5555.toInt()
    private const val BEST_COLOR = 0xFFFF55FF.toInt()
    private const val KEY_COLOR = 0xFFAAAAAA.toInt()
    private const val PANEL_ALPHA = 0xDF
    private const val BADGE_SCALE = 0.65f
}

internal object CrimsonDailies {
    private val logger = LoggerFactory.getLogger("GSM Crimson")
    private val dailiesDir by lazy { GsmPaths.default.run { resolveDir(crimsonDailiesDir) } }
    private var owner: UUID? = null
    private var store: DailyBossesStore? = null
    private var bosses: DailyBosses? = null

    fun onChat(message: String) = update { it.onChat(message) }

    fun kuudraComplete(tier: KuudraChestProfit.Key) = update { it.kuudraComplete(tier) }

    fun questsSeen(names: Set<String>) = update { it.questsSeen(names) }

    fun hudLines(showMinibosses: Boolean, showKuudra: Boolean): List<String> =
        if (!showMinibosses && !showKuudra) emptyList() else loaded()?.hudLines(showMinibosses, showKuudra).orEmpty()

    fun forget() {
        owner = null
        store = null
        bosses = null
    }

    private fun update(change: (DailyBosses) -> Boolean) {
        val current = loaded() ?: return
        if (!change(current)) return
        try {
            store?.save(current.data)
        } catch (error: IOException) {
            logger.warn("Could not save crimson dailies", error)
        }
    }

    private fun loaded(): DailyBosses? {
        val uuid = Minecraft.getInstance().player?.uuid ?: return null
        if (owner == uuid) return bosses
        forget()
        owner = uuid
        bosses = try {
            val next = DailyBossesStore(dailiesDir.resolve("$uuid.json")).also { store = it }
            DailyBosses(next.load())
        } catch (corrupt: IllegalArgumentException) {
            logger.warn("Crimson dailies were corrupt, starting fresh", corrupt)
            DailyBosses()
        } catch (unreadable: IOException) {
            logger.warn("Could not read crimson dailies, tracking this session only", unreadable)
            store = null
            DailyBosses()
        }
        return bosses
    }
}

internal enum class AshfangObject(val skullKey: String, val label: String, val color: Int) {
    BLAZING_SOUL("ASHFANG_BLAZING_SOUL", "Blazing Soul", 0xFFFFAA00.toInt()),
    GRAVITY_ORB("ASHFANG_GRAVITY_ORB", "Gravity Orb", 0xFFAA00AA.toInt());

    companion object {
        fun of(skulls: SkullTextures, textureHash: String?): AshfangObject? =
            entries.firstOrNull { skulls.matches(it.skullKey, textureHash) }
    }
}
