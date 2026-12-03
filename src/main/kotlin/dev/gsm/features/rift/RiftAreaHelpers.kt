package dev.gsm.features.rift

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.TooltipEvent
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
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.component.DataComponents
import net.minecraft.core.particles.ParticleType
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.cubemob.Slime
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor

@GsmFeature
internal object RiftAreaHelpers : Feature(
    "rift_area_helpers", "Rift Areas", "berberis, volt, sun gecko, kloon, motes and crux talisman", Category.GENERAL,
    setOf(SkyBlockIsland.RIFT),
) {
    private val berberis = group(DREADFARM) {
        toggle("wilted_berberis", "Wilted Berberis Helper", true).describedAs("hold the farming wand")
    }
    private val voltMood = group(DREADFARM) { toggle("volt_mood", "Volt Mood Highlight", true) }
    private val voltLightning = group(DREADFARM) { toggle("volt_lightning", "Volt Lightning Range", true) }
    private val livingMetalSuit = group(LIVING_CAVE) { toggle("living_metal_suit", "Living Metal Suit Progress", true) }
    private val sunGecko = group(MOUNTAINTOP) { toggle("sun_gecko", "Sun Gecko Helper", true) }
    private val splatterHearts = group(CHATEAU) { toggle("splatter_hearts", "Splatter Hearts", true) }
    private val killZone = group(COLOSSEUM) { toggle("kill_zone", "Kill Zone Warning", true) }
    private val tentacles = group(COLOSSEUM) { toggle("tentacle_hits", "Tentacle Hits", true) }
    private val kloonWaypoints = group(WEST_VILLAGE) {
        toggle("kloon_waypoints", "Kloon Terminal Waypoints", true).describedAs("wear the visor to see unfinished terminals")
    }
    private val motesOrbs = group(INFO) { toggle("motes_orbs", "Motes Orbs", true) }
    private val punchcard = group(INFO) { toggle("punchcard", "Punchcard Tracker", true) }
    private val cruxDisplay = group(INFO) { toggle("crux_display", "Crux Talisman Progress", true) }
    private val cruxTooltip = group(INFO) { toggle("crux_tooltip", "Crux Talisman Tooltip", true) }
    private val areaHud = group(INFO) {
        hud("rift_area_hud", "Rift Areas", HudBounds(x = 8f, y = 76f), listOf(
            "sun gecko 180/250❤", "combo 4/10 x2", "combo timer 3.1s", "back to the arena 1.8s", "punchcard: 7/20",
        ))
    }
    private val progressHud = group(INFO) {
        hud("rift_progress_hud", "Rift Progress", HudBounds(x = -8f, y = 8f, anchor = HudAnchor.TOP_RIGHT), listOf(
            "crux: 3/7 maxed, shy 12 kills to go", "shy 3, 88/100", "living metal suit 62%", "helmet 80%",
        ))
    }

    private data class VoltView(val entity: LivingEntity, val state: VoltMood.State)
    private data class TentacleView(val entity: LivingEntity, val label: String)

    private val logger = LoggerFactory.getLogger("GSM Rift Areas")
    private val particleTap = ParticlePacketTap(logger, "rift area")
    private val progressStore by lazy { RiftProgressStore(GsmPaths.default.run { resolveFile(riftProgressFile) }) }
    private val profiles = StorageProfileSelector()
    private val berberisTracker = BerberisTracker()
    private val orbTracker = MotesOrbTracker()
    private val hearts = SplatterHearts()
    private val gecko = SunGeckoFight()
    private val punchcards = PunchcardTracker()
    private val tentacleHits = TentacleHits()
    private val voltCharges = VoltCharges()
    private var storedProgress: MutableMap<String, RiftProgress>? = null
    private var profile: String? = null
    private var nearestTerminal: KloonTerminal? = null
    private var bactePhase: Int? = null
    @Volatile
    private var killDeadlineMs: Long? = null
    private var hasComboMania = false
    private var inTimeChamber = false
    private var ticks = 0

    @Volatile
    private var holdingWand = false

    @Volatile
    private var berberisSpots = emptyList<BerberisTracker.Spot>()

    @Volatile
    private var visibleOrbs = emptyList<MotesOrbTracker.Orb>()

    @Volatile
    private var volts = emptyList<VoltView>()

    @Volatile
    private var tentacleViews = emptyList<TentacleView>()

    @Volatile
    private var kloonMarks = emptyList<Mark>()

    @Volatile
    private var cruxLines = emptyList<String>()

    @Volatile
    private var livingMetalLines = emptyList<String>()

    init {
        group(WEST_VILLAGE) { action("reset_kloon", "Reset Kloon Terminals", ::resetKloon) }
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ScoreboardUpdateEvent>(GsmMod.events) { event ->
            punchcards.onScoreboard(event.lines)
            if (inTimeChamber) gecko.onScoreboard(event.lines)
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<TooltipEvent>(enabledCheck = { enabled }, handler = ::tooltip)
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
        HudManager.registerTextHud(this, areaHud, everyFrame = true, linesProvider = ::areaLines)
        HudManager.registerTextHud(this, progressHud) { if (area() == Area.MIRRORVERSE) emptyList() else cruxLines + livingMetalLines }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island == SkyBlockIsland.RIFT) punchcards.onScoreboard(GsmMod.skyBlock.scoreboardLines)
    }

    override fun onDisable() = clearWorld()

    private fun area(): Area? = Area.of(GsmMod.skyBlock.area)

    private fun clearWorld() {
        particleTap.detach()
        berberisTracker.reset()
        orbTracker.reset()
        hearts.reset()
        gecko.reset()
        tentacleHits.reset()
        voltCharges.reset()
        punchcards.reset()
        berberisSpots = emptyList()
        visibleOrbs = emptyList()
        volts = emptyList()
        tentacleViews = emptyList()
        kloonMarks = emptyList()
        cruxLines = emptyList()
        livingMetalLines = emptyList()
        nearestTerminal = null
        bactePhase = null
        killDeadlineMs = null
        hasComboMania = false
        inTimeChamber = false
        holdingWand = false
        ticks = 0
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) {
            if (inTimeChamber && sunGecko.value) gecko.onActionbar(event.plain, nowMs())
            return
        }
        val message = event.plain
        if (motesOrbs.value && MotesOrbTracker.isPickup(message)) {
            Minecraft.getInstance().player?.let { orbTracker.onPickup(ParticlePoint(it.x, it.y, it.z)) }
        }
        if (killZone.value) KillZoneWarning.deadlineMs(message, nowMs())?.let(::warnKillZone)
        Bacte.phase(message)?.let { bactePhase = it }
        if (inTimeChamber) gecko.onChat(message)
        if (punchcard.value) punchcards.onChat(message)
        if (kloonWaypoints.value) KloonCompletion.completed(message, nearestTerminal)?.let(::completeTerminal)
    }

    private fun warnKillZone(deadline: Long) {
        val previous = killDeadlineMs
        if (previous == null || previous <= nowMs()) {
            PopupManager.banner("get back in the arena", "kill zone", accentColor = DANGER_COLOR, durationMs = 1_500L,
                sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "rift_kill_zone")
        }
        killDeadlineMs = deadline
    }

    private fun areaLines(): List<String> {
        val now = nowMs()
        return buildList {
            if (sunGecko.value && inTimeChamber) addAll(gecko.lines(now, hasComboMania))
            killDeadlineMs?.takeIf { killZone.value && it > now }
                ?.let { add(String.format(Locale.ROOT, "back to the arena %.1fs", (it - now) / 1000.0)) }
            if (punchcard.value) addAll(punchcards.lines())
        }
    }

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        if (ticks++ % SCAN_INTERVAL != 0) return
        val area = area()
        val now = nowMs()
        holdingWand = SkyBlockItemUtil.metadata(player.mainHandItem).id == FARMING_WAND
        if (berberis.value || motesOrbs.value || splatterHearts.value) startParticleTap(client, level) else particleTap.detach()
        berberisSpots = if (berberis.value && area == Area.DREADFARM && holdingWand) {
            berberisTracker.spots(now).filter { it.point.distanceSq(ParticlePoint(player.x, player.y, player.z)) <= BERBERIS_RANGE_SQ }
        } else emptyList()
        visibleOrbs = if (motesOrbs.value) orbTracker.orbs(now).filter { canSee(level, player, orbCenter(it.point)) } else emptyList()
        volts = if ((voltMood.value || voltLightning.value) && area == Area.DREADFARM) scanVolts(level, player, now) else emptyList()
        tentacleViews = if (tentacles.value && area == Area.COLOSSEUM) scanTentacles(level, player) else emptyList()
        updateSunGecko(level, player)
        updateKloon(player, area)
        if (ticks % SLOW_SCAN_INTERVAL == 1) {
            cruxLines = if (cruxDisplay.value) CruxTalisman.lines(inventoryCruxes(player)) else emptyList()
            livingMetalLines = if (livingMetalSuit.value) LivingMetalSuit.lines(armorPieces(player)) else emptyList()
        }
    }

    private fun startParticleTap(client: Minecraft, level: ClientLevel) {
        particleTap.attach(client) { packet, isCurrent ->
            val type = packet.particle.type
            if (type != ParticleTypes.FIREWORK && type != ParticleTypes.ENTITY_EFFECT && type != ParticleTypes.HEART) return@attach
            val point = ParticlePoint(packet.x, packet.y, packet.z)
            val splatter = type == ParticleTypes.HEART && packet.count == SplatterHearts.PARTICLE_COUNT && stillParticle(packet)
            client.execute {
                if (client.level !== level || !isCurrent() || !enabled || GsmMod.skyBlock.island != SkyBlockIsland.RIFT) return@execute
                onParticle(type, point, splatter)
            }
        }
    }

    private fun stillParticle(packet: ClientboundLevelParticlesPacket): Boolean {
        //? if >=26.3 {
        /*return packet.xMaxSpeed == 0f && packet.yMaxSpeed == 0f && packet.zMaxSpeed == 0f
        *///?} else {
        return packet.maxSpeed == 0f
        //?}
    }

    private fun onParticle(type: ParticleType<*>, point: ParticlePoint, splatter: Boolean) {
        val now = nowMs()
        val area = area()
        when {
            type == ParticleTypes.FIREWORK -> if (berberis.value && area == Area.DREADFARM && holdingWand) berberisTracker.onFirework(point, now)
            type == ParticleTypes.ENTITY_EFFECT -> if (motesOrbs.value) orbTracker.onEffectParticle(point, now)
            splatter -> if (splatterHearts.value && area == Area.STILLGORE_CHATEAU) hearts.onHeart(point, now)
        }
    }

    private fun canSee(level: ClientLevel, player: LocalPlayer, target: Vec3): Boolean {
        val eye = player.eyePosition
        val hit = level.clip(ClipContext(eye, target, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player))
        return hit.type == HitResult.Type.MISS || hit.location.distanceToSqr(eye) >= eye.distanceToSqr(target) - LOS_SLACK_SQ
    }

    private fun orbCenter(point: ParticlePoint) = Vec3(point.x, point.y + ORB_LIFT, point.z)

    private fun scanVolts(level: ClientLevel, player: LocalPlayer, now: Long): List<VoltView> {
        val skulls = SkyHanniRepo.skulls.value ?: return emptyList()
        val found = level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(ENTITY_RANGE)) { it.isAlive }
            .mapNotNull { stand ->
                val hash = SkullTextures.headTextureHash(stand) ?: return@mapNotNull null
                val state = VoltMood.State.entries.firstOrNull { skulls.matches(it.skullKey, hash) } ?: return@mapNotNull null
                voltCharges.update(stand.id, state, stand.distanceToSqr(player), now)
                if (player.hasLineOfSight(stand)) VoltView(stand, state) else null
            }
        voltCharges.retain(found.mapTo(HashSet()) { it.entity.id })
        return found
    }

    private fun scanTentacles(level: ClientLevel, player: LocalPlayer): List<TentacleView> {
        val slimes = level.getEntitiesOfClass(Slime::class.java, player.boundingBox.inflate(ENTITY_RANGE)) { slime ->
            slime.isAlive && slime.size in Bacte.TENTACLE_SIZES && ceil(slime.y).toInt() == Bacte.TENTACLE_FLOOR_Y
        }
        tentacleHits.retain(slimes.mapTo(HashSet()) { it.id })
        return slimes.mapNotNull { slime ->
            val hits = tentacleHits.update(slime.id, slime.hurtTime)
            if (player.hasLineOfSight(slime)) TentacleView(slime, Bacte.tentacleLabel(bactePhase, hits)) else null
        }
    }

    private fun updateSunGecko(level: ClientLevel, player: LocalPlayer) {
        val inChamber = sunGecko.value && GsmMod.skyBlock.area?.trim() == SunGeckoFight.AREA
        if (inChamber != inTimeChamber) gecko.reset()
        inTimeChamber = inChamber
        if (!inChamber) return
        hasComboMania = hasItem(player, SunGeckoFight.COMBO_MANIA_TALISMAN)
        level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(ENTITY_RANGE)) { stand ->
            stand.isAlive && stand.hasCustomName() && player.hasLineOfSight(stand)
        }.mapNotNull { stand -> stand.customName?.string?.let(SunGeckoFight::bossHealth)?.let { stand to it } }
            .minByOrNull { (stand, _) -> stand.distanceToSqr(player) }
            ?.let { (_, health) -> gecko.onBossHealth(health) }
    }

    private fun updateKloon(player: LocalPlayer, area: Area?) {
        val wearingVisor = SkyBlockItemUtil.metadata(player.getItemBySlot(EquipmentSlot.HEAD)).id == KloonCompletion.VISOR
        if (!kloonWaypoints.value || !wearingVisor || area != Area.WEST_VILLAGE) {
            nearestTerminal = null
            kloonMarks = emptyList()
            return
        }
        nearestTerminal = KloonTerminal.nearest(player.x, player.y, player.z)
        val done = activeProgress()?.kloonTerminals ?: run {
            kloonMarks = emptyList()
            return
        }
        kloonMarks = KloonTerminal.entries.filter { it.name !in done }.map { terminal ->
            Mark(Position(floor(terminal.x).toInt(), floor(terminal.y).toInt(), floor(terminal.z).toInt()), "${terminal.name.lowercase(Locale.ROOT)} terminal",
                KLOON_COLOR)
        }
    }

    private fun hasItem(player: LocalPlayer, id: String): Boolean =
        (0 until player.inventory.containerSize).any { SkyBlockItemUtil.metadata(player.inventory.getItem(it)).id == id }

    private fun inventoryCruxes(player: LocalPlayer): List<CruxTalisman.Crux> = (0 until player.inventory.containerSize)
        .map { player.inventory.getItem(it) }
        .filter { SkyBlockItemUtil.metadata(it).id?.startsWith(CruxTalisman.ID_PREFIX) == true }
        .flatMap { CruxTalisman.cruxes(SkyBlockItemUtil.metadata(it).lore) }

    private fun armorPieces(player: LocalPlayer): List<LivingMetalSuit.Piece> = ARMOR_SLOTS.mapNotNull { slot ->
        val stack = player.getItemBySlot(slot)
        if (stack.isEmpty) return@mapNotNull null
        val progress = stack.get(DataComponents.CUSTOM_DATA)?.copyTag()?.getInt(LivingMetalSuit.ATTRIBUTE)?.orElse(null)
        LivingMetalSuit.Piece(stack.hoverName.string, progress)
    }

    private fun tooltip(event: TooltipEvent) {
        if (!cruxTooltip.value) return
        val metadata = SkyBlockItemUtil.metadata(event.stack)
        if (metadata.id?.startsWith(CruxTalisman.ID_PREFIX) != true) return
        val summary = CruxTalisman.summary(CruxTalisman.cruxes(metadata.lore)) ?: return
        event.lines.add(Component.literal(summary).withColor(TOOLTIP_COLOR))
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
        if (kloonMarks.isNotEmpty()) MiningWaypointRender.render(event, kloonMarks, MiningWaypointRender.Style.BOX, beacon = false)
        val spots = berberisSpots
        val orbs = visibleOrbs
        val heartPoints = if (splatterHearts.value) hearts.visible(nowMs()) else emptySet()
        val voltViews = volts
        val tentacleList = tentacleViews
        if (spots.isEmpty() && orbs.isEmpty() && heartPoints.isEmpty() && voltViews.isEmpty() && tentacleList.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        val now = nowMs()
        WorldRenderUtil.drawGizmos(event.context) {
            for (spot in spots) {
                val (x, _, z) = spot.point
                val box = AABB(x - 0.4, spot.groundY - 0.1, z - 0.4, x + 0.4, spot.groundY + 0.9, z + 0.4)
                val color = if (spot.settled) BERBERIS_COLOR else MOVING_COLOR
                WorldRenderUtil.emitBox(this, box, color, ColorUtil.withAlpha(color, 0x50))
                if (spot.settled) WorldRenderUtil.emitDistanceText(this, camera, x, spot.groundY + 1.4, z, "wilted berberis", color)
            }
            for (orb in orbs) {
                val center = orbCenter(orb.point)
                val color = if (orb.pickedUp) PICKED_COLOR else ORB_COLOR
                WorldRenderUtil.emitBox(this, AABB.ofSize(center, ORB_SIZE, ORB_SIZE, ORB_SIZE), color, ColorUtil.withAlpha(color, 0x50))
                WorldRenderUtil.emitDistanceText(this, camera, center.x, center.y + 0.6, center.z, "motes orb", color)
            }
            for (heart in heartPoints) {
                val box = AABB(heart.x - 0.5, heart.y + 0.3, heart.z - 0.5, heart.x + 0.5, heart.y + 1.3, heart.z + 0.5)
                WorldRenderUtil.emitBox(this, box, DANGER_COLOR, ColorUtil.withAlpha(DANGER_COLOR, 0x40))
            }
            for ((entity, state) in voltViews) {
                if (!entity.isAlive) continue
                if (voltMood.value) {
                    WorldRenderUtil.emitBox(this, entity.interpolatedBox(event.tickDelta, inflate = 0.1), state.color,
                        ColorUtil.withAlpha(state.color, 0x30))
                }
                if (!voltLightning.value || state != VoltMood.State.LIGHTNING) continue
                val position = entity.getPosition(event.tickDelta)
                WorldRenderUtil.emitCircle(this, position.x, position.y, position.z, VoltMood.LIGHTNING_RANGE, CIRCLE_SEGMENTS, state.color)
                voltCharges.remainingMs(entity.id, now)?.let { left ->
                    WorldRenderUtil.emitDistanceText(this, camera, position.x, position.y + entity.bbHeight + 0.8, position.z,
                        String.format(Locale.ROOT, "lightning %.1fs", left / 1000.0), state.color)
                }
            }
            for ((entity, label) in tentacleList) {
                if (!entity.isAlive) continue
                WorldRenderUtil.emitBox(this, entity.interpolatedBox(event.tickDelta, inflate = 0.05), DANGER_COLOR,
                    ColorUtil.withAlpha(DANGER_COLOR, 0x30))
                val position = entity.getPosition(event.tickDelta)
                WorldRenderUtil.emitDistanceText(this, camera, position.x, position.y + entity.bbHeight + 0.6, position.z, label, DANGER_COLOR)
            }
        }
    }

    private val ARMOR_SLOTS = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
    private const val DREADFARM = "Dreadfarm"
    private const val LIVING_CAVE = "Living Cave"
    private const val MOUNTAINTOP = "Mountaintop"
    private const val CHATEAU = "Stillgore Château"
    private const val COLOSSEUM = "Colosseum"
    private const val WEST_VILLAGE = "West Village"
    private const val INFO = "Rift Info"
    private const val FARMING_WAND = "FARMING_WAND"
    private const val SCAN_INTERVAL = 4
    private const val SLOW_SCAN_INTERVAL = 10
    private const val ENTITY_RANGE = 32.0
    private const val BERBERIS_RANGE_SQ = 400.0
    private const val LOS_SLACK_SQ = 0.25
    private const val ORB_LIFT = 0.5
    private const val ORB_SIZE = 0.6
    private const val CIRCLE_SEGMENTS = 48
    private const val BERBERIS_COLOR = 0xFFFFFF55.toInt()
    private const val MOVING_COLOR = 0xFFFFFFFF.toInt()
    private const val ORB_COLOR = 0xFFFF55FF.toInt()
    private const val PICKED_COLOR = 0xFFAAAAAA.toInt()
    private const val DANGER_COLOR = 0xFFFF5555.toInt()
    private const val KLOON_COLOR = 0xFFAA0000.toInt()
    private const val TOOLTIP_COLOR = 0xAAAAAA
}
