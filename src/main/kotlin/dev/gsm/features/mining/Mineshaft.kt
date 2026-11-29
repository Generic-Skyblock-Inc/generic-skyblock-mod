package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.mining.MineshaftLogic.CorpseType
import dev.gsm.features.mining.MineshaftLogic.ShaftType
import dev.gsm.features.mining.MiningWaypointRender.Mark
import dev.gsm.features.overlay.StorageProfileSelector
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import org.slf4j.LoggerFactory
import java.io.IOException

internal object Mineshaft : Feature(
    "mineshaft", "Glacite Mineshaft", "shaft type and corpse finder", Category.MINING,
    setOf(SkyBlockIsland.MINESHAFT),
) {
    private val hud = group(DISPLAY) {
        hud("mineshaft_hud", "Mineshaft HUD", HudBounds(x = 8f, y = 180f), listOf(
            "Shaft: Vanguard",
            "Time: 02:41",
            "Lapis: 1/2 looted",
            "Vanguard: 0/1 looted",
            "Skeleton Key: 1/1",
            "Since Vanguard: 0",
            "Vanguard shafts: 3",
            "Total shafts: 150",
        ))
    }
    private val showStats = group(STATS) { toggle("show_stats", "Show shaft stats", true).describedAs("saved per profile") }
    private val announceType = group(ALERTS) { toggle("announce_type", "Say shaft type in chat", true) }
    private val titleTypes = group(ALERTS) {
        multiSelect("title_types", "Title for shafts", ShaftType.entries.map(ShaftType::label), setOf(ShaftType.VANGUARD.label))
    }
    private val corpseWaypoints = group(CORPSES) {
        toggle("corpse_waypoints", "Corpse waypoints", true).describedAs("marks corpses once youve seen them")
    }
    private val corpseChat = group(CORPSES) { toggle("corpse_chat", "Say found corpses in chat", true) }
    private val beacon = group(CORPSES) { toggle("beacon", "Beacon line") }

    private val logger = LoggerFactory.getLogger(Mineshaft::class.java)
    private val locator = MineshaftLogic.CorpseLocator()
    private val profiles = StorageProfileSelector()
    private var profile: String? = null
    private var statsKey: String? = null
    private var stats: ShaftStatsStore? = null
    private var counted = false
    private var shaft: ShaftType? = null
    private var enteredAt: Long? = null
    private var ticks = 0

    @Volatile
    private var marks = emptyList<Mark>()

    init {
        group(STATS) { action("reset_stats", "Reset shaft stats", ::resetStats).describedAs("for the current profile") }
        GsmMod.events.subscribe<ChatMessageEvent>(enabledCheck = { enabled }) { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let(::changeProfile)
        }
        GsmMod.events.subscribe<TabListUpdateEvent>(enabledCheck = { enabled }) { event ->
            profiles.tab(event.lines)?.let(::changeProfile)
        }
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event.plain) }
        listen<WorldRenderEvent>(GsmMod.events) { event ->
            if (corpseWaypoints.value) MiningWaypointRender.render(event, marks, MiningWaypointRender.Style.BOX, beacon.value)
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            profiles.worldChanged()
            clear()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            changeProfile(null)
            clear()
        }
        HudManager.registerTextHud(this, hud, "Mineshaft", ::hudLines)
    }

    override fun onDisable() = clear()

    private fun onTick(event: ClientTickEvent) {
        if (enteredAt == null) enteredAt = nowMs()
        if (shaft == null) MineshaftLogic.shaftType(GsmMod.skyBlock.scoreboardLines)?.let(::detected)
        if (!counted) countShaft()
        val player = event.client.player ?: return
        if (++ticks % SCAN_INTERVAL == 0) scanCorpses(event.client, player)
        if (locator.all.any { !it.seen }) markSeen(player)
    }

    private fun detected(type: ShaftType) {
        shaft = type
        if (announceType.value) ClientFeedback.sendClientMessage("Mineshaft: ${type.label}")
        if (type.label in titleTypes.value) {
            ClientFeedback.sendTitle(type.label, "Mineshaft")
            ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
        }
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
            stats = ShaftStatsStore(FabricLoader.getInstance().configDir.resolve("gsm/mineshaft").resolve(uuid.toString()).resolve("$name.json"))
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
            ClientFeedback.sendClientMessage("Mineshaft stats not loaded yet, nothing reset")
            return
        }
        store.stats.clear()
        saveStats(store)
        ClientFeedback.sendClientMessage("Mineshaft stats reset for $profile")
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
            if (corpseChat.value) ClientFeedback.sendClientMessage("Found a ${corpse.type.label} corpse at ${corpse.position}")
        }
        if (changed) refreshMarks()
    }

    private fun onChat(raw: String) {
        val type = MineshaftLogic.lootedCorpse(raw) ?: return
        val block = Minecraft.getInstance().player?.blockPosition() ?: return
        if (locator.loot(type, Position(block.x, block.y, block.z)) != null) refreshMarks()
    }

    private fun refreshMarks() {
        marks = locator.all.filter { it.seen && !it.looted }.map { Mark(it.position, "${it.type.label} Corpse", it.type.color) }
    }

    private fun hudLines(): List<String> {
        val started = enteredAt ?: return emptyList()
        val corpses = MineshaftLogic.frozenCorpses(GsmMod.skyBlock.tabLines)
        return buildList {
            add("Shaft: ${shaft?.label ?: "Unknown"}")
            add("Time: ${formatDuration(nowMs() - started)}")
            for ((type, statuses) in corpses.groupBy { it.type }) {
                add("${type.label}: ${statuses.count { it.looted }}/${statuses.size} looted")
            }
            val held = heldKeys()
            for ((type, needed) in MineshaftLogic.keysNeeded(corpses)) {
                add("${type.keyLabel}: ${held[type] ?: 0}/$needed")
            }
            val counts = stats?.takeIf { showStats.value && it.readable }?.stats ?: return@buildList
            add("Since Vanguard: ${counts.sinceVanguard}")
            shaft?.let { add("${it.label} shafts: ${counts.entered(it)}") }
            add("Total shafts: ${counts.total}")
        }
    }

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
        shaft = null
        counted = false
        enteredAt = null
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
