package dev.gsm.features.events

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.SkyBlockTextUpdateEvent
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.PetTracker
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.events.DianaLogic.Creature
import dev.gsm.features.events.DianaLogic.Message
import dev.gsm.features.events.diana.ArrowGuessSolver
import dev.gsm.features.events.diana.BurrowMap
import dev.gsm.features.events.diana.BurrowParticles
import dev.gsm.features.events.diana.BurrowType
import dev.gsm.features.events.diana.DianaParticle
import dev.gsm.features.events.diana.DianaWarps
import dev.gsm.features.events.diana.ParticleKind
import dev.gsm.features.events.diana.ParticleSignal
import dev.gsm.features.events.diana.SpadeGuessSolver
import dev.gsm.features.general.PreviousServersLogic
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.InputUtil
import dev.gsm.util.WaypointMarks
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.formatCoins
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.event.player.AttackBlockCallback
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.player.RemotePlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory
import kotlin.math.ceil

internal enum class DianaBurrowPart(val label: String) {
    WAYPOINTS("Burrow Waypoints"),
    SPADE_GUESS("Spade Guess"),
    ARROW_GUESS("Arrow Guess"),
    BEACON("Beacon Line"),
    SPADE_REMINDER("Use Spade Reminder"),
}

internal enum class DianaRareMobPart(val label: String, val shownByDefault: Boolean) {
    POPUP("Popup", true),
    HIGHLIGHT("Highlight", true),
    SHARE_COORDS("Share Coordinates", false),
    PARTY_WAYPOINTS("Waypoints from Party", true),
}

internal enum class DianaAlert(val label: String) {
    GRIFFIN_WARNING("Griffin Pet Warning"),
    SPHINX_ANSWER("Sphinx Answer"),
}

internal enum class DianaHide(val label: String) {
    COMMON_MOB_CHAT("Common Mob Dig Messages"),
    SPADE_SOUNDS("Spade Sounds"),
}

internal enum class DianaTrackerLine(val label: String, val shownByDefault: Boolean) {
    LOOT("Loot", true),
    RARE_MOB_PERCENTAGES("Rare Mob Percentages", false),
}

