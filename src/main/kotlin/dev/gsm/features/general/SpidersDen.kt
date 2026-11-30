package dev.gsm.features.general

import dev.gsm.GsmMod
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
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.general.SpidersDenLogic.RelicChat
import dev.gsm.features.overlay.StorageProfileSelector
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.stripFormatting
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.gizmos.GizmoPrimitives
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory
import java.io.IOException

internal object SpidersDen : Feature(
    "spiders_den", "spiders den", "relic waypoints and arachne altar", Category.GENERAL,
    setOf(SkyBlockIsland.SPIDERS_DEN),
) {
    private val relicWaypoints = group("relics") { toggle("relic_waypoints", "relic waypoints", true) }
    private val showFoundRelics = group("relics") { toggle("show_found_relics", "show found relics") }
    private val arachneAltar = group("arachne") {
        toggle("arachne_altar", "arachne altar waypoint", true).describedAs("shows the altar once someone places a calling")
    }
    private val denHud = group("hud") {
        hud("spiders_den_hud", "spiders den", HudBounds(x = 8f, y = 120f, anchor = HudAnchor.CENTER_LEFT),
            listOf("relics: 12/28", "arachne callings: 2/4", "[Lv500] Arachne 17.6M/20M❤"))
    }

    private val logger = LoggerFactory.getLogger("GSM Spider's Den")
    private val graph = SkyHanniRepo.constant("island_graphs/SPIDER_DEN", SpidersDenLogic::parseGraph)
    private val foundFile by lazy { FoundRelicsFile(FabricLoader.getInstance().configDir.resolve("gsm/spiders-den-relics.json")) }
    private val profiles = StorageProfileSelector()
    private val altar = ArachneAltar()
    private var profileName: String? = null
    private var unreadable = false
    private var found: FoundRelics? = null
    private var arachneHealth: String? = null
    private var ticks = 0

    init {
        group("relics") { action("reset_relics", "reset found relics") { resetRelics() } }
        GsmMod.events.subscribe<TabListUpdateEvent> { event -> profiles.tab(event.lines)?.let(::profileChanged) }
        GsmMod.events.subscribe<ChatMessageEvent> { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let(::profileChanged)
        }
        listen<ChatMessageEvent>(GsmMod.events) { if (!it.actionbar) onChat(it.plain) }
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> {
            profiles.worldChanged()
            leaveWorld()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            profiles.worldChanged()
            profileName = null
            leaveWorld()
        }
        HudManager.registerTextHud(this, denHud, ::hudLines)
    }

    override fun onDisable() = leaveWorld()

    private fun leaveWorld() {
        altar.clear()
        arachneHealth = null
        ticks = 0
    }

    private fun profileKey(): String? {
        val name = profileName ?: return null
        val player = Minecraft.getInstance().player ?: return null
        return "${player.uuid}/$name"
    }

    private fun profileChanged(name: String) {
        profileName = name
        val key = profileKey() ?: return
        val current = found ?: return
        if (current.adopt(key)) save(current)
    }

    private fun relics(): List<RelicSpot> = graph.value?.relics.orEmpty()

    private fun onChat(line: String) {
        if (arachneAltar.value) altar.chat(line)
        if (!relicWaypoints.value) return
        val relicChat = SpidersDenLogic.relicChat(line) ?: return
        val player = Minecraft.getInstance().player ?: return
        val spots = when (relicChat) {
            RelicChat.AllFound -> relics()
            RelicChat.Found, RelicChat.AlreadyFound -> listOfNotNull(SpidersDenLogic.nearestRelic(relics(), player.x, player.y, player.z))
        }
        if (spots.isEmpty()) return
        val current = loadedFound() ?: return
        if (current.mark(profileKey(), spots)) save(current)
    }

    private fun onTick(event: ClientTickEvent) {
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        if (++ticks % NAMEPLATE_SCAN_TICKS != 0) return
        arachneHealth = if (altar.summoning) scanArachne(level, player) else null
    }

    private fun scanArachne(level: ClientLevel, player: LocalPlayer): String? {
        val area = AABB.ofSize(player.position(), ARACHNE_SCAN_RANGE * 2, ARACHNE_SCAN_RANGE * 2, ARACHNE_SCAN_RANGE * 2)
        return level.getEntitiesOfClass(ArmorStand::class.java, area) {
            it.isAlive && it.hasCustomName() && SpidersDenLogic.isArachneNameplate(it.name.string) && player.hasLineOfSight(it)
        }.minByOrNull { it.distanceToSqr(player) }?.let { stripFormatting(it.name.string).trim() }
    }

    private fun hudLines(): List<String> = buildList {
        val all = relics()
        if (relicWaypoints.value && all.isNotEmpty()) {
            val foundCount = loadedFound()?.found(profileKey())?.count { it in all } ?: 0
            add("relics: $foundCount/${all.size}")
        }
        if (arachneAltar.value && altar.summoning) {
            val callings = altar.callings
            when {
                altar.spawned -> Unit
                callings != null -> add("arachne callings: $callings/4")
                else -> add("arachne: awakening")
            }
        }
        arachneHealth?.let(::add)
    }

    private fun render(event: WorldRenderEvent) {
        val den = graph.value ?: return
        val foundSpots = if (relicWaypoints.value) loadedFound()?.found(profileKey()).orEmpty() else emptySet()
        val shownRelics = if (relicWaypoints.value) den.relics.filter { showFoundRelics.value || it !in foundSpots } else emptyList()
        val altarSpot = den.arachneAltar?.takeIf { arachneAltar.value && altar.summoning && !altar.spawned }
        if (shownRelics.isEmpty() && altarSpot == null) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for (relic in shownRelics) {
                val color = if (relic in foundSpots) FOUND_COLOR else RELIC_COLOR
                mark(this, camera, relic, if (relic in foundSpots) "found relic" else "relic", color)
            }
            if (altarSpot != null) mark(this, camera, altarSpot, "arachne altar", ALTAR_COLOR)
        }
    }

    private fun mark(primitives: GizmoPrimitives, camera: Vec3, spot: RelicSpot, label: String, color: Int) {
        WorldRenderUtil.emitBlockBox(primitives, spot.x, spot.y, spot.z, color, ColorUtil.withAlpha(color, 0x30))
        WorldRenderUtil.emitDistanceText(primitives, camera, spot.x + 0.5, spot.y + 1.5, spot.z + 0.5, label, color)
    }

    private fun loadedFound(): FoundRelics? {
        found?.let { return it }
        if (unreadable) return null
        return try {
            FoundRelics(foundFile.load()).also { found = it }
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read found relics", error)
            unreadable = true
            null
        }
    }

    private fun resetRelics() {
        val current = loadedFound() ?: return
        if (current.reset(profileKey())) save(current)
    }

    private fun save(current: FoundRelics) {
        try {
            foundFile.save(current.all)
        } catch (error: IOException) {
            logger.warn("Could not save found relics", error)
        }
    }

    private const val NAMEPLATE_SCAN_TICKS = 10
    private const val ARACHNE_SCAN_RANGE = 48.0
    private const val RELIC_COLOR = 0xFF72F552.toInt()
    private const val FOUND_COLOR = 0xFF777777.toInt()
    private const val ALTAR_COLOR = 0xFFFF5555.toInt()
}
