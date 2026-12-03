package dev.gsm.features.rift

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.BlockInteractEvent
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
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.SkullTextures
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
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
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.event.player.AttackBlockCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Style
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.cubemob.Slime
import net.minecraft.world.entity.monster.spider.CaveSpider
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.PlayerTeam
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.Locale
import java.util.Optional

@GsmFeature
internal object RiftHelpers : Feature(
    "rift_helpers", "Rift Helpers", "enigma souls, dance room, effigies, parkour and vampire", Category.GENERAL,
    setOf(SkyBlockIsland.RIFT),
) {
    private val souls = group(SOULS) { toggle("enigma_souls", "Enigma Soul Waypoints", true) }
    private val showFound = group(SOULS) { toggle("show_found", "Show Found Souls") }
    private val missingColor = group(SOULS) { color("missing_color", "Missing Color", 0xFF55FF55.toInt()) }
    private val foundColor = group(SOULS) { color("found_color", "Found Color", 0xFFFF5555.toInt()) }
    private val soulMenu = group(SOULS) { toggle("soul_menu", "Sync Souls from Rift Guide", true) }
    private val mirrorverse = group(MIRRORVERSE) {
        toggle("mirrorverse_waypoints", "Parkour Routes", true).describedAs("marks the lava maze, upside down and turbulator blocks")
    }
    private val danceRoom = group(MIRRORVERSE) { toggle("dance_room", "Dance Room Instructions", true) }
    private val danceHud = group(MIRRORVERSE) {
        hud("dance_hud", "Dance Room", HudBounds(x = 0f, y = 24f, anchor = HudAnchor.CENTER), listOf("Now: Sneak + Jump", "Next: Jump", "Then: Sneak"))
    }
    private val routeColor = group(MIRRORVERSE) { color("route_color", "Route Color", 0xFFFF5555.toInt()) }
    private val craftingRoom = group(MIRRORVERSE) {
        toggle("crafting_room", "Crafting Room Mirror", true).describedAs("boxes where the mirrored mobs really are")
    }
    private val effigies = group(CHATEAU) { toggle("effigy_waypoints", "Blood Effigy Waypoints", true) }
    private val healing = group(CHATEAU) { toggle("healing_alert", "Low Health Alert", true) }
    private val healingThreshold = group(CHATEAU) { slider("healing_threshold", "Alert Below (hearts)", 4.0, 1.0..20.0) }
    private val maniaFloor = group(CHATEAU) {
        toggle("mania_floor", "Mania Floor Check", true).describedAs("shows if youre on green terracotta")
    }
    private val maniaHud = group(CHATEAU) { hud("mania_hud", "Mania Floor", HudBounds(x = 0f, y = 24f, anchor = HudAnchor.CENTER), listOf("Mania: on green")) }
    private val blobbercyst = group(COLOSSEUM) { toggle("blobbercyst", "Highlight Blobbercyst", true) }
    private val riftTimer = group(INFO) { toggle("rift_timer", "Rift Timer", true) }
    private val riftTimerMax = group(INFO) { toggle("rift_timer_max", "Show Highest Time Seen", true) }
    private val motes = group(INFO) { toggle("motes_display", "Motes and Session Gain", true) }
    private val ubikReminder = group(INFO) { toggle("ubik_reminder", "Ubiks Cube Reminder", true) }
    private val riftHud = group(INFO) {
        hud("rift_hud", "Rift Info", HudBounds(x = 8f, y = 8f), listOf(
            "Rift time: 6m 59s / 8m 0s (87%)", "+30s", "Motes: 137,242", "Session: +12,450 (31,125/h)", "Ubik: 1h 12m",
            "Timite: 1.4s",
        ))
    }
    private val kloon = group(WEST_VILLAGE) {
        toggle("kloon_hacking", "Kloon Hacking Helper", true).describedAs("marks the right buttons and terminal color")
    }
    private val verminCounter = group(WEST_VILLAGE) { toggle("vermin_counter", "Vermin Counter", true) }
    private val guntherRace = group(WEST_VILLAGE) { toggle("gunther_race", "Gunther Race Path", true) }
    private val raceColor = group(WEST_VILLAGE) { color("race_color", "Race Path Color", 0xFF55FFFF.toInt()) }
    private val agaricusCap = group(DREADFARM) {
        toggle("agaricus_cap", "Agaricus Cap Timer", true).describedAs("look at a brown agaricus cap with the farming wand")
    }
    private val livingMetal = group(LIVING_CAVE) { toggle("living_metal", "Living Metal Helper", true) }
    private val timite = group(MOUNTAINTOP) { toggle("timite_timer", "Timite Evolve Timer", true) }
    private val larvas = group(WYLD_WOODS) { toggle("larva_highlight", "Larva Highlight", true) }
    private val odonatas = group(WYLD_WOODS) { toggle("odonata_highlight", "Odonata Highlight", true) }
    private val shyWarning = group(WYLD_WOODS) { toggle("shy_warning", "Shy Crux Warning", true) }
    private val wyldColor = group(WYLD_WOODS) { color("wyld_color", "Highlight Color", 0xFFFFAA00.toInt()) }

    private val logger = LoggerFactory.getLogger("GSM Rift")
    private val routes: List<List<Position>> =
        listOf(RiftLocations.lavaMaze, RiftLocations.upsideDownParkour, RiftLocations.turbulatorParkour)
    private val profiles = StorageProfileSelector()
    private val danceInstructions = SkyHanniRepo.constant("DanceRoomInstructions", RiftLogic.DanceRoom::parse)
    private val soulCatalog = SkyHanniRepo.constant("EnigmaSouls", EnigmaSoulCatalog::parse)
    private val danceProgress = DanceRoomProgress()
    private val raceRoute = SkyHanniRepo.constant("rift/RiftRace", RiftRace::parse)
    private val timer = RiftTimerInput()
    private val motesSession = MotesSession()
    private val timiteTimer = TimiteTimer()
    private val agaricus = AgaricusCap()
    private val vermin = VerminCounter()
    private val remindersStore = lazy { RiftRemindersStore(GsmPaths.default.run { resolveFile(riftRemindersFile) }) }
    private var reminders: RiftReminders? = null
    private var race: ParkourRoute? = null
    private var livingMetalClick: BlockPos? = null
    private var livingMetalClickMs = 0L
    private var inSplitOrSteal = false

    @Volatile
    private var livingMetalTarget: BlockPos? = null

    @Volatile
    private var wyldMobs = emptyList<ArmorStand>()

    @Volatile
    private var kloonMarks = emptyMap<Int, Int>()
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
    private var shyNearby = false
    private var ticks = 0

    init {
        group(SOULS) {
            action("mark_nearest_found", "Mark Nearest Found") { markNearest(asFound = true) }
            action("mark_nearest_missing", "Mark Nearest Missing") { markNearest(asFound = false) }
            action("mark_all_found", "Mark All Found") { markAll(asFound = true) }
            action("mark_all_missing", "Mark All Missing") { markAll(asFound = false) }
        }
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) {
                timer.onActionbar(event.plain, nowMs())
                return@listen
            }
            if (souls.value && RiftLogic.isSoulFound(event.plain)) markNearest(asFound = true)
            vermin.onChat(event.plain)
            onRiftChat(event.plain)
        }
        listen<ScoreboardUpdateEvent>(GsmMod.events) { event ->
            if (effigies.value && area() == Area.STILLGORE_CHATEAU && event.lines.any(RiftLogic::isEffigyLine)) readEffigies()
            motesSession.onScoreboard(event.lines)
        }
        listen<TabListUpdateEvent>(GsmMod.events) { motesSession.onTab(it.lines, nowMs()) }
        listen<BlockInteractEvent>(GsmMod.events, handler = ::onBlockUse)
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events) { event ->
            val marks = kloonMarks
            val title = event.screen.title.string
            if (marks.isEmpty() || !(KloonHacking.isHackingMenu(title) || KloonHacking.isColorMenu(title))) return@listen
            for (slot in event.screen.chestSlots()) {
                val color = marks[slot.index] ?: continue
                event.highlightSlot(slot, color, fillAlpha = 0x50, borderAlpha = 0xB0)
            }
        }
        AttackBlockCallback.EVENT.register { player, level, hand, pos, _ ->
            if (player is LocalPlayer && level is ClientLevel && hand == InteractionHand.MAIN_HAND) onAttackBlock(level, pos)
            else InteractionResult.PASS
        }
        GsmMod.events.subscribe<ClientTickEvent> { remindUbik() }
        HudManager.registerTextHud(this, riftHud, everyFrame = true, linesProvider = ::riftHudLines)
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

    override fun onEnable() {
        if (GsmMod.skyBlock.island != SkyBlockIsland.RIFT) return
        motesSession.onScoreboard(GsmMod.skyBlock.scoreboardLines)
        motesSession.onTab(GsmMod.skyBlock.tabLines, nowMs())
    }

    override fun onDisable() = clearWorld()

    private fun area(): Area? = Area.of(GsmMod.skyBlock.area)

    private fun clearWorld() {
        soulMarks = emptyList()
        effigyMarks = emptyList()
        mirroredMobs = emptyList()
        blobbercysts = emptyList()
        maniaSafe = null
        inDanceRoom = false
        danceProgress.reset()
        menuSouls = emptyMap()
        lowHealth = false
        shyNearby = false
        ticks = 0
        race = null
        livingMetalClick = null
        livingMetalTarget = null
        wyldMobs = emptyList()
        kloonMarks = emptyMap()
        inSplitOrSteal = false
        timiteTimer.reset()
        agaricus.reset()
        timer.reset()
        motesSession.reset()
        vermin.reset()
    }

    private fun onRiftChat(message: String) {
        val raceEvent = RiftRace.event(message)
        timer.onRaceEvent(raceEvent)
        when (raceEvent) {
            RiftRace.Event.START -> race = raceRoute.value?.takeIf { guntherRace.value }?.let {
                ParkourRoute(it, RACE_DETECTION_RANGE, inOrder = true)
            }
            RiftRace.Event.END -> race = null
            null -> Unit
        }
        UbikCube.cooldownMs(message)?.let(::setUbikCooldown)
    }

    private fun setUbikCooldown(ms: Long) {
        if (!ubikReminder.value) return
        val next = (loadedReminders() ?: return).copy(ubikReadyAtEpochMs = System.currentTimeMillis() + ms)
        saveReminders(next)
    }

    private fun remindUbik() {
        if (!enabled || !ubikReminder.value || !GsmMod.skyBlock.inSkyBlock) return
        val readyAt = loadedReminders()?.ubikReadyAtEpochMs ?: return
        if (System.currentTimeMillis() < readyAt) return
        ClientFeedback.sendClientMessage("ubiks cube is ready in the rift")
        saveReminders(RiftReminders(ubikReadyAtEpochMs = null))
    }

    private fun loadedReminders(): RiftReminders? {
        reminders?.let { return it }
        return try {
            remindersStore.value.load().also { reminders = it }
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read rift reminders", error)
            RiftReminders().also { reminders = it }
        }
    }

    private fun saveReminders(next: RiftReminders) {
        reminders = next
        if (!remindersStore.isInitialized()) return
        try {
            remindersStore.value.save(next)
        } catch (error: IOException) {
            logger.warn("Could not save rift reminders", error)
        }
    }

    private fun riftHudLines(): List<String> {
        val now = nowMs()
        return buildList {
            if (riftTimer.value && area() != Area.MIRRORVERSE) addAll(timer.lines(now, riftTimerMax.value))
            if (motes.value) addAll(motesSession.lines(now))
            if (ubikReminder.value) {
                val readyAt = loadedReminders()?.ubikReadyAtEpochMs
                if (readyAt != null) {
                    val left = readyAt - System.currentTimeMillis()
                    add(if (left > 0) "Ubik: ${RiftDurations.format(left)}" else "Ubik: ready")
                }
            }
            if (timite.value) timiteTimer.remainingMs(now)?.let { add(String.format(Locale.ROOT, "Timite: %.1fs", it / 1000.0)) }
            if (verminCounter.value && area() == Area.WEST_VILLAGE) addAll(vermin.lines())
        }
    }

    private fun onBlockUse(event: BlockInteractEvent) {
        if (!timite.value || SkyBlockItemUtil.metadata(event.player.getItemInHand(event.hand)).id != TIME_GUN) return
        val pos = event.hit.blockPos
        val state = event.player.level().getBlockState(pos)
        if (!state.`is`(Blocks.STAINED_GLASS_PANE.blue()) && !state.`is`(Blocks.STAINED_GLASS_PANE.lightBlue())) return
        timiteTimer.onShot(Position(pos.x, pos.y, pos.z), nowMs())
    }

    private fun onAttackBlock(level: ClientLevel, pos: BlockPos): InteractionResult {
        val area = area()
        if (enabled && livingMetal.value && GsmMod.skyBlock.island == SkyBlockIsland.RIFT &&
            (area == Area.LIVING_CAVE || area == Area.LIVING_STILLNESS) && level.getBlockState(pos).`is`(Blocks.LAPIS_ORE)) {
            livingMetalClick = pos.immutable()
            livingMetalClickMs = nowMs()
        }
        return InteractionResult.PASS
    }

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        loadedSouls()
        if (ticks++ % SCAN_INTERVAL != 0) return
        timer.onExperienceLevel(player.experienceLevel, nowMs())
        refreshSoulMarks()
        val area = area()
        if (area != Area.STILLGORE_CHATEAU) effigyMarks = emptyList()
        val dancing = danceRoom.value && area == Area.MIRRORVERSE && RiftLogic.DanceRoom.contains(player.x, player.y, player.z)
        if (!dancing) danceProgress.reset()
        inDanceRoom = dancing
        menuSouls = readSoulMenu(client.gui.screen())
        kloonMarks = readKloonMenu(client.gui.screen(), player.x, player.y, player.z)
        readUbikMenu(client.gui.screen())
        race?.let { route ->
            route.update(player.x, player.y, player.z)
            if (route.finished || !guntherRace.value) race = null
        }
        updateAgaricus(client, area)
        updateLivingMetal(level, area)
        wyldMobs = scanWyldMobs(level, player)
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
        checkShy(level, player)
    }

    private fun checkShy(level: ClientLevel, player: LivingEntity) {
        val shy = shyWarning.value && level.getEntitiesOfClass(LivingEntity::class.java, player.boundingBox.inflate(ShyCrux.WARNING_RANGE)) { entity ->
            entity !== player && entity.isAlive && ShyCrux.isShy(entity.name.string) && player.hasLineOfSight(entity)
        }.isNotEmpty()
        if (shy && !shyNearby) {
            PopupManager.banner("Look away!", "shy crux", accentColor = SHY_COLOR, durationMs = 1_500L,
                sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "rift_shy")
        }
        shyNearby = shy
    }

    private fun checkHealth(health: Float, area: Area?) {
        val low = healing.value && area == Area.STILLGORE_CHATEAU && RiftLogic.needsHealing(health, healingThreshold.value)
        if (low && !lowHealth) {
            PopupManager.banner("HEAL NOW!", "Low health", accentColor = HEAL_COLOR, sound = SoundEvents.NOTE_BLOCK_PLING.value(),
                tag = "rift_heal")
        }
        lowHealth = low
    }

    private fun readKloonMenu(screen: Screen?, x: Double, y: Double, z: Double): Map<Int, Int> {
        if (!kloon.value || screen !is AbstractContainerScreen<*>) return emptyMap()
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
        return slots.filter { !it.item.isEmpty && KloonHacking.colorMatches(terminal, lore(it.item)) }.associate { it.index to KLOON_CORRECT }
    }

    private fun readUbikMenu(screen: Screen?) {
        val open = screen is AbstractContainerScreen<*> && screen.title.string.trim() == UbikCube.MENU
        if (open && !inSplitOrSteal) setUbikCooldown(UbikCube.MENU_COOLDOWN_MS)
        inSplitOrSteal = open
    }

    private fun updateAgaricus(client: Minecraft, area: Area?) {
        val player = client.player ?: return
        if (!agaricusCap.value || (area != Area.DREADFARM && area != Area.WEST_VILLAGE) ||
            SkyBlockItemUtil.metadata(player.mainHandItem).id != FARMING_WAND
        ) {
            agaricus.reset()
            return
        }
        val hit = client.hitResult as? BlockHitResult ?: return
        val state = client.level?.getBlockState(hit.blockPos) ?: return
        val target = Position(hit.blockPos.x, hit.blockPos.y, hit.blockPos.z)
        when {
            state.`is`(Blocks.BROWN_MUSHROOM) -> agaricus.observe(target, brown = true, nowMs())
            state.`is`(Blocks.RED_MUSHROOM) -> agaricus.observe(target, brown = false, nowMs())
        }
    }

    private fun updateLivingMetal(level: ClientLevel, area: Area?) {
        val clicked = livingMetalClick
        if (!livingMetal.value || clicked == null || (area != Area.LIVING_CAVE && area != Area.LIVING_STILLNESS) ||
            nowMs() - livingMetalClickMs > LIVING_METAL_MS
        ) {
            livingMetalClick = null
            livingMetalTarget = null
            return
        }
        livingMetalTarget = BlockPos.betweenClosed(clicked.offset(-1, -1, -1), clicked.offset(1, 1, 1))
            .firstOrNull { it != clicked && level.getBlockState(it).`is`(Blocks.LAPIS_ORE) }?.immutable()
    }

    private fun scanWyldMobs(level: ClientLevel, player: LivingEntity): List<ArmorStand> {
        val held = SkyBlockItemUtil.metadata(player.mainHandItem).id
        val wanted = buildList {
            if (larvas.value && held == LARVA_HOOK) add(LARVA_SKULL to EquipmentSlot.HEAD)
            if (odonatas.value && held == ODONATA_BOTTLE) add(ODONATA_SKULL to EquipmentSlot.MAINHAND)
        }
        if (wanted.isEmpty()) return emptyList()
        val skulls = SkyHanniRepo.skulls.value ?: return emptyList()
        return level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(WYLD_RANGE)) { it.isAlive }.filter { stand ->
            wanted.any { (key, slot) -> skulls.matches(key, skullHash(stand, slot)) }
        }
    }

    private fun skullHash(stand: ArmorStand, slot: EquipmentSlot): String? {
        val profile = stand.getItemBySlot(slot).get(DataComponents.PROFILE)?.partialProfile() ?: return null
        return profile.properties().get("textures").firstNotNullOfOrNull { SkullTextures.textureHash(it.value()) }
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

    private fun render(event: WorldRenderEvent) {
        val area = area()
        if (souls.value) MiningWaypointRender.render(event, soulMarks, MiningWaypointRender.Style.BOX, beacon = false)
        if (effigies.value && area == Area.STILLGORE_CHATEAU) {
            MiningWaypointRender.render(event, effigyMarks, MiningWaypointRender.Style.BOX, beacon = true)
        }
        if (mirrorverse.value && area == Area.MIRRORVERSE) renderRoutes(event)
        race?.render(event, RACE_LOOK_AHEAD, ARGB.opaque(raceColor.value))
        renderAreaHelpers(event)
        val mobs = mirroredMobs
        val cysts = blobbercysts
        if (mobs.isEmpty() && cysts.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context) {
            for (box in mobs) WorldRenderUtil.emitBox(this, box, MIRROR_COLOR, ColorUtil.withAlpha(MIRROR_COLOR, 0x30))
            for (cyst in cysts) {
                if (!cyst.isAlive) continue
                WorldRenderUtil.emitBox(this, cyst.interpolatedBox(event.tickDelta, inflate = 0.05), BLOBBERCYST_COLOR,
                    ColorUtil.withAlpha(BLOBBERCYST_COLOR, 0x30))
            }
        }
    }

    private fun renderAreaHelpers(event: WorldRenderEvent) {
        val metal = livingMetalTarget
        val cap = agaricus.position
        val mobs = wyldMobs
        if (metal == null && cap == null && mobs.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        val wyld = ARGB.opaque(wyldColor.value)
        val now = nowMs()
        WorldRenderUtil.drawGizmos(event.context) {
            if (metal != null) WorldRenderUtil.emitBlockBox(this, metal.x, metal.y, metal.z, METAL_COLOR, ColorUtil.withAlpha(METAL_COLOR, 0x50))
            if (cap != null) {
                val label = agaricus.elapsedMs(now)?.let { String.format(Locale.ROOT, "%.1fs", it / 1000.0) } ?: "click!"
                val color = if (agaricus.ripe) HEAL_COLOR else MIRROR_COLOR
                WorldRenderUtil.emitDistanceText(this, camera, cap.x + 0.5, cap.y + 1.1, cap.z + 0.5, label, color)
            }
            for (mob in mobs) {
                if (!mob.isAlive) continue
                WorldRenderUtil.emitBox(this, mob.interpolatedBox(event.tickDelta, inflate = 0.1), wyld, ColorUtil.withAlpha(wyld, 0x30))
            }
        }
    }

    private fun renderRoutes(event: WorldRenderEvent) {
        val color = ARGB.opaque(routeColor.value)
        val fill = ColorUtil.withAlpha(color, 0x50)
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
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
    private const val INFO = "Rift Info"
    private const val WEST_VILLAGE = "West Village"
    private const val DREADFARM = "Dreadfarm"
    private const val LIVING_CAVE = "Living Cave"
    private const val MOUNTAINTOP = "Mountaintop"
    private const val WYLD_WOODS = "Wyld Woods"
    private const val TIME_GUN = "TIME_GUN"
    private const val FARMING_WAND = "FARMING_WAND"
    private const val LARVA_HOOK = "LARVA_HOOK"
    private const val ODONATA_BOTTLE = "EMPTY_ODONATA_BOTTLE"
    private const val LARVA_SKULL = "RIFT_LARVA"
    private const val ODONATA_SKULL = "MOB_ODONATA"
    private const val WYLD_RANGE = 32.0
    private const val RACE_DETECTION_RANGE = 5.0
    private const val RACE_LOOK_AHEAD = 4
    private const val LIVING_METAL_MS = 4_000L
    private const val KLOON_CORRECT = 0xFF55FF55.toInt()
    private const val KLOON_WRONG = 0xFFFF5555.toInt()
    private const val KLOON_MATCH = 0xFFFFFF55.toInt()
    private const val METAL_COLOR = 0xFF5555FF.toInt()
    private const val SCAN_INTERVAL = 4
    private const val DANCE_LINES = 3
    private const val BACK_BUTTON_SLOT = 39
    private const val CRAFTING_ROOM_RANGE = 25.0
    private const val MANIA_RANGE = 16.0
    private const val ROUTE_RANGE = 64.0
    private const val EFFIGY_COLOR = 0xFFFF5555.toInt()
    private const val HEAL_COLOR = 0xFFAA0000.toInt()
    private const val SHY_COLOR = 0xFFFFFF55.toInt()
    private const val MIRROR_COLOR = 0xFF55FFFF.toInt()
    private const val BLOBBERCYST_COLOR = 0xFF55FF55.toInt()
}

internal class RiftTimerInput {
    private val timer = RiftTimer()
    private var raceActive = false

    fun onActionbar(text: String, now: Long) {
        if (!raceActive) timer.onActionbar(text, now)
    }

    fun onExperienceLevel(level: Int, now: Long) {
        if (raceActive && level >= 0) timer.onActionbar("${level}sф Left", now)
    }

    fun onRaceEvent(event: RiftRace.Event?) {
        if (event != null) raceActive = event == RiftRace.Event.START
    }

    fun lines(now: Long, showMax: Boolean): List<String> = timer.lines(now, showMax)

    fun reset() {
        raceActive = false
        timer.reset()
    }
}
