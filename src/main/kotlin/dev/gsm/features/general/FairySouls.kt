package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.repo.NeuCoordinate
import dev.gsm.core.repo.NeuRepo
import dev.gsm.features.overlay.StorageProfileSelector
import dev.gsm.features.render.IslandModes
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.Minecraft
import net.minecraft.util.ARGB
import org.slf4j.LoggerFactory
import java.io.IOException

internal object FairySouls : Feature(
    "fairy_souls", "Fairy Souls", "marks fairy souls you havent found", Category.GENERAL,
) {
    private val showFound = toggle("show_found", "Show found souls")
    private val missingColor = color("missing_color", "Missing color", 0xFFB000FF.toInt())
    private val foundColor = color("found_color", "Found color", 0xFF55FF55.toInt())
    private val maxDistance = slider("max_distance", "Render distance", 160.0, 16.0..512.0)
    private val logger = LoggerFactory.getLogger(FairySouls::class.java)
    private val soulsDir by lazy { GsmPaths.default.run { resolveDir(fairySoulsDir) } }
    private val profiles = StorageProfileSelector()
    private var profile: String? = null
    private var loadedKey: String? = null
    private var loadedStore: FairySoulStore? = null

    @Volatile
    private var book: FairySoulBook? = null

    init {
        action("mark_nearest_found", "Mark nearest found") { markNearest(asFound = true) }
        action("mark_nearest_missing", "Mark nearest missing") { markNearest(asFound = false) }
        action("mark_island_found", "Mark island found") { markIsland(asFound = true) }
        action("reset_island", "Reset island") { markIsland(asFound = false) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && FairySoulsLogic.isCollect(event.plain)) markNearest(asFound = true, quiet = true)
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<TabListUpdateEvent> { profiles.tab(it.lines)?.let(::changeProfile) }
        GsmMod.events.subscribe<ChatMessageEvent> { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let(::changeProfile)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { profiles.worldChanged() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            profile = null
            forget()
        }
    }

    private fun changeProfile(name: String) {
        if (profile == name) return
        profile = name
        forget()
    }

    private fun forget() {
        loadedKey = null
        loadedStore = null
        book = null
    }

    private fun islandSouls(): Pair<String, List<NeuCoordinate>>? {
        if (!GsmMod.skyBlock.inSkyBlock) return null
        val island = IslandModes.mode(GsmMod.skyBlock.island) ?: return null
        val souls = NeuRepo.index?.fairySouls?.get(island) ?: return null
        return island to souls
    }

    private fun loadedBook(): FairySoulBook? {
        val name = profile ?: return null
        val uuid = Minecraft.getInstance().player?.uuid ?: return null
        val key = "$uuid/$name"
        if (loadedKey == key) return book
        loadedKey = key
        loadedStore = null
        book = try {
            val store = FairySoulStore(soulsDir.resolve(uuid.toString()).resolve("$name.json")).also { loadedStore = it }
            FairySoulBook(store.load())
        } catch (error: IOException) {
            logger.warn("Could not read found fairy souls, not saving them until they load", error)
            null
        } catch (error: IllegalArgumentException) {
            logger.warn("Found fairy souls were corrupt, starting fresh", error)
            FairySoulBook()
        }
        return book
    }

    private fun markNearest(asFound: Boolean, quiet: Boolean = false) {
        val player = Minecraft.getInstance().player ?: return
        val located = islandSouls()
        val current = loadedBook()
        if (located == null || current == null) {
            if (!quiet) unavailable()
            return
        }
        val (island, souls) = located
        val candidates = souls.filter { current.isFound(island, it) != asFound }
        val soul = FairySoulsLogic.nearest(candidates, player.x, player.eyeY, player.z)
        if (soul == null) {
            if (!quiet) ClientFeedback.sendClientMessage("no ${if (asFound) "missing" else "found"} fairy soul in reach")
            return
        }
        if (current.mark(island, soul, asFound)) save(current)
    }

    private fun markIsland(asFound: Boolean) {
        val located = islandSouls()
        val current = loadedBook()
        if (located == null || current == null) return unavailable()
        val (island, souls) = located
        if (current.markAll(island, souls, asFound)) save(current)
        ClientFeedback.sendClientMessage("marked ${souls.size} fairy souls ${if (asFound) "found" else "missing"}")
    }

    private fun unavailable() {
        ClientFeedback.sendClientMessage("fairy souls arent loaded here yet")
    }

    private fun save(current: FairySoulBook) {
        try {
            loadedStore?.save(current.snapshot())
        } catch (error: IOException) {
            logger.warn("Could not save found fairy souls", error)
        }
    }

    private fun render(event: WorldRenderEvent) {
        val (island, souls) = islandSouls() ?: return
        val current = loadedBook() ?: return
        val camera = WorldRenderUtil.cameraPos(event.context)
        val maxDistanceSquared = maxDistance.value * maxDistance.value
        val missing = ARGB.opaque(missingColor.value)
        val found = ARGB.opaque(foundColor.value)
        WorldRenderUtil.drawGizmos(event.context) {
            for (soul in souls) {
                val isFound = current.isFound(island, soul)
                if (isFound && !showFound.value) continue
                if (camera.distanceToSqr(soul.x + 0.5, soul.y + 0.5, soul.z + 0.5) > maxDistanceSquared) continue
                val color = if (isFound) found else missing
                WorldRenderUtil.emitBlockBox(this, soul.x, soul.y, soul.z, color, ColorUtil.withAlpha(color, 0x40))
            }
        }
    }
}