@GsmFeature
internal object Diana : Feature(
    "diana", "Diana Ritual", "tracks griffin burrows and alerts for rare mobs", Category.EVENTS,
    islands = setOf(SkyBlockIsland.HUB), defaultEnabled = true,
) {
    private val burrowParts = group("Burrows") {
        multiSelect("burrows", "Burrows", DianaBurrowPart.entries.map { it.label }, DianaBurrowPart.entries.mapTo(mutableSetOf()) { it.label })
    }
    private val warpKey = group("Burrows") {
        keybind("warp_key", "Warp to Guess Key") { burrow(DianaBurrowPart.SPADE_GUESS) || burrow(DianaBurrowPart.ARROW_GUESS) }
    }
    private val warps = group("Burrows") {
        multiSelect("warps", "Warps You Have", DianaWarps.names, DianaWarps.names.toSet()) {
            burrow(DianaBurrowPart.SPADE_GUESS) || burrow(DianaBurrowPart.ARROW_GUESS)
        }
    }
    private val clearOnWorldChange = group("Burrows") {
        toggle("clear_on_world_change", "Clear Burrows on Every World Change") { burrow(DianaBurrowPart.WAYPOINTS) }
    }

    private val rareMobParts = group("Rare Mobs") {
        multiSelect(
            "rare_mobs", "Rare Mobs", DianaRareMobPart.entries.map { it.label },
            DianaRareMobPart.entries.filter { it.shownByDefault }.mapTo(mutableSetOf()) { it.label },
        ).describedAs("share coordinates asks you to click a chat message to send them to party")
    }
    private val sharedMobTypes = group("Rare Mobs") {
        multiSelect(
            "shared_mob_types", "Mobs to Share", DianaLogic.rareCreatureNames, DianaLogic.rareCreatureNames.toSet(),
            { rareMob(DianaRareMobPart.SHARE_COORDS) },
        )
    }
    private val receivedMobTypes = group("Rare Mobs") {
        multiSelect(
            "received_mob_types", "Mobs to Show from Party", DianaLogic.rareCreatureNames, DianaLogic.rareCreatureNames.toSet(),
            { rareMob(DianaRareMobPart.PARTY_WAYPOINTS) },
        )
    }

    private val alerts = group("Chat and Sounds") {
        multiSelect("alerts", "Alerts", DianaAlert.entries.map { it.label }, DianaAlert.entries.mapTo(mutableSetOf()) { it.label })
    }
    private val hidden = group("Chat and Sounds") {
        multiSelect("hide", "Hide", DianaHide.entries.map { it.label }).describedAs("spade sounds are the spade dings and bugged music")
    }

    private val showHud = group("Tracker") { toggle("show_hud", "Diana HUD", true) }
    private val dianaHud = group("Tracker") {
        hud("diana_hud", "Diana Tracker", HudBounds(x = 8f, y = 8f), listOf(
            "Chain: 2/4", "Burrows: 12", "Mobs: 23", "Minos Inquisitor: 1 (4 since)", "Griffin Feather x3: 45K",
            "Minos Relic x1: 1.2M", "Coins: 340K", "Profit: 1.6M", "Per burrow: 133K",
        ), toggle = showHud)
    }
    private val trackerLines = group("Tracker") {
        multiSelect(
            "tracker_lines", "Tracker Lines", DianaTrackerLine.entries.map { it.label },
            DianaTrackerLine.entries.filter { it.shownByDefault }.mapTo(mutableSetOf()) { it.label },
            showHud::value,
        )
    }

    private val rareMobColor = group("Colors") {
        color("inquisitor_color", "Rare Mob Color", 0xFFFF6060.toInt(), {
            rareMob(DianaRareMobPart.POPUP) || rareMob(DianaRareMobPart.HIGHLIGHT) || rareMob(DianaRareMobPart.PARTY_WAYPOINTS)
        })
    }
    private val startColor = group("Colors") { color("start_color", "Start Color", 0xFF55FF55.toInt(), { burrow(DianaBurrowPart.WAYPOINTS) }) }
    private val mobColor = group("Colors") { color("mob_color", "Mob Color", 0xFFFF5555.toInt(), { burrow(DianaBurrowPart.WAYPOINTS) }) }
    private val treasureColor = group("Colors") {
        color("treasure_color", "Treasure Color", 0xFFFFAA00.toInt(), { burrow(DianaBurrowPart.WAYPOINTS) })
    }
    private val guessColor = group("Colors") {
        color("guess_color", "Guess Color", 0xFFFFFFFF.toInt(), {
            burrow(DianaBurrowPart.SPADE_GUESS) || burrow(DianaBurrowPart.ARROW_GUESS) || burrow(DianaBurrowPart.WAYPOINTS)
        })
    }

    private val SPADES = setOf("ANCESTRAL_SPADE", "ARCHAIC_SPADE", "DEIFIC_SPADE")

    private data class SharedMark(val mob: DianaLogic.SharedMob, val expiresMs: Long)

    private val logger = LoggerFactory.getLogger("GSM Diana")
    private val particleTap = ParticlePacketTap(logger, "diana burrow")
    private val burrows = BurrowMap()
    private val spadeSolver = SpadeGuessSolver(::canHoldBurrow)
    private val arrowSolver = ArrowGuessSolver(::canHoldBurrow)
    private val pets = PetTracker()

    private var session = DianaLogic.Session()
    private var hubServer: String? = null
    private var checkHubServer = false
    private val rareMobScan = DianaLogic.RareMobScan()
    private var throwGuess: BurrowMap.Guess? = null
    private var lastDug: BlockPos? = null
    private var spadeHeldTicks = 0
    private var arrowDueMs: Long? = null
    private var lastPetWarningMs: Long? = null
    private var sphinxPending: Pair<String, Long>? = null
    private var sharedMobs = emptyList<SharedMark>()
    private var renderedVersion = -1
    private var renderedOptions = emptyList<Any>()
    private var renderedShared = false

    @Volatile
    private var nearbyRareMobs = emptyList<LivingEntity>()

    @Volatile
    private var marks = emptyList<WaypointMarks.Mark>()

    init {
        group("Burrows") { action("clear", "Clear Burrows") { clearBurrows() } }
        group("Tracker") { action("reset_tracker", "Reset Tracker") { session = DianaLogic.Session() } }
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ChatReceiveCheck>(GsmMod.events) { check ->
            if (hides(DianaHide.COMMON_MOB_CHAT) && DianaLogic.isCommonMobDig(check.message.plain)) check.hide()
        }
        listen<TabListUpdateEvent>(GsmMod.events) { pets.updateTab(it.lines) }
        listen<SkyBlockTextUpdateEvent>(GsmMod.events) { syncHubServer() }
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<KeyPressEvent>(GsmMod.events) { event ->
            if (event.consumed || Minecraft.getInstance().gui.screen() != null || !InputUtil.matchesKey(warpKey.value, event.key)) {
                return@listen
            }
            event.consume()
            warpToGuess()
        }
        listen<SoundPlayCheck>(GsmMod.events, handler = ::onSound)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> {
            checkHubServer = hubServer != null && !clearOnWorldChange.value
            if (checkHubServer) burrows.clearGuesses() else clearBurrows()
            clearWorld()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            clearBurrows()
            clearWorld()
            hubServer = null
            checkHubServer = false
            session = DianaLogic.Session()
        }
        UseItemCallback.EVENT.register { player, level, hand -> onUseSpade(player, level, hand) }
        UseBlockCallback.EVENT.register { player, level, hand, _ -> onUseSpade(player, level, hand) }
        AttackBlockCallback.EVENT.register { player, level, hand, pos, _ ->
            if (level is ClientLevel && player is LocalPlayer && hand == InteractionHand.MAIN_HAND && active() && holdingSpade(player)) {
                lastDug = pos.immutable()
            }
            InteractionResult.PASS
        }
        HudManager.registerLineHud(this, dianaHud, "Diana", preview = ::previewLines, lines = ::hudLines)
    }

    private fun activeGuessTarget(): BlockPos? =
        throwGuess?.takeIf { burrow(DianaBurrowPart.SPADE_GUESS) && it in burrows.guesses }?.pos
            ?: burrows.guesses.lastOrNull(::showsGuess)?.pos

    private fun warpToGuess() {
        val player = Minecraft.getInstance().player ?: return
        val target = activeGuessTarget()
        if (target == null) {
            ClientFeedback.sendActionbar("no burrow guess yet")
            return
        }
        val warp = DianaWarps.best(Vec3.atCenterOf(target), player.position(), warps.value)
        if (warp == null) {
            ClientFeedback.sendActionbar("walking is faster")
            return
        }
        ClientFeedback.sendServerCommand("warp ${warp.name}")
    }

    override fun onEnable() {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island != SkyBlockIsland.HUB) return
        pets.updateTab(GsmMod.skyBlock.tabLines)
        syncHubServer()
    }

    override fun onDisable() {
        clearWorld()
        clearBurrows()
        hubServer = null
        checkHubServer = false
    }

    private fun active() = enabled && GsmMod.skyBlock.island == SkyBlockIsland.HUB

    private fun burrow(part: DianaBurrowPart): Boolean = part.label in burrowParts.value

    private fun rareMob(part: DianaRareMobPart): Boolean = part.label in rareMobParts.value

    private fun alert(alert: DianaAlert): Boolean = alert.label in alerts.value

    private fun hides(hide: DianaHide): Boolean = hide.label in hidden.value

    private fun trackerLine(line: DianaTrackerLine): Boolean = line.label in trackerLines.value

    private fun syncHubServer() {
        val server = PreviousServersLogic.serverId(GsmMod.skyBlock.scoreboardLines)
        if (server != null && hubServer != null && server != hubServer) clearBurrows()
        if (checkHubServer && server == null) clearBurrows()
        if (server != null) hubServer = server
        checkHubServer = false
    }

    private fun clearWorld() {
        particleTap.detach()
        session = session.copy(chain = null)
        rareMobScan.reset()
        nearbyRareMobs = emptyList()
        spadeSolver.reset()
        arrowSolver.clear()
        throwGuess = null
        lastDug = null
        spadeHeldTicks = 0
        arrowDueMs = null
        sphinxPending = null
        lastPetWarningMs = null
        sharedMobs = emptyList()
        pets.reset()
        refreshMarks()
    }

    private fun clearBurrows() {
        burrows.clear()
        throwGuess = null
        refreshMarks()
    }

    private fun onTick(event: ClientTickEvent) {
        if (checkHubServer) syncHubServer()
        val client = event.client
        val player = client.player ?: return
        val level = client.level ?: return
        val now = nowMs()
        val trackingParticles = burrow(DianaBurrowPart.WAYPOINTS) || burrow(DianaBurrowPart.SPADE_GUESS) || burrow(DianaBurrowPart.ARROW_GUESS)
        if (trackingParticles) attachParticleTap(client, level) else particleTap.detach()
        spadeHeldTicks = if (holdingSpade(player)) spadeHeldTicks + 1 else 0
        burrows.tickUnseen(player.position(), trackingParticles && spadeHeldTicks >= PARTICLES_SHOWN_TICKS)
        burrows.expire(now)
        if (burrow(DianaBurrowPart.SPADE_GUESS)) spadeSolver.checkShortTrail(now)?.let { placeSpadeGuess(it, now) }
        arrowDueMs?.let { due ->
            if (now < due) return@let
            arrowDueMs = null
            remindSpade()
        }
        sharedMobs = sharedMobs.filter { it.expiresMs > now }
        refreshMarks()
        findRareMobs(player, level)
    }

    private fun attachParticleTap(client: Minecraft, level: ClientLevel) {
        particleTap.attach(client) { packet, isCurrent ->
            val particle = dianaParticle(packet) ?: return@attach
            val signal = BurrowParticles.classify(particle) ?: return@attach
            client.execute {
                if (client.level === level && isCurrent() && active()) onParticle(particle, signal)
            }
        }
    }

    private fun dianaParticle(packet: ClientboundLevelParticlesPacket): DianaParticle? {
        val kind = when (packet.particle.type) {
            ParticleTypes.ENCHANT -> ParticleKind.ENCHANT
            ParticleTypes.ENCHANTED_HIT -> ParticleKind.ENCHANTED_HIT
            ParticleTypes.CRIT -> ParticleKind.CRIT
            ParticleTypes.DRIPPING_LAVA -> ParticleKind.DRIPPING_LAVA
            ParticleTypes.DUST -> ParticleKind.DUST
            ParticleTypes.LARGE_SMOKE -> ParticleKind.LARGE_SMOKE
            else -> return null
        }
        //? if >=26.3 {
        /*val speed = packet.xMaxSpeed
        *///?} else {
        val speed = packet.maxSpeed
        //?}
        return DianaParticle(kind, packet.x, packet.y, packet.z, packet.xDist, packet.yDist, packet.zDist, speed, packet.count)
    }

    private fun onParticle(particle: DianaParticle, signal: ParticleSignal) {
        val player = Minecraft.getInstance().player ?: return
        if (!hasSpade(player)) return
        val now = nowMs()
        val position = Vec3(particle.x, particle.y, particle.z)
        when (signal) {
            is ParticleSignal.Burrow -> {
                val pos = particle.burrowBlock
                if (burrow(DianaBurrowPart.WAYPOINTS) || burrows.burrow(pos) != null) foundBurrow(pos, signal.type, now)
            }
            ParticleSignal.Gone -> burrows.remove(particle.burrowBlock, now)
            ParticleSignal.SpadeTrail -> if (burrow(DianaBurrowPart.SPADE_GUESS)) spadeSolver.particle(position, now)?.let { placeSpadeGuess(it, now) }
            is ParticleSignal.Arrow -> if (burrow(DianaBurrowPart.ARROW_GUESS) && nearDig(player, position)) {
                arrowSolver.particle(position, signal.color, now)?.let { candidates -> arrowGuessed(candidates, now) }
            }
        }
        refreshMarks()
    }

    private fun foundBurrow(pos: BlockPos, type: BurrowType, now: Long) {
        if (burrows.particle(pos, type, now) == BurrowMap.Found.NONE) return
        if (throwGuess?.let { it !in burrows.guesses } == true) throwGuess = null
    }

    private fun nearDig(player: LocalPlayer, position: Vec3): Boolean {
        val dug = lastDug ?: return position.distanceToSqr(player.position()) <= ARROW_PLAYER_RANGE * ARROW_PLAYER_RANGE
        return Vec3.atCenterOf(dug).distanceToSqr(position) <= ARROW_DIG_RANGE * ARROW_DIG_RANGE
    }

    private fun placeSpadeGuess(pos: BlockPos, now: Long) {
        throwGuess?.let(burrows::removeGuess)
        throwGuess = burrows.addGuess(BurrowMap.GuessSource.SPADE, listOf(pos), now)
        refreshMarks()
    }

    private fun arrowGuessed(candidates: List<BlockPos>, now: Long) {
        arrowDueMs = null
        if (candidates.isEmpty()) {
            remindSpade()
            return
        }
        burrows.addGuess(BurrowMap.GuessSource.ARROW, candidates, now)
    }

    private fun onUseSpade(player: Player, level: Level, hand: InteractionHand): InteractionResult {
        if (level !is ClientLevel || player !is LocalPlayer || hand != InteractionHand.MAIN_HAND || !active() || !holdingSpade(player)) {
            return InteractionResult.PASS
        }
        val now = nowMs()
        if ((burrow(DianaBurrowPart.SPADE_GUESS) || hides(DianaHide.SPADE_SOUNDS)) && spadeSolver.use(player.eyePosition, player.lookAngle, now)) {
            throwGuess?.let(burrows::removeGuess)
            throwGuess = null
            refreshMarks()
        }
        warnWithoutGriffin(now)
        return InteractionResult.PASS
    }

    private fun warnWithoutGriffin(now: Long) {
        if (!alert(DianaAlert.GRIFFIN_WARNING)) return
        val status = pets.status ?: return
        if (status.pet?.name == GRIFFIN) return
        if (lastPetWarningMs?.let { now - it < PET_WARNING_INTERVAL_MS } == true) return
        lastPetWarningMs = now
        PopupManager.toast("no griffin pet", "equip a griffin for diana", accentColor = mobColor.value)
    }

    private fun onSound(check: SoundPlayCheck) {
        val sound = check.sound
        val path = sound.identifier.path
        val now = nowMs()
        if (path == HARP_NOTE && spadeSolver.isTracing(now)) {
            val player = Minecraft.getInstance().player ?: return
            if (player.eyePosition.distanceToSqr(sound.x, sound.y, sound.z) <= NOTE_RANGE * NOTE_RANGE) {
                //? if >=26.3 {
                /*sound.getOrResolve(Minecraft.getInstance().soundManager)
                *///?} else {
                sound.resolve(Minecraft.getInstance().soundManager)
                //?}
                spadeSolver.note(sound.pitch, now)
                if (hides(DianaHide.SPADE_SOUNDS)) check.cancel()
            }
            return
        }
        val realMusic = sound.isRelative && sound.x == 0.0 && sound.y == 0.0 && sound.z == 0.0
        if (hides(DianaHide.SPADE_SOUNDS) && path.startsWith(MUSIC) && !realMusic && Minecraft.getInstance().player?.let(::hasSpade) == true) check.cancel()
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        val plain = event.plain
        pets.updateChat(plain)
        readSphinx(plain)
        DianaLogic.sharedMob(plain)?.let(::receiveSharedMob)
        val message = DianaLogic.parse(plain) ?: return
        val now = nowMs()
        val mobsBefore = (message as? Message.Spawn)?.let { session.since(it.creature) }
        session = session.record(message)
        when (message) {
            is Message.Burrow -> dugBurrow(message.finished, now)
            Message.BurrowDug -> dugBurrow(finished = false, now = now)
            is Message.Spawn -> {
                dugPos()?.let { burrows.markType(it, BurrowType.MOB, now) }
                if (message.creature.rare) rareMobSpawned(message.creature, mobsBefore ?: 0)
            }
            is Message.Treasure, is Message.Coins -> dugPos()?.let { burrows.markType(it, BurrowType.TREASURE, now) }
            is Message.Dye -> if (message.player.equals(Minecraft.getInstance().player?.name?.string, ignoreCase = true)) {
                session = session.looted(DianaLogic.Drop.MYTHOLOGICAL_DYE)
            }
            Message.Death -> dugPos()?.takeIf { burrows.burrow(it)?.type == BurrowType.MOB }?.let { burrows.remove(it, now) }
            Message.Cleared -> clearBurrows()
            is Message.MobDrop -> Unit
        }
        refreshMarks()
    }

    private fun dugBurrow(finished: Boolean, now: Long) {
        dugPos()?.let { burrows.remove(it, now) }
        if (!finished) {
            arrowSolver.reset()
            if (burrow(DianaBurrowPart.ARROW_GUESS)) arrowDueMs = now + ARROW_WAIT_MS
            return
        }
        arrowDueMs = null
        val player = Minecraft.getInstance().player ?: return
        val nearest = burrows.nearest(player.position())
        if (nearest == null || Vec3.atCenterOf(nearest).distanceToSqr(player.position()) > NEARBY_TARGET * NEARBY_TARGET) remindSpade()
    }

    private fun dugPos(): BlockPos? {
        val pos = lastDug ?: return null
        val player = Minecraft.getInstance().player ?: return null
        return pos.takeIf { Vec3.atCenterOf(it).distanceToSqr(player.position()) <= DIG_RANGE * DIG_RANGE }
    }

    private fun remindSpade() {
        if (burrow(DianaBurrowPart.SPADE_REMINDER)) {
            ClientFeedback.sendTitle("", "use spade", ChatFormatting.YELLOW, ChatFormatting.YELLOW, fadeIn = 0, stay = 30, fadeOut = 5)
        }
    }

    private fun rareMobSpawned(creature: Creature, mobsSince: Int) {
        val name = creature.displayName.lowercase()
        if (rareMob(DianaRareMobPart.POPUP)) {
            PopupManager.banner(
                creature.displayName,
                subtitle = "after $mobsSince mobs",
                accentColor = rareMobColor.value,
                sound = SoundEvents.EXPERIENCE_ORB_PICKUP,
            )
        }
        if (rareMob(DianaRareMobPart.SHARE_COORDS) && creature.displayName in sharedMobTypes.value) {
            val position = Minecraft.getInstance().player?.blockPosition() ?: return
            val text = ClientFeedback.formatCoords(position.x, position.y, position.z, "${creature.displayName}!")
            ClientFeedback.prefillChat("click to share $name coords", "/pc $text")
        }
    }

    private fun receiveSharedMob(mob: DianaLogic.SharedMob) {
        if (!rareMob(DianaRareMobPart.PARTY_WAYPOINTS) || mob.creature.displayName !in receivedMobTypes.value) return
        if (mob.player.equals(Minecraft.getInstance().player?.name?.string, ignoreCase = true)) return
        val now = nowMs()
        sharedMobs = sharedMobs.filterNot { it.mob.player == mob.player } + SharedMark(mob, now + SHARED_MOB_MS)
    }

    private fun readSphinx(plain: String) {
        if (!alert(DianaAlert.SPHINX_ANSWER)) return
        val now = nowMs()
        DianaLogic.sphinxAnswer(plain)?.let {
            sphinxPending = it to now
            return
        }
        val (answer, askedMs) = sphinxPending ?: return
        if (now - askedMs > SPHINX_WINDOW_MS) {
            sphinxPending = null
            return
        }
        val letter = DianaLogic.sphinxOption(plain, answer) ?: return
        sphinxPending = null
        ClientFeedback.sendClientMessage("sphinx answer: $letter) ${answer.lowercase()}")
    }

    private fun refreshMarks() {
        val options = listOf(
            burrow(DianaBurrowPart.WAYPOINTS), burrow(DianaBurrowPart.SPADE_GUESS), burrow(DianaBurrowPart.ARROW_GUESS),
            startColor.value, mobColor.value, treasureColor.value, guessColor.value,
        )
        val visibleShared = if (rareMob(DianaRareMobPart.PARTY_WAYPOINTS)) {
            sharedMobs.filter { it.mob.creature.displayName in receivedMobTypes.value }
        } else emptyList()
        if (burrows.version == renderedVersion && options == renderedOptions && visibleShared.isEmpty() && !renderedShared) return
        renderedVersion = burrows.version
        renderedOptions = options
        renderedShared = visibleShared.isNotEmpty()
        val now = nowMs()
        marks = buildList {
            if (burrow(DianaBurrowPart.WAYPOINTS)) {
                for (burrow in burrows.allBurrows) add(mark(burrow.pos, burrow.type.label, burrowColor(burrow.type)))
            }
            for (guess in burrows.guesses) {
                if (showsGuess(guess)) add(mark(guess.pos, guess.source.label, guessColor.value))
            }
            for (shared in visibleShared) {
                val seconds = ceil((shared.expiresMs - now) / 1000.0).toInt()
                val label = "${shared.mob.creature.displayName.lowercase()} from ${shared.mob.player} ${seconds}s"
                add(WaypointMarks.Mark(Position(shared.mob.x, shared.mob.y, shared.mob.z), label, rareMobColor.value))
            }
        }
    }

    private fun showsGuess(guess: BurrowMap.Guess) = when (guess.source) {
        BurrowMap.GuessSource.SPADE -> burrow(DianaBurrowPart.SPADE_GUESS)
        BurrowMap.GuessSource.ARROW -> burrow(DianaBurrowPart.ARROW_GUESS)
    }

    private fun mark(pos: BlockPos, label: String, color: Int) = WaypointMarks.Mark(Position(pos.x, pos.y, pos.z), label, color)

    private fun burrowColor(type: BurrowType) = when (type) {
        BurrowType.START -> startColor.value
        BurrowType.MOB -> mobColor.value
        BurrowType.TREASURE -> treasureColor.value
        BurrowType.UNKNOWN -> guessColor.value
    }

    private fun canHoldBurrow(pos: BlockPos): Boolean {
        if (!ArrowGuessSolver.inHub(pos)) return false
        val level = Minecraft.getInstance().level ?: return true
        if (!level.isLoaded(pos)) return true
        return level.getBlockState(pos).`is`(Blocks.GRASS_BLOCK) && level.getBlockState(pos.above()).isAir
    }

    private fun holdingSpade(player: Player) = SkyBlockItemUtil.metadata(player.mainHandItem).id in SPADES

    private fun hasSpade(player: Player) = (0 until HOTBAR_SIZE).any { SkyBlockItemUtil.metadata(player.inventory.getItem(it)).id in SPADES }

    private fun bestWarpLine(): HudLine? {
        if (InputUtil.canonicalName(warpKey.value).isEmpty()) return null
        val player = Minecraft.getInstance().player ?: return null
        val target = activeGuessTarget() ?: return null
        val warp = DianaWarps.best(Vec3.atCenterOf(target), player.position(), warps.value) ?: return null
        val name = if (warp.name == "da") "DA" else warp.name.replaceFirstChar(Char::uppercase)
        val keyLabel = InputUtil.displayName(warpKey.value)
        return HudLine(listOf(
            HudSpan("Warp: ", HudText.LABEL),
            HudSpan(name, HudText.GOOD),
            HudSpan(" [$keyLabel]", HudText.WARN),
        ))
    }

    private fun hudLines(): List<HudLine> {
        val warpPrompt = bestWarpLine()
        val current = session
        if (current == DianaLogic.Session()) return listOfNotNull(warpPrompt)
        val prices = GsmMod.prices.snapshot
        val loot = current.loot.entries.map { (drop, amount) -> Triple(drop, amount, prices.unitPrice(drop.itemId)?.times(amount)) }
            .sortedByDescending { it.third ?: 0.0 }
        val profit = current.coins + loot.sumOf { it.third ?: 0.0 }
        return buildList {
            if (warpPrompt != null) add(warpPrompt)
            current.chain?.let { add(chainLine(it.current, it.total)) }
            add(HudText.line("Burrows", current.burrows.toString(), HudText.AQUA))
            add(HudText.line("Mobs", current.totalMobs.toString(), HudText.AQUA))
            for (creature in Creature.entries.filter(Creature::rare)) {
                val count = current.mobs[creature] ?: 0
                if (count == 0 && current.mobsSinceRare.isEmpty()) continue
                val share = if (trackerLine(DianaTrackerLine.RARE_MOB_PERCENTAGES)) DianaLogic.percentOf(count, current.totalMobs)?.let { ", $it" }.orEmpty() else ""
                add(rareMobLine(creature, count, current.since(creature), share))
            }
            if (trackerLine(DianaTrackerLine.LOOT)) {
                for ((drop, amount, value) in loot) add(lootLine(drop, amount, value))
            }
            if (current.coins > 0) add(coinsLine("Coins", current.coins.toDouble()))
            add(coinsLine("Profit", profit))
            if (current.burrows > 0) add(coinsLine("Per burrow", profit / current.burrows))
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        chainLine(2, 4),
        HudText.line("Burrows", "12", HudText.AQUA),
        HudText.line("Mobs", "23", HudText.AQUA),
        rareMobLine(Creature.MINOS_INQUISITOR, 1, 4, ""),
        lootLine(DianaLogic.Drop.GRIFFIN_FEATHER, 3, 45_000.0),
        lootLine(DianaLogic.Drop.MINOS_RELIC, 1, 1_200_000.0),
        coinsLine("Coins", 340_000.0),
        coinsLine("Profit", 1_600_000.0),
        coinsLine("Per burrow", 133_000.0),
    )

    private fun chainLine(current: Int, total: Int): HudLine = HudText.line("Chain", "$current/$total", HudText.progressColor(current, total))

    private fun rareMobLine(creature: Creature, count: Int, since: Int, share: String): HudLine = HudLine(listOf(
        HudSpan("${creature.displayName}: ", HudText.LABEL),
        HudSpan(count.toString(), if (count > 0) HudText.GOOD else HudText.MUTED),
        HudSpan(" ($since since$share)", HudText.MUTED),
    ))

    private fun lootLine(drop: DianaLogic.Drop, amount: Int, value: Double?): HudLine = HudItems.line(
        drop.displayName,
        HudSpan(" x$amount: ", HudText.LABEL),
        if (value == null) HudSpan("?", HudText.MUTED) else HudSpan(formatCoins(value), HudText.COINS),
        id = drop.itemId,
    )

    private fun coinsLine(label: String, coins: Double): HudLine =
        HudText.line(label, formatCoins(coins), if (coins < 0) HudText.BAD else HudText.COINS)

    private fun findRareMobs(player: LocalPlayer, level: ClientLevel) {
        if (!rareMob(DianaRareMobPart.HIGHLIGHT)) {
            rareMobScan.reset()
            nearbyRareMobs = emptyList()
            return
        }
        if (!rareMobScan.shouldScan()) return
        nearbyRareMobs = level.getEntitiesOfClass(LivingEntity::class.java, player.boundingBox.inflate(HIGHLIGHT_RANGE)) { entity ->
            if (entity is ArmorStand || !entity.isAlive || entity.distanceToSqr(player) > HIGHLIGHT_RANGE * HIGHLIGHT_RANGE) {
                return@getEntitiesOfClass false
            }
            val name = entity.customName?.string ?: (entity as? RemotePlayer)?.name?.string
            name != null && DianaLogic.rareMob(name) != null
        }
    }

    private fun render(event: WorldRenderEvent) {
        if (!checkHubServer) WaypointMarks.render(event, marks, WaypointMarks.Style.BOX, burrow(DianaBurrowPart.BEACON))
        val targets = nearbyRareMobs
        if (!rareMob(DianaRareMobPart.HIGHLIGHT) || targets.isEmpty()) return
        val color = ARGB.opaque(rareMobColor.value)
        val fill = ColorUtil.withAlpha(color, 0x24)
        WorldRenderUtil.drawGizmos(event.context) {
            for (entity in targets) {
                if (!entity.isAlive) continue
                WorldRenderUtil.emitBox(this, entity.interpolatedBox(event.tickDelta, inflate = 0.06), color, fill)
            }
        }
    }

    private const val GRIFFIN = "Griffin"
    private const val HARP_NOTE = "block.note_block.harp"
    private const val MUSIC = "music"
    private const val HOTBAR_SIZE = 9
    private const val HIGHLIGHT_RANGE = 48.0
    private const val PARTICLES_SHOWN_TICKS = 30
    private const val ARROW_PLAYER_RANGE = 6.0
    private const val ARROW_DIG_RANGE = 7.0
    private const val ARROW_WAIT_MS = 1500L
    private const val DIG_RANGE = 9.0
    private const val NEARBY_TARGET = 90.0
    private const val NOTE_RANGE = 48.0
    private const val PET_WARNING_INTERVAL_MS = 30_000L
    private const val SHARED_MOB_MS = 75_000L
    private const val SPHINX_WINDOW_MS = 30_000L
}
