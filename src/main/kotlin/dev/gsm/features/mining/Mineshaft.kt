package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.inventory.StorageProfileSelector
import dev.gsm.features.mining.MineshaftLogic.CorpseType
import dev.gsm.features.mining.MineshaftLogic.ShaftType
import dev.gsm.features.mining.MiningSuiteLogic.Powder
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ChatMessageFormat
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WaypointMarks
import dev.gsm.util.WaypointMarks.Mark
import dev.gsm.util.cleanText
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import org.slf4j.LoggerFactory
import java.io.IOException

@GsmFeature
internal object Mineshaft : Feature(
    "mineshaft", "Glacite Mineshaft", "shaft type and corpse finder", Category.MINING,
    setOf(SkyBlockIsland.GLACITE_TUNNELS, SkyBlockIsland.MINESHAFT), defaultEnabled = true,
) {
    private val showHud = group(DISPLAY) { toggle("show_hud", "Mineshaft HUD", true) }
    private val hud = group(DISPLAY) {
        hud("mineshaft_hud", "Mineshaft HUD", HudBounds(x = 8f, y = 38f), listOf(
            "shaft: vanguard",
            "time: 00:41",
            "cave-in: 00:19",
            "lapis: 1/2 looted",
            "vanguard: 0/1 looted",
            "skeleton key: 1/1",
            "since vanguard: 0",
            "vanguard shafts: 3",
            "total shafts: 150",
        ), toggle = showHud)
    }
    private val showProfitHud = group(CORPSES) { toggle("show_profit_hud", "Corpse Profit HUD", true) }
    private val profitHud = group(CORPSES) {
        hud("corpse_profit", "Corpse Profit", HudBounds(x = -8f, y = 148f, anchor = HudAnchor.TOP_RIGHT), listOf(
            "corpses: 6 (3 lapis, 2 umber, 1 vanguard)",
            "loot: 4.2M",
            "keys: -1.1M (3 used)",
            "profit: 3.1M",
            "glacite powder: 12.4K",
        ), toggle = showProfitHud)
    }
    private val showStats = group(STATS) {
        toggle("show_stats", "Show Shaft Stats", true, visibleWhen = { showHud.value }).describedAs("saved per profile")
    }
    private val pityCounterEnabled = group(STATS) {
        toggle("pity_counter", "2000 Pity Spawn Counter", true, visibleWhen = { showHud.value })
    }
    private val pityTypes = group(STATS) {
        multiSelect(
            "pity_types", "Shafts Since", ShaftType.entries.map(ShaftType::label), setOf(ShaftType.VANGUARD.label),
            visibleWhen = { showHud.value && showStats.value },
        )
    }
    private val portalAlert = group(ALERTS) { toggle("mineshaft_alert", "Mineshaft Alert") }
    private val announceType = group(ALERTS) { toggle("announce_type", "Say Shaft Type in Chat", true) }
    private val shareShaft = group(ALERTS) { toggle("share_shaft", "Party Share Shaft Link", true) }
    private val missingKeysAlert = group(ALERTS) { toggle("missing_keys_alert", "Missing Keys Alert", true) }
    private val titleTypes = group(ALERTS) {
        multiSelect("title_types", "Title for Shafts", ShaftType.entries.map(ShaftType::label), setOf(ShaftType.VANGUARD.label))
    }
    private val corpseWaypoints = group(CORPSES) {
        toggle("corpse_waypoints", "Corpse Waypoints", true).describedAs("marks corpses once youve seen them")
    }
    private val corpseChat = group(CORPSES) {
        toggle("corpse_chat", "Corpse Share Links", true).describedAs("prefills party chat with the coords")
    }
    private val beacon = group(CORPSES) { toggle("beacon", "Beacon Line", visibleWhen = { corpseWaypoints.value }) }

    private val logger = LoggerFactory.getLogger(Mineshaft::class.java)
    private val locator = MineshaftLogic.CorpseLocator()
    private val corpseProfit = MineshaftLogic.CorpseProfit()
    private val profiles = StorageProfileSelector()
    private var profile: String? = null
    private var statsKey: String? = null
    private var stats: ShaftStatsStore? = null
    private var counted = false
    private var missingKeysWarned = false
    private var shaft: ShaftType? = null
    private val entrance = MineshaftEntranceTimer()
    private var ticks = 0

    @Volatile
    private var marks = emptyList<Mark>()

    init {
        group(STATS) { action("reset_stats", "Reset Shaft Stats", ::resetStats).describedAs("for the current profile") }
        group(CORPSES) { action("reset_corpse_profit", "Reset Corpse Profit") { corpseProfit.reset() } }
        GsmMod.events.subscribe<ChatMessageEvent>(enabledCheck = { enabled }) { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let(::changeProfile)
        }
        GsmMod.events.subscribe<TabListUpdateEvent>(enabledCheck = { enabled }) { event ->
            profiles.tab(event.lines)?.let(::changeProfile)
        }
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = { enabled }, handler = ::onTick)
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && MiningParsers.isMineshaftSpawn(event.plain)) {
                if (portalAlert.value) {
                    ClientFeedback.sendTitle("glacite mineshaft", "", ChatFormatting.AQUA)
                    ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
                }
                ClientFeedback.sendComponent(warpPartyMessage())
            }
        }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event.plain) }
        listen<WorldRenderEvent>(GsmMod.events) { event ->
            if (GsmMod.skyBlock.island == SkyBlockIsland.MINESHAFT && corpseWaypoints.value) {
                WaypointMarks.render(event, marks, WaypointMarks.Style.BOX, beacon.value)
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            profiles.worldChanged()
            entrance.worldChanged()
            clear()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            changeProfile(null)
            entrance.reset()
            clear()
            corpseProfit.reset()
        }
        HudManager.registerLineHud(this, hud, "Mineshaft", preview = ::previewLines, lines = ::hudLines)
        HudManager.registerLineHud(
            this, profitHud, "Corpse profit", islands = setOf(SkyBlockIsland.MINESHAFT), preview = ::previewProfitLines, lines = ::profitLines,
        )
    }

    override fun onDisable() {
        entrance.reset()
        clear()
        corpseProfit.reset()
    }

    private fun onTick(event: ClientTickEvent) {
        val island = GsmMod.skyBlock.island
        if (island != SkyBlockIsland.MINESHAFT) {
            if (island != SkyBlockIsland.GLACITE_TUNNELS && island != SkyBlockIsland.UNKNOWN) entrance.reset()
            return
        }
        entrance.enter(nowMs())
        if (shaft == null) MineshaftLogic.shaftType(GsmMod.skyBlock.scoreboardLines)?.let(::detected)
        if (!counted) countShaft()
        if (missingKeysAlert.value && !missingKeysWarned) checkMissingKeys()
        val player = event.client.player ?: return
        if (++ticks % SCAN_INTERVAL == 0) scanCorpses(event.client, player)
        if (locator.all.any { !it.seen }) markSeen(player)
    }

    private fun detected(type: ShaftType) {
        shaft = type
        if (announceType.value) ClientFeedback.sendClientMessage("mineshaft: ${type.label.lowercase()}")
        if (shareShaft.value) {
            ClientFeedback.prefillChat("share ${type.label.lowercase()} shaft to party", "/pc Mineshaft: ${type.label}")
        }
        if (type.label in titleTypes.value) {
            ClientFeedback.sendTitle(type.label, "mineshaft", ChatFormatting.AQUA)
            ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
        }
    }

    private fun checkMissingKeys() {
        val needed = MineshaftLogic.keysNeeded(MineshaftLogic.frozenCorpses(GsmMod.skyBlock.tabLines))
        if (needed.isEmpty()) return
        val held = heldKeys()
        val missing = needed.mapNotNull { (type, req) ->
            val short = req - (held[type] ?: 0)
            if (short > 0) "${short}x ${type.keyLabel?.lowercase()}" else null
        }
        missingKeysWarned = true
        if (missing.isEmpty()) return
        PopupManager.toast("missing shaft keys", missing.joinToString(", "), HudText.RED)
        ClientFeedback.sendClientMessage("missing keys: ${missing.joinToString(", ")}")
    }

    private fun countShaft() {
        val type = shaft ?: return
        val store = profileStats() ?: return
        counted = true
        if (!loadStats(store)) return
        if (store.stats.record(type, MineshaftLogic.instanceId(GsmMod.skyBlock.scoreboardLines))) saveStats(store)
    }

    private fun changeProfile(name: String?) {
        if (profile == name) return
        profile = name
        statsKey = null
        stats = null
    }

    private fun profileStats(): ShaftStatsStore? {
        val name = profile ?: return null
        val uuid = Minecraft.getInstance().player?.uuid ?: return null
        val key = "$uuid/$name"
        if (statsKey != key) {
            statsKey = key
            stats = ShaftStatsStore(GsmPaths.default, uuid, name)
        }
        return stats
    }

    private fun loadStats(store: ShaftStatsStore): Boolean {
        val error = store.load()
        if (error != null) {
            if (store.readable) logger.warn("Mineshaft stats were corrupt, starting fresh", error)
            else logger.warn("Could not read mineshaft stats, not saving them until they load", error)
        }
        return store.readable
    }

    private fun saveStats(store: ShaftStatsStore) {
        try {
            store.save()
        } catch (error: IOException) {
            logger.warn("Could not save mineshaft stats", error)
        }
    }

    private fun resetStats() {
        val store = profileStats()
        if (store == null || !loadStats(store)) {
            ClientFeedback.sendClientMessage("mineshaft stats not loaded yet, nothing reset")
            return
        }
        store.stats.clear()
        saveStats(store)
        ClientFeedback.sendClientMessage("mineshaft stats reset for $profile")
    }

    private fun scanCorpses(client: Minecraft, player: LocalPlayer) {
        val level = client.level ?: return
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(SCAN_RADIUS)) {
            !it.hasCustomName() && !it.isInvisible && !it.showBasePlate()
        }
        for (stand in stands) {
            val type = MineshaftLogic.corpseForHelmet(SkyBlockItemUtil.metadata(stand.getItemBySlot(EquipmentSlot.HEAD)).id) ?: continue
            val block = stand.blockPosition().above()
            locator.track(stand.id, type, Position(block.x, block.y, block.z))
        }
    }

    private fun markSeen(player: LocalPlayer) {
        val level = player.level()
        var changed = false
        for (corpse in locator.all) {
            if (corpse.seen) continue
            val stand = level.getEntity(corpse.id) ?: continue
            if (!player.hasLineOfSight(stand)) continue
            corpse.seen = true
            changed = true
            if (corpseChat.value) shareButton(corpse)
        }
        if (changed) refreshMarks()
    }

    private fun shareButton(corpse: MineshaftLogic.Corpse) {
        val (x, y, z) = corpse.position
        ClientFeedback.prefillChat(
            "${corpse.type.label.lowercase()} corpse at ${ChatMessageFormat.coords(x, y, z)}, click to share",
            MineshaftLogic.shareCommand(corpse.type, corpse.position),
        )
    }

    private fun warpPartyMessage(): Component {
        val chip = Component.empty().withStyle { style ->
            style.withClickEvent(ClickEvent.RunCommand("/p warp"))
                .withHoverEvent(HoverEvent.ShowText(Component.literal("/p warp")))
        }
            .append(Component.literal("[").withStyle(ChatFormatting.YELLOW))
            .append(Component.literal("Warp Party").withStyle { it.withColor(ChatFormatting.GOLD).withUnderlined(true) })
            .append(Component.literal("]").withStyle(ChatFormatting.YELLOW))
        return ClientFeedback.chatMessage("mineshaft portal spawned ").append(chip)
    }

    private fun onChat(raw: String) {
        entrance.chat(raw, nowMs())
        if (GsmMod.skyBlock.island != SkyBlockIsland.MINESHAFT) return
        corpseProfit.chat(raw)
        if (corpseWaypoints.value) {
            MineshaftLogic.parsePartyCorpse(raw)?.let { shared ->
                locator.trackShared(shared.type, shared.position)
                refreshMarks()
            }
        }
        val type = MineshaftLogic.lootedCorpse(raw) ?: return
        val block = Minecraft.getInstance().player?.blockPosition() ?: return
        if (locator.loot(type, Position(block.x, block.y, block.z)) != null) refreshMarks()
    }

    private fun refreshMarks() {
        marks = locator.all.filter { it.seen && !it.looted }.map { Mark(it.position, "${it.type.label} Corpse", it.type.color) }
    }

    private fun hudLines(): List<HudLine> {
        val now = nowMs()
        val caveIn = entrance.remaining(now)
        if (GsmMod.skyBlock.island == SkyBlockIsland.GLACITE_TUNNELS) {
            return buildList {
                if (caveIn != null && caveIn > 0) add(caveInLine(caveIn))
                if (pityCounterEnabled.value) add(pityLine(MineshaftLogic.pity(GsmMod.skyBlock.tabLines)))
            }
        }
        val started = entrance.enteredAt ?: return emptyList()
        val corpses = MineshaftLogic.frozenCorpses(GsmMod.skyBlock.tabLines)
        return buildList {
            add(shaftLine(shaft))
            add(HudText.line("time", formatDuration(now - started)))
            caveIn?.let { add(caveInLine(it)) }
            for ((type, statuses) in corpses.groupBy { it.type }) add(corpseLine(type, statuses.count { it.looted }, statuses.size))
            val held = heldKeys()
            for ((type, needed) in MineshaftLogic.keysNeeded(corpses)) add(keyLine(type, held[type] ?: 0, needed))
            val counts = stats?.takeIf { showStats.value && it.readable }?.stats ?: return@buildList
            for (type in ShaftType.entries) {
                if (type.label !in pityTypes.value) continue
                add(sinceLine(type, counts.since(type)))
            }
            shaft?.let { add(HudText.line("${it.label.lowercase()} shafts", counts.entered(it).toString())) }
            add(HudText.line("total shafts", counts.total.toString()))
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        shaftLine(ShaftType.VANGUARD),
        HudText.line("time", "00:41"),
        caveInLine(18_001),
        corpseLine(CorpseType.LAPIS, 1, 2),
        corpseLine(CorpseType.VANGUARD, 0, 1),
        keyLine(CorpseType.VANGUARD, 1, 1),
        sinceLine(ShaftType.VANGUARD, 0),
        HudText.line("vanguard shafts", "3"),
        HudText.line("total shafts", "150"),
    )

    private fun shaftLine(type: ShaftType?): HudLine =
        if (type == null) HudText.line("shaft", "unknown", HudText.MUTED) else HudText.line("shaft", type.label.lowercase(), HudText.AQUA)

    private fun pityLine(pity: MineshaftLogic.Pity?): HudLine =
        if (pity == null) HudText.line("shaft pity", "tab widget off", HudText.MUTED)
        else HudText.line("shaft pity", "${pity.progress}/${pity.cap}", HudText.AQUA)

    private fun caveInLine(remaining: Long): HudLine =
        if (remaining > 0) HudText.line("cave-in", formatDuration(remaining + 999), HudText.AQUA)
        else HudText.line("cave-in", "caved in", HudText.BAD)

    private fun corpseLine(type: CorpseType, looted: Int, total: Int): HudLine = HudLine(listOf(
        HudSpan(type.label.lowercase(), type.color),
        HudSpan(": ", HudText.LABEL),
        HudSpan("$looted/$total looted", HudText.progressColor(looted, total)),
    ))

    private fun keyLine(type: CorpseType, held: Int, needed: Int): HudLine =
        HudText.line("${type.keyLabel?.lowercase()}", "$held/$needed", if (held >= needed) HudText.GOOD else HudText.BAD)

    private fun sinceLine(type: ShaftType, count: Int?): HudLine =
        HudText.line("since ${type.label.lowercase()}", count?.toString() ?: "?", if (count == null) HudText.MUTED else HudText.VALUE)

    private fun profitLines(): List<HudLine> {
        if (GsmMod.skyBlock.island != SkyBlockIsland.MINESHAFT || corpseProfit.corpses == 0L) return emptyList()
        val loot = corpseProfit.loot.value(MiningLoot::unitPrice)
        val keys = corpseProfit.keyCost(MiningLoot::costPrice)
        val used = CorpseType.entries.sumOf(corpseProfit::keysUsed)
        val types = CorpseType.entries.filter { corpseProfit.looted(it) > 0 }
            .joinToString { "${corpseProfit.looted(it)} ${it.label.lowercase()}" }
        return buildList {
            add(corpsesLine(corpseProfit.corpses, types))
            add(MiningProfitLines.loot(loot.total, loot.unpriced))
            if (used > 0) add(MiningProfitLines.cost("keys", keys, "$used used"))
            add(MiningProfitLines.profit(loot.total - keys))
            val powder = corpseProfit.loot.powder(Powder.GLACITE)
            if (powder > 0) add(MiningProfitLines.glacitePowder(powder))
        }
    }

    private fun previewProfitLines(): List<HudLine> = listOf(
        corpsesLine(6, "3 lapis, 2 umber, 1 vanguard"),
        MiningProfitLines.loot(4_200_000.0, 0),
        MiningProfitLines.cost("keys", 1_100_000.0, "3 used"),
        MiningProfitLines.profit(3_100_000.0),
        MiningProfitLines.glacitePowder(12_400),
    )

    private fun corpsesLine(corpses: Long, types: String): HudLine =
        HudLine(HudText.line("corpses", corpses.toString(), HudText.AQUA).spans + HudSpan(" ($types)", HudText.MUTED))

    private fun heldKeys(): Map<CorpseType, Int> {
        val player = Minecraft.getInstance().player ?: return emptyMap()
        val counts = mutableMapOf<CorpseType, Int>()
        for (stack in player.inventory.nonEquipmentItems) {
            val id = SkyBlockItemUtil.metadata(stack).id ?: continue
            val type = CorpseType.entries.firstOrNull { it.keyId == id } ?: continue
            counts[type] = (counts[type] ?: 0) + stack.count
        }
        return counts
    }

    private fun clear() {
        locator.clear()
        corpseProfit.leaveWorld()
        shaft = null
        counted = false
        missingKeysWarned = false
        ticks = 0
        marks = emptyList()
    }

    private const val DISPLAY = "Display"
    private const val ALERTS = "Alerts"
    private const val CORPSES = "Corpses"
    private const val STATS = "Stats"
    private const val SCAN_INTERVAL = 10
    private const val SCAN_RADIUS = 96.0
}

internal class MineshaftEntranceTimer {
    private var portalOpenedAt: Long? = null
    private var closed = false
    var enteredAt: Long? = null
        private set

    fun chat(raw: String, now: Long) {
        val line = cleanText(raw)
        when {
            line == "WOW! You found a Glacite Mineshaft portal!" -> {
                portalOpenedAt = now
                closed = false
            }
            line.startsWith("The mineshaft entrance has caved in...") -> closed = true
        }
    }

    fun enter(now: Long) {
        if (enteredAt == null) enteredAt = now
    }

    fun remaining(now: Long): Long? =
        if (closed) 0 else (portalOpenedAt ?: enteredAt)?.let { MineshaftLogic.caveInLeft(it, now) }

    fun worldChanged() {
        if (enteredAt != null) reset()
    }

    fun reset() {
        portalOpenedAt = null
        enteredAt = null
        closed = false
    }
}
