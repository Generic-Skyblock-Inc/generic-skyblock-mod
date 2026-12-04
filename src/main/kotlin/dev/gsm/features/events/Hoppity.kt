package dev.gsm.features.events

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.SkullTextures
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.mining.MiningWaypointRender
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory
import java.io.IOException

@GsmFeature
internal object Hoppity : Feature(
    "hoppitys_hunt", "Hoppity's Hunt", "chocolate egg tracking and waypoints", Category.EVENTS,
    defaultEnabled = true,
) {
    private val hoppityHud = group("Egg Hunt") {
        hud("hoppity_hud", "Chocolate Eggs", HudBounds(x = 8f, y = 124f), listOf("Uncollected: Lunch", "Collected: Breakfast"))
    }
    private val eggSpawnAlerts = group("Egg Hunt") { toggle("egg_spawn_alerts", "Egg Spawn Popups", true) }
    private val eggLocator = group("Egg Hunt") {
        toggle("egg_locator", "Egg Locator Waypoint", true)
    }
    private val eggFinder = group("Egg Hunt") {
        toggle("egg_finder", "Visible Egg Waypoints", true)
    }
    private val compactChat = group("Chat") { toggle("compact_chat", "Compact Hoppity Chat") }
    private val callWarning = group("Chat") { toggle("call_warning", "Hoppity Call Warning", true) }
    private val eventSummary = group("Summary") { toggle("event_summary", "Summary When the Hunt Ends", true) }

    private data class LocatorGuess(val position: BlockPos, val expiresAt: Long)

    private val logger = LoggerFactory.getLogger("GSM Hoppity")
    private val particleTap = ParticlePacketTap(logger, "hoppity egg locator")
    private val eggs = HoppityLogic.EggTracker()
    private val compact = HoppityChat.CompactChat()
    private val summary = HoppityChat.SummaryTracker()
    private val summaryStore by lazy { HoppitySummaryStore(GsmPaths.default.run { resolveFile(hoppitySummaryFile) }) }
    private val trail = EggLocatorTrail()
    private var summaryLoaded = false
    private var summaryLoadTried = false
    private var locatorGuess: LocatorGuess? = null
    private val eggStands = mutableMapOf<Int, BlockPos>()
    private val collectedStands = mutableSetOf<Int>()
    private var marks = emptyList<MiningWaypointRender.Mark>()
    private var callEndsAt: Long? = null
    private var nextCallSoundAt = 0L
    private var ticks = 0

    init {
        group("Summary") { action("show_summary", "Show Summary") { showSummary() } }
        listen<ChatReceiveCheck>(GsmMod.events, handler = ::filterChat)
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<WorldRenderEvent>(GsmMod.events) { event ->
            if (GsmMod.skyBlock.inSkyBlock) MiningWaypointRender.render(event, marks, MiningWaypointRender.Style.BOX, false)
        }
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        UseItemCallback.EVENT.register { player, level, hand ->
            if (level is ClientLevel && player is LocalPlayer && hand == InteractionHand.MAIN_HAND && locatorActive() &&
                SkyBlockItemUtil.metadata(player.mainHandItem).id == EGG_LOCATOR
            ) trail.use(nowMs())
            InteractionResult.PASS
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, hoppityHud, preview = ::previewLines, lines = ::hudLines)
    }

    override fun onDisable() = clear()

    private fun clear() {
        eggs.clear()
        compact.clear()
        summary.clearPending()
        clearWorld()
    }

    private fun clearWorld() {
        particleTap.detach()
        clearEggMarks()
        callEndsAt = null
    }

    private fun locatorActive() = enabled && eggLocator.value && GsmMod.skyBlock.inSkyBlock &&
        HoppityLogic.huntYear(System.currentTimeMillis()) != null

    private fun filterChat(check: ChatReceiveCheck) {
        if (!compactChat.value || check.message.actionbar) return
        val message = HoppityChat.parse(check.message.plain)?.takeIf(HoppityChat::isCompactable) ?: return
        check.hide()
        compact.accept(message, nowMs())?.let(ClientFeedback::sendClientMessage)
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !GsmMod.skyBlock.inSkyBlock) return
        val wallNow = System.currentTimeMillis()
        HoppityLogic.parse(event.plain)?.let { message ->
            if (eggs.record(message, wallNow) && eggSpawnAlerts.value && message.event == HoppityLogic.EggEvent.SPAWNED) {
                PopupManager.toast("Chocolate Egg Spawned", message.meal.displayName, tag = "hoppity_egg_${message.meal.name}")
            }
            if (message.event == HoppityLogic.EggEvent.ALREADY_COLLECTED) eggCollected()
        }
        val message = HoppityChat.parse(event.plain) ?: return
        when (message) {
            is HoppityChat.Message.EggFound -> eggCollected()
            HoppityChat.Message.CallStarted -> if (callWarning.value) startCall()
            HoppityChat.Message.CallAnswered -> callEndsAt = null
            else -> Unit
        }
        loadSummary()
        if (summaryLoaded && summary.record(message, HoppityLogic.huntYear(wallNow))) saveSummary()
    }

    private fun eggCollected() {
        locatorGuess = null
        trail.reset()
        val player = Minecraft.getInstance().player
        if (player != null) {
            val nearby = eggStands.entries.minByOrNull { it.value.distToCenterSqr(player.position()) }
            if (nearby != null && nearby.value.distToCenterSqr(player.position()) <= COLLECT_RANGE_SQ) {
                collectedStands += nearby.key
                eggStands.remove(nearby.key)
            }
        }
        refreshMarks()
    }

    private fun startCall() {
        val now = nowMs()
        if (callEndsAt == null) ClientFeedback.sendTitle("hoppity calling", stay = 60)
        callEndsAt = now + CALL_MS
        nextCallSoundAt = now
    }

    private fun onTick(event: ClientTickEvent) {
        val client = event.client
        val now = nowMs()
        val wallNow = System.currentTimeMillis()
        val inHunt = eggs.updateHunt(wallNow)
        compact.expire(now)?.let(ClientFeedback::sendClientMessage)
        tickCall(now)
        if (!GsmMod.skyBlock.inSkyBlock || !inHunt) {
            particleTap.detach()
            if (GsmMod.skyBlock.inSkyBlock) reportSummary(wallNow)
            clearEggMarks()
            return
        }
        reportSummary(wallNow)
        val level = client.level ?: return
        val player = client.player ?: return
        if (locatorActive()) attachParticleTap(client, level) else particleTap.detach()
        if (locatorGuess?.let { now > it.expiresAt } == true) {
            locatorGuess = null
            refreshMarks()
        }
        if (++ticks % STAND_SCAN_TICKS == 0) scanEggStands(level, player)
    }

    private fun tickCall(now: Long) {
        val endsAt = callEndsAt ?: return
        if (now >= endsAt) {
            callEndsAt = null
            return
        }
        if (now < nextCallSoundAt) return
        nextCallSoundAt = now + CALL_SOUND_INTERVAL_MS
        ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), volume = 1f, pitch = 1f)
    }

    private fun clearEggMarks() {
        trail.reset()
        locatorGuess = null
        eggStands.clear()
        collectedStands.clear()
        marks = emptyList()
    }

    private fun loadSummary() {
        if (summaryLoadTried) return
        summaryLoadTried = true
        summaryLoaded = try {
            summary.load(summaryStore.load())
            true
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read the hoppity summary", error)
            false
        }
    }

    private fun saveSummary() {
        val current = summary.summary ?: return
        try {
            summaryStore.save(current)
        } catch (error: IOException) {
            logger.warn("Could not save the hoppity summary", error)
        }
    }

    private fun reportSummary(wallNow: Long) {
        if (!eventSummary.value) return
        loadSummary()
        if (!summaryLoaded) return
        val due = summary.reportDue(HoppityLogic.huntYear(wallNow)) ?: return
        saveSummary()
        HoppityChat.summaryLines(due).forEach(ClientFeedback::sendClientMessage)
    }

    private fun showSummary() {
        loadSummary()
        val current = summary.summary?.takeUnless { it.isEmpty }
        if (current == null) {
            ClientFeedback.sendClientMessage("no hoppity hunt tracked yet")
            return
        }
        HoppityChat.summaryLines(current).forEach(ClientFeedback::sendClientMessage)
    }

    private fun attachParticleTap(client: Minecraft, level: ClientLevel) {
        particleTap.attach(client) { packet, isCurrent ->
            if (!isLocatorParticle(packet)) return@attach
            val position = Vec3(packet.x, packet.y, packet.z)
            client.execute {
                if (client.level === level && isCurrent() && locatorActive()) onLocatorParticle(position)
            }
        }
    }

    private fun isLocatorParticle(packet: ClientboundLevelParticlesPacket): Boolean {
        //? if >=26.3 {
        /*val speed = packet.xMaxSpeed
        *///?} else {
        val speed = packet.maxSpeed
        //?}
        return packet.particle.type == ParticleTypes.HAPPY_VILLAGER && speed == 0f && packet.count == 1
    }

    private fun onLocatorParticle(position: Vec3) {
        val player = Minecraft.getInstance().player ?: return
        val now = nowMs()
        val guess = trail.particle(position, player.eyePosition, now) ?: return
        val egg = HoppityEggLocations.snap(guess, HoppityEggLocations.known(GsmMod.skyBlock.island)) ?: return
        if (locatorGuess?.position == egg) return
        locatorGuess = LocatorGuess(egg, now + GUESS_MS)
        refreshMarks()
    }

    private fun scanEggStands(level: ClientLevel, player: LocalPlayer) {
        if (!eggFinder.value || HoppityLogic.huntYear(System.currentTimeMillis()) == null) {
            if (eggStands.isNotEmpty()) {
                eggStands.clear()
                refreshMarks()
            }
            return
        }
        var changed = eggStands.keys.removeAll { id -> level.getEntity(id)?.isAlive != true }
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(STAND_RANGE)) {
            it.isInvisible && !it.hasCustomName() && !it.showBasePlate() && it.id !in collectedStands && it.id !in eggStands
        }
        for (stand in stands) {
            if (!HoppityEggStands.isEggTexture(SkullTextures.headTextureHash(stand)) || !player.hasLineOfSight(stand)) continue
            eggStands[stand.id] = BlockPos.containing(stand.x, stand.y + HEAD_OFFSET, stand.z)
            changed = true
        }
        if (changed) refreshMarks()
    }

    private fun refreshMarks() {
        marks = buildList {
            locatorGuess?.let { add(MiningWaypointRender.Mark(it.position.toMark(), "egg guess", LOCATOR_COLOR)) }
            for (head in eggStands.values) add(MiningWaypointRender.Mark(head.toMark(), "egg", FINDER_COLOR))
        }
    }

    private fun BlockPos.toMark() = Position(x, y, z)

    private fun hudLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val meals = HoppityLogic.Meal.entries.groupBy { eggs[it] }
        val available = meals[HoppityLogic.EggStatus.AVAILABLE].orEmpty()
        val collected = meals[HoppityLogic.EggStatus.COLLECTED].orEmpty()
        return buildList {
            if (available.isNotEmpty()) add(HoppityLogic.eggLine("uncollected", available, collected = false))
            if (collected.isNotEmpty()) add(HoppityLogic.eggLine("collected", collected, collected = true))
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        HoppityLogic.eggLine("uncollected", listOf(HoppityLogic.Meal.LUNCH), collected = false),
        HoppityLogic.eggLine("collected", listOf(HoppityLogic.Meal.BREAKFAST), collected = true),
    )

    private const val EGG_LOCATOR = "EGGLOCATOR"
    private const val LOCATOR_COLOR = 0x55FF55
    private const val FINDER_COLOR = 0xFF77E1
    private const val GUESS_MS = 120_000L
    private const val CALL_MS = 7_000L
    private const val CALL_SOUND_INTERVAL_MS = 500L
    private const val STAND_SCAN_TICKS = 10
    private const val STAND_RANGE = 48.0
    private const val HEAD_OFFSET = 1.5
    private const val COLLECT_RANGE_SQ = 36.0
}
