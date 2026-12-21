package dev.gsm.features.rift

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.inventory.StorageProfileSelector
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WaypointMarks
import dev.gsm.util.WaypointMarks.Mark
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.util.ARGB
import org.slf4j.LoggerFactory
import java.io.IOException

@GsmFeature
internal object EnigmaSouls : Feature(
    "enigma_souls", "Enigma Souls", "soul waypoints synced from the rift guide", Category.RIFT,
    setOf(SkyBlockIsland.RIFT),
) {
    private val souls = toggle("enigma_souls", "Enigma Soul Waypoints", true)
    private val showFound = toggle("show_found", "Show Found Souls", visibleWhen = souls::value)
    private val missingColor = color("missing_color", "Missing Color", 0xFF55FF55.toInt(), souls::value)
    private val foundColor = color("found_color", "Found Color", 0xFFFF5555.toInt(), visibleWhen = { souls.value && (showFound.value || soulMenu.value) })
    private val soulMenu = toggle("soul_menu", "Sync Souls from Rift Guide", true, souls::value)

    private val logger = LoggerFactory.getLogger("GSM Enigma Souls")
    private val profiles = StorageProfileSelector()
    private val soulCatalog = SkyHanniRepo.constant("EnigmaSouls", EnigmaSoulCatalog::parse)
    private var profile: String? = null
    private var soulProfileKey: String? = null
    private var soulProfile: EnigmaSoulProfile? = null
    private var ticks = 0

    @Volatile
    private var soulMarks = emptyList<Mark>()

    @Volatile
    private var menuSouls = emptyMap<Int, Boolean>()

    init {
        action("mark_nearest_found", "Mark Nearest Found") { markNearest(asFound = true) }
        action("mark_nearest_missing", "Mark Nearest Missing") { markNearest(asFound = false) }
        action("mark_all_found", "Mark All Found") { markAll(asFound = true) }
        action("mark_all_missing", "Mark All Missing") { markAll(asFound = false) }
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && souls.value && RiftLogic.isSoulFound(event.plain)) markNearest(asFound = true)
        }
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events) { event ->
            val marks = menuSouls
            if (marks.isEmpty() || !RiftLogic.EnigmaSoulMenu.isMenu(event.screen.title.string)) return@listen
            val found = ARGB.opaque(foundColor.value)
            val missing = ARGB.opaque(missingColor.value)
            for (slot in event.screen.chestSlots()) {
                val isFound = marks[slot.index] ?: continue
                event.highlightSlot(slot, if (isFound) found else missing, fillAlpha = 0x50, borderAlpha = 0xB0)
            }
        }
        listen<WorldRenderEvent>(GsmMod.events) { event ->
            if (souls.value) WaypointMarks.render(event, soulMarks, WaypointMarks.Style.BOX, beacon = false)
        }
        GsmMod.events.subscribe<TabListUpdateEvent> { profiles.tab(it.lines)?.let(::changeProfile) }
        GsmMod.events.subscribe<ChatMessageEvent> { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let(::changeProfile)
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            profiles.worldChanged()
            if (soulProfile?.readable == false) forgetSoulProfile()
            clearWorld()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            profile = null
            forgetSoulProfile()
            clearWorld()
        }
    }

    override fun onDisable() = clearWorld()

    private fun clearWorld() {
        soulMarks = emptyList()
        menuSouls = emptyMap()
        ticks = 0
    }

    private fun tick(client: Minecraft) {
        if (client.level == null || client.player == null) return
        loadedSouls()
        if (ticks++ % SCAN_INTERVAL != 0) return
        refreshSoulMarks()
        menuSouls = readSoulMenu(client.gui.screen())
    }

    private fun readSoulMenu(screen: Screen?): Map<Int, Boolean> {
        if (!souls.value || !soulMenu.value) return emptyMap()
        if (screen !is AbstractContainerScreen<*> || !RiftLogic.EnigmaSoulMenu.isMenu(screen.title.string)) return emptyMap()
        val catalog = soulCatalog.value ?: return emptyMap()
        val tracker = loadedSouls() ?: return emptyMap()
        val slots = screen.chestSlots()
        val area = slots.getOrNull(BACK_BUTTON_SLOT)?.item?.let { RiftLogic.EnigmaSoulMenu.area(SkyBlockItemUtil.metadata(it).lore) }
        var changed = false
        val marks = buildMap {
            for (slot in slots) {
                val stack = slot.item
                if (stack.isEmpty) continue
                val menuSoul = RiftLogic.EnigmaSoulMenu.soul(stack.hoverName.string, SkyBlockItemUtil.metadata(stack).lore) ?: continue
                put(slot.index, menuSoul.found)
                val entry = catalog.find(area, menuSoul.name) ?: continue
                val soul = RiftLogic.EnigmaSoulMenu.knownSoul(entry.position, tracker.all()) ?: continue
                if (tracker.mark(soul, menuSoul.found)) changed = true
            }
        }
        if (changed) saveSouls()
        return marks
    }

    private fun changeProfile(name: String) {
        if (profile == name) return
        profile = name
        forgetSoulProfile()
    }

    private fun forgetSoulProfile() {
        soulProfileKey = null
        soulProfile = null
        soulMarks = emptyList()
    }

    private fun loadedSouls(): EnigmaSoulTracker? {
        val name = profile ?: return null
        val uuid = Minecraft.getInstance().player?.uuid ?: return null
        val key = "$uuid/$name"
        if (soulProfileKey != key) {
            val store = EnigmaSoulStore(GsmPaths.default, uuid, name)
            val next = EnigmaSoulProfile(store, RiftLocations.enigmaSouls)
            val error = next.load()
            if (error != null) {
                if (next.readable) logger.warn("Found enigma souls were corrupt, starting fresh", error)
                else logger.warn("Could not read found enigma souls, not saving them until they load", error)
            }
            soulProfileKey = key
            soulProfile = next
            refreshSoulMarks()
        }
        return soulProfile?.takeIf { it.readable }?.tracker
    }

    private fun refreshSoulMarks() {
        val tracker = soulProfile?.tracker ?: return
        val missing = ARGB.opaque(missingColor.value)
        val found = ARGB.opaque(foundColor.value)
        soulMarks = tracker.all().mapNotNull { soul ->
            val isFound = tracker.isFound(soul)
            if (isFound && !showFound.value) null else Mark(soul, "Enigma Soul", if (isFound) found else missing)
        }
    }

    private fun markNearest(asFound: Boolean) {
        val player = Minecraft.getInstance().player ?: return
        val tracker = loadedSouls() ?: return soulsUnavailable()
        val soul = tracker.closest(player.x, player.y, player.z, wantFound = !asFound)
        if (soul == null) {
            ClientFeedback.sendClientMessage("no ${if (asFound) "missing" else "found"} enigma soul within 4 blocks")
            return
        }
        if (tracker.mark(soul, asFound)) saveSouls()
    }

    private fun markAll(asFound: Boolean) {
        val tracker = loadedSouls() ?: return soulsUnavailable()
        if (tracker.markAll(asFound)) saveSouls()
        ClientFeedback.sendClientMessage("marked all enigma souls ${if (asFound) "found" else "missing"}")
    }

    private fun soulsUnavailable() {
        ClientFeedback.sendClientMessage("enigma souls for this profile arent loaded yet")
    }

    private fun saveSouls() {
        refreshSoulMarks()
        try {
            soulProfile?.save()
        } catch (error: IOException) {
            logger.warn("Could not save found enigma souls", error)
        }
    }

    private const val SCAN_INTERVAL = 4
    private const val BACK_BUTTON_SLOT = 39
}
