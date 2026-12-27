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
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.features.rift.RiftLogic.Area
import dev.gsm.ui.hud.HudLine
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WaypointMarks
import dev.gsm.util.WaypointMarks.Mark
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.player.LocalPlayer
import net.minecraft.util.ARGB
import net.minecraft.world.entity.EquipmentSlot
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.Locale
import kotlin.math.floor

@GsmFeature
internal object WestVillage : Feature(
    "west_village", "West Village", "kloon terminals, vermin counter and gunther race path", Category.RIFT,
    setOf(SkyBlockIsland.RIFT), defaultEnabled = true,
) {
    private val kloonWaypoints = toggle("kloon_waypoints", "Kloon Terminal Waypoints", true).describedAs("wear the visor to see unfinished terminals")
    private val kloonHacking = toggle("kloon_hacking", "Kloon Hacking Helper", true).describedAs("marks the right buttons and terminal color")
    private val verminCounter = toggle("vermin_counter", "Vermin Counter", true)
    private val guntherRace = toggle("gunther_race", "Gunther Race Path", true)
    private val raceColor = color("race_color", "Race Path Color", 0xFF55FFFF.toInt(), guntherRace::value)

    private val logger = LoggerFactory.getLogger("GSM West Village")
    private val progressStore by lazy { RiftProgressStore(GsmPaths.default.run { resolveFile(riftProgressFile) }) }
    private val profiles = StorageProfileSelector()
    private val raceRoute = SkyHanniRepo.constant("rift/RiftRace", RiftRace::parse)
    private val vermin = VerminCounter()
    private var storedProgress: MutableMap<String, RiftProgress>? = null
    private var profile: String? = null
    private var nearestTerminal: KloonTerminal? = null
    private var race: ParkourGuide? = null
    private var ticks = 0

    @Volatile
    private var hackingMarks = emptyMap<Int, Int>()

    @Volatile
    private var terminalMarks = emptyList<Mark>()

    init {
        action("reset_kloon", "Reset Kloon Terminals", ::resetKloon)
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event.plain) }
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events) { event ->
            val marks = hackingMarks
            val title = event.screen.title.string
            if (marks.isEmpty() || !(KloonHacking.isHackingMenu(title) || KloonHacking.isColorMenu(title))) return@listen
            for (slot in event.screen.chestSlots()) {
                val color = marks[slot.index] ?: continue
                event.highlightSlot(slot, color, fillAlpha = 0x50, borderAlpha = 0xB0)
            }
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<TabListUpdateEvent> { event -> profiles.tab(event.lines)?.let { profile = it } }
        GsmMod.events.subscribe<ChatMessageEvent> { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let { profile = it }
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            profiles.worldChanged()
            clearWorld()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            profile = null
            clearWorld()
        }
    }

    override fun onDisable() = clearWorld()

    internal fun verminLines(): List<HudLine> {
        if (!enabled || !verminCounter.value || Area.of(GsmMod.skyBlock.area) != Area.WEST_VILLAGE) return emptyList()
        return vermin.lines()
    }

    private fun clearWorld() {
        hackingMarks = emptyMap()
        terminalMarks = emptyList()
        nearestTerminal = null
        race = null
        vermin.reset()
        ticks = 0
    }

    private fun onChat(message: String) {
        vermin.onChat(message)
        when (RiftRace.event(message)) {
            RiftRace.Event.START -> race = raceRoute.value?.takeIf { guntherRace.value }?.let {
                Minecraft.getInstance().level?.let { level -> ParkourGuide(level, ParkourRoute(it, RACE_DETECTION_RANGE, inOrder = true)) }
            }
            RiftRace.Event.END -> race = null
            null -> Unit
        }
        if (kloonWaypoints.value) KloonCompletion.completed(message, nearestTerminal)?.let(::completeTerminal)
    }

    private fun tick(client: Minecraft) {
        if (client.level == null) return
        val player = client.player ?: return
        race?.let { route ->
            route.update(player)
            if (route.finished || !guntherRace.value) race = null
        }
        if (ticks++ % SCAN_INTERVAL != 0) return
        hackingMarks = readKloonMenu(client.gui.screen(), player.x, player.y, player.z)
        updateTerminals(player)
    }

    private fun readKloonMenu(screen: Screen?, x: Double, y: Double, z: Double): Map<Int, Int> {
        if (!kloonHacking.value || screen !is AbstractContainerScreen<*>) return emptyMap()
        val title = screen.title.string
        val slots = screen.chestSlots()
        if (KloonHacking.isHackingMenu(title)) {
            val names = slots.filter { !it.item.isEmpty }.associate { it.index to it.item.hoverName.string.trim() }
            return KloonHacking.marks(names).mapValues { (_, mark) ->
                when (mark) {
                    KloonHacking.Mark.CORRECT -> KLOON_CORRECT
                    KloonHacking.Mark.WRONG -> KLOON_WRONG
                    KloonHacking.Mark.MATCH -> KLOON_MATCH
                }
            }
        }
        if (!KloonHacking.isColorMenu(title)) return emptyMap()
        val terminal = KloonTerminal.nearest(x, y, z) ?: return emptyMap()
        return slots.filter { !it.item.isEmpty && KloonHacking.colorMatches(terminal, SkyBlockItemUtil.metadata(it.item).lore) }
            .associate { it.index to KLOON_CORRECT }
    }

    private fun updateTerminals(player: LocalPlayer) {
        val wearingVisor = SkyBlockItemUtil.metadata(player.getItemBySlot(EquipmentSlot.HEAD)).id == KloonCompletion.VISOR
        if (!kloonWaypoints.value || !wearingVisor || Area.of(GsmMod.skyBlock.area) != Area.WEST_VILLAGE) {
            nearestTerminal = null
            terminalMarks = emptyList()
            return
        }
        nearestTerminal = KloonTerminal.nearest(player.x, player.y, player.z)
        val done = activeProgress()?.kloonTerminals ?: run {
            terminalMarks = emptyList()
            return
        }
        terminalMarks = KloonTerminal.entries.filter { it.name !in done }.map { terminal ->
            Mark(Position(floor(terminal.x).toInt(), floor(terminal.y).toInt(), floor(terminal.z).toInt()), "${terminal.name.lowercase(Locale.ROOT)} terminal",
                TERMINAL_COLOR)
        }
    }

    private fun profileKey(): String? {
        val name = profile ?: return null
        val uuid = Minecraft.getInstance().player?.uuid ?: return null
        return "$uuid/$name"
    }

    private fun loadedProgress(): MutableMap<String, RiftProgress>? {
        storedProgress?.let { return it }
        return try {
            progressStore.load().toMutableMap().also { storedProgress = it }
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read rift progress", error)
            null
        }
    }

    private fun activeProgress(): RiftProgress? {
        val key = profileKey() ?: return null
        val all = loadedProgress() ?: return null
        return all[key] ?: RiftProgress()
    }

    private fun completeTerminal(terminal: KloonTerminal) {
        val key = profileKey() ?: return
        val all = loadedProgress() ?: return
        val current = all[key] ?: RiftProgress()
        if (terminal.name in current.kloonTerminals) return
        all[key] = current.copy(kloonTerminals = current.kloonTerminals + terminal.name)
        saveProgress(all)
    }

    private fun resetKloon() {
        val key = profileKey() ?: return ClientFeedback.sendClientMessage("join skyblock first")
        val all = loadedProgress() ?: return
        all.remove(key)
        saveProgress(all)
        ClientFeedback.sendClientMessage("kloon terminals reset")
    }

    private fun saveProgress(all: Map<String, RiftProgress>) {
        try {
            progressStore.save(all)
        } catch (error: IOException) {
            logger.warn("Could not save rift progress", error)
        }
    }

    private fun render(event: WorldRenderEvent) {
        race?.render(event, RACE_LOOK_AHEAD, ARGB.opaque(raceColor.value))
        val marks = terminalMarks
        if (marks.isNotEmpty()) WaypointMarks.render(event, marks, WaypointMarks.Style.BOX, beacon = false)
    }

    private const val SCAN_INTERVAL = 4
    private const val RACE_DETECTION_RANGE = 5.0
    private const val RACE_LOOK_AHEAD = 4
    private const val KLOON_CORRECT = 0xFF55FF55.toInt()
    private const val KLOON_WRONG = 0xFFFF5555.toInt()
    private const val KLOON_MATCH = 0xFFFFFF55.toInt()
    private const val TERMINAL_COLOR = 0xFFAA0000.toInt()
}
