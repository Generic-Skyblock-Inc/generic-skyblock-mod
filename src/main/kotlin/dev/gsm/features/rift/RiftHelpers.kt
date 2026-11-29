package dev.gsm.features.rift

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.SoundEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.mining.MiningWaypointRender
import dev.gsm.features.mining.MiningWaypointRender.Mark
import dev.gsm.features.overlay.StorageProfileSelector
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.features.rift.RiftLogic.Area
import dev.gsm.features.rift.RiftLogic.TextSegment
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.interpolatedBox
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Style
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.cubemob.Slime
import net.minecraft.world.entity.monster.spider.CaveSpider
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.AABB
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.PlayerTeam
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.Optional

internal object RiftHelpers : Feature(
    "rift_helpers", "Rift Helpers", "small rift helpers", Category.GENERAL,
    setOf(SkyBlockIsland.RIFT),
) {
    private val souls = group(SOULS) { toggle("enigma_souls", "Enigma soul waypoints", true) }
    private val showFound = group(SOULS) { toggle("show_found", "Show found souls") }
    private val missingColor = group(SOULS) { color("missing_color", "Missing color", 0xFF55FF55.toInt()) }
    private val foundColor = group(SOULS) { color("found_color", "Found color", 0xFFFF5555.toInt()) }
    private val soulMenu = group(SOULS) {
        toggle("soul_menu", "Mark souls from Rift Guide", true).describedAs("syncs found souls when you open the enigma soul menu")
    }
    private val mirrorverse = group(MIRRORVERSE) {
        toggle("mirrorverse_waypoints", "Parkour routes", true).describedAs("marks the lava maze, upside down and turbulator blocks")
    }
    private val danceRoom = group(MIRRORVERSE) { toggle("dance_room", "Dance room instructions", true) }
    private val danceHud = group(MIRRORVERSE) {
        hud("dance_hud", "Dance room", HudBounds(x = 8f, y = 240f), listOf("Now: Sneak + Jump", "Next: Jump", "Then: Sneak"))
    }
    private val routeColor = group(MIRRORVERSE) { color("route_color", "Route color", 0xFFFF5555.toInt()) }
    private val craftingRoom = group(MIRRORVERSE) {
        toggle("crafting_room", "Crafting room mirror", true).describedAs("boxes where the mirrored mobs really are")
    }
    private val effigies = group(CHATEAU) { toggle("effigy_waypoints", "Blood effigy waypoints", true) }
    private val healing = group(CHATEAU) { toggle("healing_alert", "Low health alert", true) }
    private val healingThreshold = group(CHATEAU) { slider("healing_threshold", "Alert below (hearts)", 4.0, 1.0..20.0) }
    private val maniaFloor = group(CHATEAU) {
        toggle("mania_floor", "Mania floor check", true).describedAs("shows if youre on green terracotta")
    }
    private val maniaHud = group(CHATEAU) { hud("mania_hud", "Mania floor", HudBounds(x = 8f, y = 280f), listOf("Mania: on green")) }
    private val blobbercyst = group(COLOSSEUM) { toggle("blobbercyst", "Highlight Blobbercyst", true) }

    private val logger = LoggerFactory.getLogger("GSM Rift")
    private val routes: List<List<Position>> =
        listOf(RiftLocations.lavaMaze, RiftLocations.upsideDownParkour, RiftLocations.turbulatorParkour)
    private val profiles = StorageProfileSelector()
    private val danceInstructions = SkyHanniRepo.constant("DanceRoomInstructions", RiftLogic.DanceRoom::parse)
    private val soulCatalog = SkyHanniRepo.constant("EnigmaSouls", EnigmaSoulCatalog::parse)
    private val danceProgress = DanceRoomProgress()
    private var profile: String? = null
    private var soulProfileKey: String? = null
    private var soulProfile: EnigmaSoulProfile? = null

    @Volatile
    private var soulMarks = emptyList<Mark>()

    @Volatile
    private var effigyMarks = emptyList<Mark>()

    @Volatile
    private var mirroredMobs = emptyList<AABB>()

    @Volatile
    private var blobbercysts = emptyList<LivingEntity>()

    @Volatile
    private var maniaSafe: Boolean? = null

    @Volatile
    private var inDanceRoom = false

    @Volatile
    private var menuSouls = emptyMap<Int, Boolean>()
    private var lowHealth = false
    private var ticks = 0

    init {
        group(SOULS) {
            action("mark_nearest_found", "Mark nearest found") { markNearest(asFound = true) }
            action("mark_nearest_missing", "Mark nearest missing") { markNearest(asFound = false) }
            action("mark_all_found", "Mark all found") { markAll(asFound = true) }
            action("mark_all_missing", "Mark all missing") { markAll(asFound = false) }
        }
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && souls.value && RiftLogic.isSoulFound(event.plain)) markNearest(asFound = true)
        }
        listen<ScoreboardUpdateEvent>(GsmMod.events) { event ->
            if (effigies.value && area() == Area.STILLGORE_CHATEAU && event.lines.any(RiftLogic::isEffigyLine)) readEffigies()
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        listen<SoundEvent>(GsmMod.events) { event ->
            if (!inDanceRoom) return@listen
            val sound = event.sound
            RiftLogic.DanceRoom.cue(sound.identifier.toString(), sound.pitch, sound.volume)?.let(danceProgress::onCue)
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
        HudManager.registerTextHud(this, danceHud) {
            val instructions = danceInstructions.value?.takeIf { inDanceRoom } ?: return@registerTextHud emptyList()
            danceProgress.lines(instructions, DANCE_LINES)
        }
        HudManager.registerTextHud(this, maniaHud) {
            when (maniaSafe) {
                true -> listOf("Mania: on green")
                false -> listOf("Mania: get on green!")
                null -> emptyList()
            }
        }
    }

    override fun onDisable() = clearWorld()

    private fun area(): Area? = Area.of(GsmMod.skyBlock.area)

    private fun clearWorld() {
        effigyMarks = emptyList()
        mirroredMobs = emptyList()
        blobbercysts = emptyList()
        maniaSafe = null
        inDanceRoom = false
        danceProgress.reset()
        menuSouls = emptyMap()
        lowHealth = false
        ticks = 0
    }

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        loadedSouls()
        if (ticks++ % SCAN_INTERVAL != 0) return
        refreshSoulMarks()
        val area = area()
        if (area != Area.STILLGORE_CHATEAU) effigyMarks = emptyList()
        val dancing = danceRoom.value && area == Area.MIRRORVERSE && RiftLogic.DanceRoom.contains(player.x, player.y, player.z)
        if (!dancing) danceProgress.reset()
        inDanceRoom = dancing
        menuSouls = readSoulMenu(client.gui.screen())
        mirroredMobs = if (craftingRoom.value && area == Area.MIRRORVERSE &&
            RiftLogic.CraftingRoom.contains(player.x, player.y, player.z)
        ) scanCraftingRoom(level, player.boundingBox.inflate(CRAFTING_ROOM_RANGE)) else emptyList()
        blobbercysts = if (blobbercyst.value && area == Area.COLOSSEUM) {
            level.players().filter { it.isAlive && it.name.string == RiftLogic.BLOBBERCYST_NAME }
        } else emptyList()
        maniaSafe = if (maniaFloor.value && area == Area.STILLGORE_CHATEAU) {
            val maniaNearby = level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(MANIA_RANGE)) { stand ->
                stand.customName?.string?.contains(RiftLogic.MANIA_TAG) == true
            }.isNotEmpty()
            if (maniaNearby) level.getBlockState(player.blockPosition().below()).`is`(Blocks.DYED_TERRACOTTA.green()) else null
        } else null
        checkHealth(player.health, area)
    }

    private fun checkHealth(health: Float, area: Area?) {
        val low = healing.value && area == Area.STILLGORE_CHATEAU && RiftLogic.needsHealing(health, healingThreshold.value)
        if (low && !lowHealth) {
            PopupManager.banner("HEAL NOW!", "Low health", accentColor = HEAL_COLOR, sound = SoundEvents.NOTE_BLOCK_PLING.value(),
                tag = "rift_heal")
        }
        lowHealth = low
    }

    private fun scanCraftingRoom(level: ClientLevel, range: AABB): List<AABB> =
        level.getEntitiesOfClass(LivingEntity::class.java, range) { entity ->
            entity.isAlive && (entity is Zombie || entity is Slime || entity is CaveSpider) &&
                RiftLogic.CraftingRoom.contains(entity.x, entity.y, entity.z)
        }.mapNotNull { entity ->
            val mirrored = RiftLogic.CraftingRoom.mirroredZ(entity.z) ?: return@mapNotNull null
            entity.boundingBox.move(0.0, 0.0, mirrored - entity.z)
        }

    private fun readSoulMenu(screen: Screen?): Map<Int, Boolean> {
        if (!souls.value || !soulMenu.value) return emptyMap()
        if (screen !is AbstractContainerScreen<*> || !RiftLogic.EnigmaSoulMenu.isMenu(screen.title.string)) return emptyMap()
        val catalog = soulCatalog.value ?: return emptyMap()
        val tracker = loadedSouls() ?: return emptyMap()
        val slots = screen.chestSlots()
        val area = slots.getOrNull(BACK_BUTTON_SLOT)?.item?.let { RiftLogic.EnigmaSoulMenu.area(lore(it)) }
        var changed = false
        val marks = buildMap {
            for (slot in slots) {
                val stack = slot.item
                if (stack.isEmpty) continue
                val menuSoul = RiftLogic.EnigmaSoulMenu.soul(stack.hoverName.string, lore(stack)) ?: continue
                put(slot.index, menuSoul.found)
                val entry = catalog.find(area, menuSoul.name) ?: continue
                val soul = RiftLogic.EnigmaSoulMenu.knownSoul(entry.position, tracker.all()) ?: continue
                if (tracker.mark(soul, menuSoul.found)) changed = true
            }
        }
        if (changed) saveSouls()
        return marks
    }

    private fun lore(stack: ItemStack): List<String> = stack.get(DataComponents.LORE)?.lines()?.map { it.string }.orEmpty()

    private fun readEffigies() {
        val level = Minecraft.getInstance().level ?: return
        val player = Minecraft.getInstance().player ?: return
        val scoreboard = level.scoreboard
        val color = scoreboard.getPlayersTeam(player.scoreboardName)?.color?.orElse(null)
        val objective = color?.let { scoreboard.getDisplayObjective(it.displaySlot()) }
            ?: scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR) ?: return
        val line = scoreboard.listPlayerScores(objective).asSequence()
            .map { PlayerTeam.formatNameForTeam(scoreboard.getPlayersTeam(it.owner()), it.ownerName()) }
            .firstOrNull { RiftLogic.isEffigyLine(it.string) } ?: return
        val segments = mutableListOf<TextSegment>()
        line.visit({ style, text ->
            segments += TextSegment(text, style.color?.value)
            Optional.empty<Unit>()
        }, Style.EMPTY)
        val states = RiftLogic.effigyStates(segments) ?: return
        effigyMarks = RiftLogic.standingEffigies(states).map { Mark(it, "Effigy", EFFIGY_COLOR) }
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
            val path = FabricLoader.getInstance().configDir.resolve("gsm/enigma-souls").resolve(uuid.toString()).resolve("$name.json")
            val next = EnigmaSoulProfile(EnigmaSoulStore(path), RiftLocations.enigmaSouls)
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
            ClientFeedback.sendClientMessage("No ${if (asFound) "missing" else "found"} enigma soul within 4 blocks")
            return
        }
        if (tracker.mark(soul, asFound)) saveSouls()
    }

    private fun markAll(asFound: Boolean) {
        val tracker = loadedSouls() ?: return soulsUnavailable()
        if (tracker.markAll(asFound)) saveSouls()
        ClientFeedback.sendClientMessage("Marked all enigma souls ${if (asFound) "found" else "missing"}")
    }

    private fun soulsUnavailable() {
        ClientFeedback.sendClientMessage("Enigma souls for this profile are not loaded yet")
    }

    private fun saveSouls() {
        refreshSoulMarks()
        try {
            soulProfile?.save()
        } catch (error: IOException) {
            logger.warn("Could not save found enigma souls", error)
        }
    }

    private fun render(event: WorldRenderEvent) {
        val area = area()
        if (souls.value) MiningWaypointRender.render(event, soulMarks, MiningWaypointRender.Style.BOX, beacon = false)
        if (effigies.value && area == Area.STILLGORE_CHATEAU) {
            MiningWaypointRender.render(event, effigyMarks, MiningWaypointRender.Style.BOX, beacon = true)
        }
        if (mirrorverse.value && area == Area.MIRRORVERSE) renderRoutes(event)
        val mobs = mirroredMobs
        val cysts = blobbercysts
        if (mobs.isEmpty() && cysts.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context, throughWalls = true) {
            for (box in mobs) WorldRenderUtil.emitBox(this, box, MIRROR_COLOR, ColorUtil.withAlpha(MIRROR_COLOR, 0x30))
            for (cyst in cysts) {
                if (!cyst.isAlive) continue
                WorldRenderUtil.emitBox(this, cyst.interpolatedBox(event.tickDelta, inflate = 0.05), BLOBBERCYST_COLOR,
                    ColorUtil.withAlpha(BLOBBERCYST_COLOR, 0x30))
            }
        }
    }

    private fun renderRoutes(event: WorldRenderEvent) {
        val color = ARGB.opaque(routeColor.value)
        val fill = ColorUtil.withAlpha(color, 0x50)
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context, throughWalls = false) {
            for (route in routes) for (block in route) {
                if (camera.distanceToSqr(block.x + 0.5, block.y + 0.5, block.z + 0.5) > ROUTE_RANGE * ROUTE_RANGE) continue
                WorldRenderUtil.emitBlockBox(this, block.x, block.y, block.z, color, fill)
            }
        }
    }

    private const val SOULS = "Enigma Souls"
    private const val MIRRORVERSE = "Mirrorverse"
    private const val CHATEAU = "Stillgore Château"
    private const val COLOSSEUM = "Colosseum"
    private const val SCAN_INTERVAL = 4
    private const val DANCE_LINES = 3
    private const val BACK_BUTTON_SLOT = 39
    private const val CRAFTING_ROOM_RANGE = 25.0
    private const val MANIA_RANGE = 16.0
    private const val ROUTE_RANGE = 64.0
    private const val EFFIGY_COLOR = 0xFFFF5555.toInt()
    private const val HEAL_COLOR = 0xFFAA0000.toInt()
    private const val MIRROR_COLOR = 0xFF55FFFF.toInt()
    private const val BLOBBERCYST_COLOR = 0xFF55FF55.toInt()
}
