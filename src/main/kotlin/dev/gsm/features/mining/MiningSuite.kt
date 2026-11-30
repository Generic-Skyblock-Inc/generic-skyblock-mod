package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.foraging.BlockHighlightScanner
import dev.gsm.features.mining.MiningSuiteLogic.Crystal
import dev.gsm.features.mining.MiningSuiteLogic.CrystalStatus
import dev.gsm.features.mining.MiningSuiteLogic.ForgeStatus
import dev.gsm.features.mining.MiningSuiteLogic.Powder
import dev.gsm.features.mining.MiningSuiteLogic.ProfessorPayment
import dev.gsm.features.mining.MiningSuiteLogic.SkyMallPerk
import dev.gsm.features.render.WaypointParser
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.formatShortDuration
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.InteractionResult
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

internal object MiningSuite : Feature(
    "mining_suite", "Mining Suite", "mining trackers and alerts", Category.MINING,
    glaciteIslands, defaultEnabled = true,
) {
    private val forgeHud = group("Forge") {
        hud("forge_hud", "forge and sky mall", HudBounds(x = 8f, y = 8f))
    }
    private val forgeReadyAlerts = group("Forge") { toggle("forge_ready_alerts", "Forge ready alerts", true) }
    private val nucleusHud = group("Display") {
        hud("nucleus_hud", "Crystal Nucleus", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT))
    }
    private val powderHud = group("Powder Session") {
        hud("powder_hud", "powder session", HudBounds(x = 8f, y = 96f), listOf(
            "Mithril: +2,500 (5,000/hr)",
            "Gemstone: +15,000 (30,000/hr)",
            "Glacite: +0 (0/hr)",
            "Chests opened: 12",
            "per chest: 1,250 gemstone",
            "chest loot: 1.2M (2.4M/hr)",
            "fine ruby gemstone: 4",
        ))
    }
    private val chestLootRows = group("Powder Session") { slider("chest_loot_rows", "chest loot rows", 3.0, 0.0..10.0) }
    private val nucleusProfit = group("Display") { toggle("nucleus_profit", "Nucleus run profit", true) }
    private val professorPayment = group("Display") {
        dropdown("professor_payment", "Professor payment", ProfessorPayment.entries.map(ProfessorPayment::label),
            ProfessorPayment.ROBOT_PARTS.label)
    }
    private val eventHud = group("Events") {
        hud("mining_events", "mining events", HudBounds(x = 0f, y = 48f, anchor = HudAnchor.TOP_CENTER), listOf("2x powder: 12:03 left", "next: raffle in 00:20"))
    }
    private val fetchurSolver = group("Solvers") { toggle("fetchur_solver", "Fetchur solver", true) }
    private val puzzlerSolver = group("Solvers") { toggle("puzzler_solver", "Puzzler solver", true) }
    private val miningEventAlerts = group("Alerts") { toggle("mining_event_alerts", "Mining event alerts", true) }
    private val skyMallAlertPerks = group("Alerts") {
        multiSelect("sky_mall_alert_perks", "Sky Mall alert perks", SkyMallPerk.entries.map(SkyMallPerk::label),
            SkyMallPerk.entries.map(SkyMallPerk::label).toSet())
    }
    private val powderGhastPing = group("Alerts") { toggle("powder_ghast_ping", "powder ghast ping", true) }
    private val raffleWarning = group("Raffle") { toggle("raffle_warning", "raffle ending warning", true) }
    private val raffleWaypoint = group("Raffle") {
        toggle("raffle_waypoint", "raffle box waypoint", true)
    }
    private val darkMonolith = group("Dark Monolith") {
        toggle("dark_monolith", "highlight dark monolith", true)
    }
    private val darkMonolithTitle = group("Dark Monolith") { toggle("dark_monolith_title", "Dark Monolith title", true) }
    private val muteHighHeat = group("Sounds") { toggle("mute_high_heat", "Mute high heat panting") }
    private val breakResetFix = group("Fixes") {
        toggle("break_reset_fix", "break reset fix").describedAs("keeps break progress when your drill updates")
    }
    private val gemstoneDesyncFix = group("Fixes") {
        toggle("gemstone_desync_fix", "gemstone desync fix").describedAs("fixes gemstone panes next to mined gems")
    }
    val breakResetFixOn: Boolean get() = enabled && breakResetFix.value
    val gemstoneDesyncFixOn: Boolean get() = enabled && gemstoneDesyncFix.value
    private val forge = MiningSuiteLogic.ForgeTracker()
    private var forgeDeadlines: Map<Int, Long> = emptyMap()
    private val nucleus = MiningSuiteLogic.NucleusTracker()
    private val powder = MiningSuiteLogic.PowderSession()
    private val chestRewards = MiningSuiteLogic.ChestRewards()
    private val nucleusRuns = MiningSuiteLogic.NucleusRuns()
    private val events = MiningSuiteLogic.EventSchedule()
    private val raffle = MiningSuiteLogic.RaffleTracker()
    private var skymallPerk: String? = null
    private val monolithScanner = BlockHighlightScanner<Unit>(radiusChunks = 3, chunksPerTick = 2)
    private var titledMonolith: BlockPos? = null
    private var ticks = 0

    @Volatile
    private var visibleMonolith: BlockPos? = null

    @Volatile
    private var puzzlerTarget: BlockPos? = null

    init {
        group("Powder Session") {
            action("reset_session", "Reset powder session") {
                powder.reset(nowMs())
                chestRewards.reset()
            }
        }
        group("Display") { action("reset_nucleus_profit", "Reset nucleus profit") { nucleusRuns.reset() } }
        listen<TabListUpdateEvent>(GsmMod.events) { updateTab(it.lines) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) updateChat(event.plain)
        }
        listen<WorldRenderEvent>(GsmMod.events) { event ->
            renderPuzzler(event)
            renderMonolith(event)
            renderRaffleBox(event)
        }
        listen<ClientTickEvent>(GsmMod.events) {
            tickMonolith(it.client)
            tickRaffle()
        }
        UseBlockCallback.EVENT.register { _, level, _, hit ->
            if (level is ClientLevel && raffleActive() && raffleWaypoint.value && level.getBlockState(hit.blockPos).`is`(Blocks.JUKEBOX)) {
                val pos = hit.blockPos
                raffle.jukeboxUsed(MiningSuiteLogic.Position(pos.x, pos.y, pos.z))
            }
            InteractionResult.PASS
        }
        GsmMod.events.subscribe<SoundPlayCheck>(islandScope = setOf(SkyBlockIsland.CRYSTAL_HOLLOWS), enabledCheck = { enabled }) { check ->
            if (!muteHighHeat.value) return@subscribe
            val y = Minecraft.getInstance().player?.y ?: return@subscribe
            val heat = MiningSuiteLogic.heat(GsmMod.skyBlock.scoreboardLines)
            if (MiningSuiteLogic.isHighHeatPant(check.sound.identifier.toString(), heat, y)) check.cancel()
        }
        GsmMod.events.subscribe<WorldChangeEvent> { leaveWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }

        HudManager.registerCustomHud(this, forgeHud, ::forgeDisplay)
        HudManager.registerCustomHud(this, nucleusHud, ::nucleusDisplay)
        HudManager.registerTextHud(this, powderHud, "Powder session", ::powderDisplay)
        HudManager.registerTextHud(this, eventHud, "Mining events", ::eventDisplay)
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island in islands) updateTab(GsmMod.skyBlock.tabLines)
    }

    override fun onDisable() = clear()

    private fun updateTab(lines: List<String>) {
        val now = nowMs()
        val previous = forge.slots.associateBy { it.number }
        val ready = forge.updateTab(lines)
        forgeDeadlines = buildMap {
            for (slot in forge.slots) {
                val status = slot.status as? ForgeStatus.Running ?: continue
                val existing = forgeDeadlines[slot.number]?.takeIf { previous[slot.number] == slot }
                val deadline = existing ?: MiningSuiteLogic.parseClock(status.remaining)?.let { now + it } ?: continue
                put(slot.number, deadline)
            }
        }
        if (forgeReadyAlerts.value) {
            for (slot in ready) PopupManager.toast("Forge Ready", slot.item)
        }
        if (GsmMod.skyBlock.island == SkyBlockIsland.CRYSTAL_HOLLOWS) nucleus.updateTab(lines)
        powder.updateTab(lines, now)
        events.updateTab(lines, now)
    }

    private fun updateChat(line: String) {
        when (GsmMod.skyBlock.island) {
            SkyBlockIsland.DWARVEN_MINES -> {
                if (raffleWaypoint.value) raffle.chat(line)
                updatePuzzles(line)
                if (MiningSuiteLogic.isMonolithLooted(line)) visibleMonolith = null
            }
            SkyBlockIsland.CRYSTAL_HOLLOWS -> {
                nucleus.updateChat(line)
                nucleusRuns.chat(line)
                chestRewards.chat(line)
            }
            else -> Unit
        }
        val now = nowMs()
        powder.updateChat(line, now)
        events.updateChat(line, now)
        MiningSuiteLogic.skymallPerk(line)?.let { perk ->
            skymallPerk = perk
            val kind = SkyMallPerk.of(perk)
            if (miningEventAlerts.value && (kind == null || kind.label in skyMallAlertPerks.value)) {
                PopupManager.banner("Sky Mall", perk, tag = "mining_suite_sky_mall")
            }
        }
        if (powderGhastPing.value && GsmMod.skyBlock.island == SkyBlockIsland.DWARVEN_MINES) {
            MiningSuiteLogic.powderGhastArea(line)?.let { area ->
                PopupManager.banner("powder ghast", area.lowercase(), GHAST_COLOR, sound = SoundEvents.NOTE_BLOCK_PLING.value(),
                    tag = "mining_suite_powder_ghast")
            }
        }
        if (miningEventAlerts.value) {
            MiningSuiteLogic.miningAnnouncement(line)?.let { PopupManager.banner(it.title, it.subtitle) }
        }
    }

    private fun updatePuzzles(line: String) {
        if (fetchurSolver.value) {
            MiningSuiteLogic.solveFetchur(line)?.let { answer ->
                val item = "${answer.count}× ${answer.item}"
                ClientFeedback.sendClientMessage("fetchur: $item")
                PopupManager.banner("Fetchur", item, tag = "mining_suite_fetchur")
            }
        }
        if (MiningSuiteLogic.puzzlerFinished(line)) puzzlerTarget = null
        if (!puzzlerSolver.value) return
        MiningSuiteLogic.solvePuzzler(line)?.let { (x, y, z) ->
            puzzlerTarget = BlockPos(x, y, z)
            val coordinates = "$x, $y, $z"
            ClientFeedback.sendClientMessage("puzzler: mine $coordinates")
            PopupManager.banner("Puzzler", "Mine $coordinates", tag = "mining_suite_puzzler")
        }
    }

    private fun raffleActive(): Boolean =
        enabled && GsmMod.skyBlock.island == SkyBlockIsland.DWARVEN_MINES && events.active?.name == MiningSuiteLogic.RAFFLE

    private fun tickRaffle() {
        val now = nowMs()
        events.expire(now)
        val active = events.active?.takeIf { raffleActive() }
        if (active == null) {
            raffle.end()
            return
        }
        if (!raffleWarning.value) return
        val secondsLeft = (active.at - now + 999) / 1_000
        if (raffle.warning(secondsLeft) == null) return
        ClientFeedback.sendTitle("raffle ends in ${secondsLeft}s", fadeIn = 0, stay = 30, fadeOut = 10)
        ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value())
    }

    private fun renderRaffleBox(event: WorldRenderEvent) {
        if (!raffleWaypoint.value || !raffleActive()) return
        val (x, y, z) = raffle.box ?: return
        MiningWaypointRender.render(event, listOf(MiningWaypointRender.Mark(WaypointParser.Position(x, y, z), "raffle box", RAFFLE_COLOR)),
            MiningWaypointRender.Style.BOX, beacon = false)
    }

    private fun renderPuzzler(event: WorldRenderEvent) {
        if (!puzzlerSolver.value || GsmMod.skyBlock.island != SkyBlockIsland.DWARVEN_MINES) return
        val target = puzzlerTarget ?: return
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitBlockBox(this, target.x, target.y, target.z, HudText.AQUA)
        }
    }

    private fun tickMonolith(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        if (GsmMod.skyBlock.island != SkyBlockIsland.DWARVEN_MINES || (!darkMonolith.value && !darkMonolithTitle.value)) {
            clearMonolith()
            return
        }
        monolithScanner.tick(level, player.chunkPosition(), { it.`is`(Blocks.DRAGON_EGG) }) { _, _, _ -> Unit }
        if (++ticks % MONOLITH_CHECK_INTERVAL != 0) return
        val visible = monolithScanner.highlights.keys.firstOrNull { canSee(player, it) }
        visibleMonolith = visible
        if (visible != null && visible != titledMonolith && darkMonolithTitle.value) {
            ClientFeedback.sendTitle("dark monolith")
            ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
        }
        if (visible != null) titledMonolith = visible
    }

    private fun canSee(player: LocalPlayer, block: BlockPos): Boolean {
        val eye = player.eyePosition
        val center = Vec3.atCenterOf(block)
        if (eye.distanceToSqr(center) > MONOLITH_RANGE * MONOLITH_RANGE) return false
        val hit = player.level().clip(ClipContext(eye, center, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
        return hit.type == HitResult.Type.MISS || hit.blockPos == block
    }

    private fun renderMonolith(event: WorldRenderEvent) {
        if (!darkMonolith.value) return
        val egg = visibleMonolith ?: return
        val level = Minecraft.getInstance().level ?: return
        if (!level.getBlockState(egg).`is`(Blocks.DRAGON_EGG)) return
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitBlockBox(this, egg.x, egg.y, egg.z, MONOLITH_COLOR, ColorUtil.withAlpha(MONOLITH_COLOR, 0x40))
        }
    }

    private fun clearMonolith() {
        if (visibleMonolith == null && monolithScanner.highlights.isEmpty()) return
        monolithScanner.clear()
        visibleMonolith = null
    }

    private fun forgeDisplay(preview: Boolean): HudContent? {
        val slots = if (preview) listOf(
            MiningSuiteLogic.ForgeSlot(1, "Refined Mithril", ForgeStatus.Running("1h 12m")),
            MiningSuiteLogic.ForgeSlot(2, "Gemstone Mixture", ForgeStatus.Ready),
        ) else forge.slots
        val perk = if (preview) "+50 Mining Fortune" else skymallPerk
        val now = nowMs()
        if (slots.isEmpty() && perk == null) return null
        return HudContent(buildList {
            if (slots.isNotEmpty()) addAll(HudText.lines(emptyList(), "Forge").lines)
            for (slot in slots) {
                val label = "${slot.number}) ${slot.item}"
                val row = when (val status = slot.status) {
                    ForgeStatus.Ready -> HudText.value(label, "Ready", HudText.GREEN)
                    is ForgeStatus.Running -> {
                        val remaining = if (preview) null else forgeDeadlines[slot.number]?.minus(now)
                        val display = remaining?.let { formatShortDuration((it.coerceAtLeast(0) + 999) / 1_000) } ?: status.remaining
                        HudText.value(label, display, HudText.YELLOW)
                    }
                }
                addAll(row.lines)
            }
            if (perk != null) addAll(HudText.value("Sky Mall", perk, HudText.AQUA).lines)
        })
    }

    private fun nucleusDisplay(preview: Boolean): HudContent? {
        if (!preview && GsmMod.skyBlock.island != SkyBlockIsland.CRYSTAL_HOLLOWS) return null
        return HudContent(buildList {
            addAll(HudText.lines(emptyList(), "Crystal Nucleus").lines)
            for (crystal in Crystal.entries) {
                val status = if (preview) CrystalStatus.entries[crystal.ordinal % CrystalStatus.entries.size] else nucleus.status(crystal)
                val color = when (status) {
                    CrystalStatus.NOT_FOUND -> HudText.RED
                    CrystalStatus.FOUND -> HudText.YELLOW
                    CrystalStatus.PLACED -> HudText.GREEN
                }
                addAll(HudText.value(crystal.label, status.label, color).lines)
            }
            if (nucleusProfit.value) addAll(nucleusProfitLines(preview))
        })
    }

    private fun nucleusProfitLines(preview: Boolean): List<HudLine> {
        val lines = if (preview) listOf("runs: 3", "loot: 12M", "cost: -3M", "profit: 9M (3M/run)") else nucleusRunLines()
        return lines.map(HudText::labelled)
    }

    private fun nucleusRunLines(): List<String> {
        val runs = nucleusRuns.runs
        if (runs == 0L) return emptyList()
        val payment = ProfessorPayment.entries.first { it.label == professorPayment.value }
        val loot = nucleusRuns.loot.value(MiningLoot::unitPrice)
        val cost = nucleusRuns.cost(payment, MiningLoot::costPrice)
        val profit = loot.total - cost
        return listOf(
            "runs: $runs",
            "loot: ${formatCoins(loot.total)}" + if (loot.unpriced > 0) " (${loot.unpriced} unpriced)" else "",
            "cost: -${formatCoins(cost)}",
            "profit: ${formatCoins(profit)} (${formatCoins(profit / runs)}/run)",
        )
    }

    private fun powderDisplay(): List<String> {
        if (!powder.hasActivity && chestRewards.chests == 0L) return emptyList()
        val now = nowMs()
        return buildList {
            for (type in Powder.entries) {
                val gain = formatCoins(powder.gained(type).toDouble())
                val rate = powder.hourlyRate(type, now)?.let { "${formatCoins(it)}/hr" } ?: "-"
                add("${type.label}: +$gain ($rate)")
            }
            add("Chests opened: ${powder.chestsOpened}")
            if (chestRewards.chests == 0L) return@buildList
            for (type in Powder.entries) {
                val each = chestRewards.perChest(type)?.takeIf { it > 0 } ?: continue
                add("per chest: ${formatCoins(each.toDouble())} ${type.label.lowercase()}")
            }
            val value = chestRewards.loot.value(MiningLoot::unitPrice).total
            val rate = powder.hourly(value, now)?.let { " (${formatCoins(it)}/hr)" }.orEmpty()
            add("chest loot: ${formatCoins(value)}$rate")
            for ((name, count) in chestRewards.loot.mostValuable(chestLootRows.value.toInt(), MiningLoot::unitPrice)) {
                add("${name.lowercase()}: ${formatCoins(count.toDouble())}")
            }
        }
    }

    private fun eventDisplay(): List<String> {
        val now = nowMs()
        events.expire(now)
        return buildList {
            events.active?.let { add("${it.name.lowercase()}: ${formatDuration(it.at - now + 999)} left") }
            events.upcoming?.let { add("next: ${it.name.lowercase()} in ${formatDuration(it.at - now + 999)}") }
        }
    }

    private fun leaveWorld() {
        puzzlerTarget = null
        monolithScanner.clear()
        visibleMonolith = null
        titledMonolith = null
        ticks = 0
        forge.clear()
        forgeDeadlines = emptyMap()
        skymallPerk = null
        nucleus.clear()
        nucleusRuns.leaveWorld()
        chestRewards.leaveWorld()
        events.clear()
        raffle.end()
        powder.leaveWorld(nowMs())
    }

    private fun clear() {
        leaveWorld()
        powder.reset(nowMs())
        chestRewards.reset()
        nucleusRuns.reset()
    }

    private const val MONOLITH_CHECK_INTERVAL = 10
    private const val MONOLITH_RANGE = 48.0
    private const val MONOLITH_COLOR = 0xFFAA00AA.toInt()
    private const val RAFFLE_COLOR = 0xFFFFAA00.toInt()
    private const val GHAST_COLOR = 0xFFFF5555.toInt()
}
