package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.EntityRenderCheck
import dev.gsm.core.event.ParticleSpawnCheck
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.SkullTextures
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.fishing.FishingHelpersLogic.GoldenFishStatus
import dev.gsm.features.fishing.FishingHelpersLogic.Totem
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.projectile.FishingHook
import net.minecraft.world.item.Items
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

@GsmFeature
internal object FishingHelpers : Feature(
    "fishing_helpers", "Fishing Helpers", "bobber, bait, totem and lava fishing helpers", Category.FISHING,
) {
    private val geyserBox = group("Geyser") {
        toggle("geyser_box", "Geyser Box", true)
    }
    private val geyserOnlyFishing = group("Geyser") { toggle("geyser_only_fishing", "Only While Fishing") }
    private val geyserColor = group("Geyser") { color("geyser_color", "Geyser Color", 0x60FF5500) }
    private val hideGeyserParticles = group("Geyser") {
        toggle("hide_geyser_particles", "Hide Geyser Clouds").describedAs("while your bobber is in the geyser")
    }

    private val goldenFishTimer = group("Golden Fish") { toggle("golden_fish_timer", "Golden Fish Timer", true) }
    private val goldenFishHighlight = group("Golden Fish") {
        toggle("golden_fish_highlight", "Highlight Golden Fish", true)
    }
    private val goldfinLevel = group("Golden Fish") { slider("goldfin_level", "Goldfin Level", 0.0, 0.0..10.0) }
    private val goldenFishSpawnAlert = group("Golden Fish") { toggle("golden_fish_spawn_alert", "Spawn Alert", true) }
    private val throwWarning = group("Golden Fish") { toggle("throw_warning", "Recast Warning", true) }
    private val throwWarningSeconds = group("Golden Fish") { slider("throw_warning_seconds", "Recast Warning (s)", 20.0, 0.0..60.0) }
    private val goldenFishHud = group("Golden Fish") {
        hud("golden_fish_hud", "Golden Fish Timer", HudBounds(x = -8f, y = 94f, anchor = HudAnchor.TOP_RIGHT), listOf(
            "Can spawn in: 03:20", "Last throw: 00:40 (02:20 left)", "Last Golden Fish: 09:12 ago",
        ))
    }

    private val totemOverlay = group("Totem of Corruption") { toggle("totem_overlay", "Totem Overlay", true) }
    private val totemOwnOnly = group("Totem of Corruption") { toggle("totem_own_only", "Only Your Totems") }
    private val totemMaxDistance = group("Totem of Corruption") { slider("totem_max_distance", "Overlay Distance", 16.0, 1.0..100.0) }
    private val totemRange = group("Totem of Corruption") { toggle("totem_range", "Show Totem Range", true) }
    private val totemColor = group("Totem of Corruption") { color("totem_color", "Totem Range Color", 0xC0AA00AA.toInt()) }
    private val totemWarningSeconds = group("Totem of Corruption") { slider("totem_warning_seconds", "Expiry Warning (s)", 10.0, 0.0..60.0) }
    private val hideTotemParticles = group("Totem of Corruption") { toggle("totem_hide_particles", "Hide Totem Particles") }
    private val totemHud = group("Totem of Corruption") {
        hud("totem_hud", "Totem of Corruption", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT), listOf("totem: 02:30, Steve"))
    }

    private val bobberTimer = group("Bobber") { toggle("bobber_timer", "Bobber Timer", true) }
    private val startOnLiquid = group("Bobber") { toggle("start_on_liquid", "Start When Bobber Lands") }
    private val biteTitle = group("Bobber") { toggle("bite_title", "Title on Bite") }
    private val biteSound = group("Bobber") { toggle("bite_sound", "Sound on Bite") }
    private val bobberHud = group("Bobber") {
        hud("bobber_hud", "Bobber", HudBounds(x = 0f, y = 24f, anchor = HudAnchor.CENTER), listOf("bobber: 12.4s", "fish: !!!"))
    }

    private val baitDisplay = group("Bait") { toggle("bait_display", "Current Bait", true) }
    private val noBaitWarning = group("Bait") { toggle("no_bait_warning", "No Bait Warning", true) }
    private val baitChangeWarning = group("Bait") { toggle("bait_change_warning", "Bait Change Warning", true) }
    private val baitHud = group("Bait") {
        hud("bait_hud", "Bait", HudBounds(x = -8f, y = 142f, anchor = HudAnchor.TOP_RIGHT), listOf("bait: Carrot Bait x412"))
    }

    private val hideOthersBobbers = group("Hide") { toggle("hide_others_bobbers", "Hide Other Players Bobbers") }
    private val hideChumBuckets = group("Hide") { toggle("hide_chum_buckets", "Hide Other Players Chum Buckets") }
    private val muteBanshee = group("Hide") { toggle("mute_banshee", "Mute Banshee Screams") }
    private val muteJadeDragon = group("Hide") { toggle("mute_jade_dragon", "Mute Jade Dragon") }
    private val muteReindrakeGifts = group("Hide") { toggle("mute_reindrake_gifts", "Mute Reindrake Gifts") }
    private val hideTadgang = group("Hide") { toggle("hide_tadgang_nametags", "Hide Tadgang Nametags") }

    private val logger = LoggerFactory.getLogger("GSM Fishing Helpers")
    private val particleTap = ParticlePacketTap(logger, "geyser")
    private val numbers = NumberFormat.getIntegerInstance(Locale.US)
    private val goldenFish = FishingHelpersLogic.GoldenFishTimer()
    private val goldenFishSighting = GoldenFishSighting()
    private var goldenFishEntity: ArmorStand? = null
    private val totemWarnings = FishingHelpersLogic.TotemWarnings()
    private var geyser: Vec3? = null
    private var lavaHookId: Int? = null
    private var totems = emptyList<TotemSighting>()
    private var ticks = 0
    private val bobber = BobberWatch()
    private val bait = BaitWatch()
    private var chumStands = emptySet<Int>()

    private data class TotemSighting(val totem: Totem, val stand: ArmorStand, val expiresAt: Long) {
        val center: Vec3 get() = stand.position().add(0.0, 1.0, 0.0)

        fun active(now: Long): Boolean = stand.isAlive && expiresAt > now
    }

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || GsmMod.skyBlock.island != SkyBlockIsland.CRIMSON_ISLE) return@listen
            val message = FishingHelpersLogic.goldenFishMessage(event.plain) ?: return@listen
            goldenFish.message(message, nowMs())
            if (message == FishingHelpersLogic.GoldenFishMessage.SPAWN && goldenFishSpawnAlert.value) {
                ClientFeedback.sendTitle("Golden Fish", "spawned")
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            }
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        listen<ParticleSpawnCheck>(GsmMod.events, handler = ::hideParticle)
        listen<EntityRenderCheck>(GsmMod.events, handler = ::hideEntity)
        listen<SoundPlayCheck>(GsmMod.events) { check -> if (muted(check.sound)) check.cancel() }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerTextHud(this, goldenFishHud, "Golden Fish", ::goldenFishLines)
        HudManager.registerTextHud(this, totemHud, ::totemLines)
        HudManager.registerTextHud(this, bobberHud, everyFrame = true, linesProvider = ::bobberLines)
        HudManager.registerTextHud(this, baitHud, ::baitLines)
    }

    override fun onDisable() = clear()

    private fun onCrimsonIsle() = GsmMod.skyBlock.island == SkyBlockIsland.CRIMSON_ISLE

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        val now = nowMs()
        if ((geyserBox.value || hideGeyserParticles.value) && onCrimsonIsle()) startParticleTap(client, level) else stopParticleTap()
        if (onCrimsonIsle() && (goldenFishTimer.value || goldenFishHighlight.value || throwWarning.value)) {
            val hook = player.fishing?.takeIf { it.isAlive }
            if (hook == null) lavaHookId = null
            if (hook != null && hook.isInLava && hook.id != lavaHookId) {
                lavaHookId = hook.id
                goldenFish.rodInLava(now)
            }
            goldenFish.tick(now)
            if (ticks % GOLDEN_FISH_SCAN_TICKS == 0) trackGoldenFish(level, player.position(), now)
            if (throwWarning.value && goldenFish.throwWarningDue(now, (throwWarningSeconds.value * 1_000).toLong())) {
                ClientFeedback.sendTitle("cast your rod again")
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            }
        }
        if (++ticks % TOTEM_SCAN_TICKS == 0) scanTotems(level, player.position(), player.gameProfile.name(), now)
        if (ticks % BAIT_SCAN_TICKS == 0) readBait(player, now)
        if (ticks % CHUM_SCAN_TICKS == 0) scanChumBuckets(level, player)
        watchBobber(level, player, now)
    }

    private fun watchBobber(level: ClientLevel, player: LocalPlayer, now: Long) {
        val hook = player.fishing?.takeIf { it.isAlive }
        val cue = hook?.let { OwnBobber.cue(level, player, it) }
        val update = bobber.update(hook?.id, cue, now)
        if (OwnBobber.inLiquid(hook)) bobber.landed(now)
        if (update.cast && noBaitWarning.value && GsmMod.skyBlock.inSkyBlock && bait.cast(now) != null) {
            ClientFeedback.sendTitle("no bait")
            ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_BASS.value())
            ClientFeedback.sendClientMessage("youre not using any bait")
        }
        if (!update.bite) return
        if (biteTitle.value) ClientFeedback.sendTitle("!!!", stay = 15)
        if (biteSound.value) ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), volume = 1f, pitch = 2f)
    }

    private fun readBait(player: LocalPlayer, now: Long) {
        val holdingRod = GsmMod.skyBlock.inSkyBlock && player.mainHandItem.`is`(Items.FISHING_ROD)
        val stack = player.inventory.getItem(BAIT_SLOT)
        val current = if (stack.isEmpty) null else SkyBlockItemUtil.metadata(stack).let { Bait.read(it.displayName, it.lore) }
        val warning = bait.observe(holdingRod, current, now) as? BaitWatch.Warning.Changed ?: return
        if (!baitChangeWarning.value) return
        ClientFeedback.sendTitle("bait changed", warning.to)
        ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_BASS.value())
        ClientFeedback.sendClientMessage("bait changed: ${warning.from} -> ${warning.to}")
    }

    private fun bobberLines(): List<String> {
        if (!bobberTimer.value) return emptyList()
        val state = bobber.state ?: return emptyList()
        val start = if (startOnLiquid.value) state.landedAt ?: return emptyList() else state.castAt
        val elapsed = (nowMs() - start) / 100 / 10.0
        return buildList {
            add("bobber: ${elapsed}s")
            when (val cue = state.cue) {
                BobberCue.Waiting -> Unit
                is BobberCue.Approaching -> add("fish: ${cue.seconds}s")
                BobberCue.Bite -> add("fish: !!!")
            }
        }
    }

    private fun baitLines(): List<String> {
        if (!baitDisplay.value || !bait.knowsBait(nowMs())) return emptyList()
        val current = bait.current ?: return listOf("bait: none")
        return listOf("bait: ${current.name} x${numbers.format(current.remaining)}")
    }

    private fun trackGoldenFish(level: ClientLevel, position: Vec3, now: Long) {
        val skulls = if (goldenFishHighlight.value) SkyHanniRepo.skulls.value else null
        if (skulls == null) {
            goldenFishSighting.clear()
            goldenFishEntity = null
            return
        }
        val candidates = level.getEntitiesOfClass(ArmorStand::class.java, AABB.ofSize(position, GOLDEN_FISH_SCAN_SIZE,
            GOLDEN_FISH_SCAN_SIZE, GOLDEN_FISH_SCAN_SIZE)) { stand ->
            stand.isAlive && skulls.matches(GOLDEN_FISH_SKULL, SkullTextures.headTextureHash(stand))
        }
        val spawnedAt = goldenFish.lastSpawnAt.takeIf { goldenFish.status(now, 0) is GoldenFishStatus.Spawned }
        val id = goldenFishSighting.observe(candidates.map { it.id }, now, spawnedAt)
        goldenFishEntity = candidates.firstOrNull { it.id == id }
    }

    private fun scanTotems(level: ClientLevel, position: Vec3, playerName: String, now: Long) {
        if (!totemOverlay.value && !totemRange.value && !hideTotemParticles.value) {
            totems = emptyList()
            totemWarnings.clear()
            return
        }
        val stands = level.getEntitiesOfClass(ArmorStand::class.java,
            AABB.ofSize(position, SCAN_SIZE, SCAN_SIZE, SCAN_SIZE)) { it.isAlive && it.hasCustomName() }
        val labels = stands.mapNotNull { stand -> stand.customName?.string?.let { stand to it } }
        val previous = totems.associateBy { it.totem.id }
        val sightings = labels.filter { (_, name) -> FishingHelpersLogic.isTotem(name) }.mapNotNull { (stand, _) ->
            val nearby = labels.filter { (other, _) -> other.distanceTo(stand) <= FishingHelpersLogic.TOTEM_LABEL_RANGE }
            val remaining = nearby.firstNotNullOfOrNull { FishingHelpersLogic.totemRemainingMillis(it.second) } ?: return@mapNotNull null
            val owner = nearby.firstNotNullOfOrNull { FishingHelpersLogic.totemOwner(it.second) } ?: return@mapNotNull null
            val distance = stand.position().distanceTo(position)
            if (distance > FishingHelpersLogic.TOTEM_SCAN_RANGE) return@mapNotNull null
            val unchanged = previous[stand.uuid]?.takeIf { it.totem.remainingMillis == remaining }
            val expiresAt = unchanged?.expiresAt ?: (now + remaining)
            TotemSighting(Totem(stand.uuid, distance, remaining, owner), stand, expiresAt)
        }.filter { !totemOwnOnly.value || it.totem.owner.equals(playerName, true) }
        totems = sightings
        val warnMillis = (totemWarningSeconds.value * 1_000).toLong()
        val due = totemWarnings.due(sightings.map(TotemSighting::totem), warnMillis, totemMaxDistance.value)
        if (totemOverlay.value && due.isNotEmpty()) {
            ClientFeedback.sendTitle("Totem of Corruption", "About to expire")
            ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
        }
    }

    private fun goldenFishLines(): List<String> {
        if (!goldenFishTimer.value || !onCrimsonIsle()) return emptyList()
        val now = nowMs()
        val status = goldenFish.status(now, goldfinLevel.value.roundToInt())
        if (status == GoldenFishStatus.NotFishing && Minecraft.getInstance().player?.fishing == null) return emptyList()
        return buildList {
            when (status) {
                GoldenFishStatus.NotFishing -> add("Cast into lava to start")
                is GoldenFishStatus.Cooldown -> add("Can spawn in: ${formatDuration(status.remainingMillis + 999)}")
                is GoldenFishStatus.Possible -> {
                    add("Can spawn since: ${formatDuration(status.sinceMillis)}")
                    add("Chance: ${(status.chance * 100).roundToInt()}%")
                }
                is GoldenFishStatus.Spawned -> {
                    val pull = if (status.interactions >= FishingHelpersLogic.GOLDEN_FISH_MAX_INTERACTIONS) ", PULL" else ""
                    add("Spawned: ${status.interactions}/${FishingHelpersLogic.GOLDEN_FISH_MAX_INTERACTIONS}$pull")
                    add("Despawns in: ${formatDuration(status.despawnMillis + 999)}")
                }
            }
            val thrown = goldenFish.lastThrowAt
            val expires = goldenFish.throwExpiresInMillis(now)
            if (thrown != null && expires != null) {
                add("Last throw: ${formatDuration(now - thrown)} (${formatDuration(expires + 999)} left)")
            }
            goldenFish.lastSpawnAt?.let { add("Last Golden Fish: ${formatDuration(now - it)} ago") }
        }
    }

    private fun totemLines(): List<String> {
        if (!totemOverlay.value) return emptyList()
        val playerName = Minecraft.getInstance().player?.gameProfile?.name()
        val now = nowMs()
        val active = totems.filter { it.active(now) }.map { it.totem.copy(remainingMillis = it.expiresAt - now) }
        val totem = FishingHelpersLogic.shownTotem(active, playerName, totemMaxDistance.value) ?: return emptyList()
        return listOf("totem: ${formatDuration(totem.remainingMillis + 999)}, ${totem.owner}")
    }

    private fun render(event: WorldRenderEvent) {
        val camera = WorldRenderUtil.cameraPos(event.context)
        val geyserCenter = geyser?.takeIf { geyserBox.value && onCrimsonIsle() && showGeyser(camera) }
        val now = nowMs()
        val ranges = if (totemRange.value) totems.filter { it.active(now) } else emptyList()
        renderGoldenFish(event, camera)
        if (geyserCenter == null && ranges.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context) {
            if (geyserCenter != null) {
                val color = geyserColor.value
                val half = FishingHelpersLogic.GEYSER_HALF_WIDTH
                val surface = FishingHelpersLogic.GEYSER_SURFACE_Y
                val box = AABB(geyserCenter.x - half, surface - 0.1, geyserCenter.z - half,
                    geyserCenter.x + half, surface - 0.09, geyserCenter.z + half)
                WorldRenderUtil.emitBox(this, box, color or OPAQUE, color)
            }
            val color = totemColor.value
            for (sighting in ranges) {
                val center = sighting.center
                for (height in RING_HEIGHTS) {
                    val radius = sqrt(FishingHelpersLogic.TOTEM_RADIUS * FishingHelpersLogic.TOTEM_RADIUS - height * height)
                    WorldRenderUtil.emitCircle(this, center.x, center.y + height, center.z, radius, RING_SEGMENTS, color)
                }
            }
        }
    }

    private fun renderGoldenFish(event: WorldRenderEvent, camera: Vec3) {
        val fish = goldenFishEntity?.takeIf { it.isAlive && goldenFishHighlight.value && onCrimsonIsle() } ?: return
        val status = goldenFish.status(nowMs(), 0) as? GoldenFishStatus.Spawned ?: return
        val box = fish.interpolatedBox(event.tickDelta, inflate = 0.1)
        val pull = status.interactions >= FishingHelpersLogic.GOLDEN_FISH_MAX_INTERACTIONS
        val color = if (pull) GOLDEN_FISH_PULL_COLOR else GOLDEN_FISH_COLOR
        val label = "Golden Fish ${status.interactions}/${FishingHelpersLogic.GOLDEN_FISH_MAX_INTERACTIONS}" +
            (if (pull) " PULL" else "") + ", ${formatDuration(status.despawnMillis + 999)}"
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitBox(this, box, color, ColorUtil.withAlpha(color, 0x40))
            WorldRenderUtil.emitDistanceText(this, camera, (box.minX + box.maxX) / 2, box.maxY + 0.5, (box.minZ + box.maxZ) / 2,
                label, color, maxDistanceSq = GOLDEN_FISH_LABEL_RANGE * GOLDEN_FISH_LABEL_RANGE)
        }
    }

    private fun scanChumBuckets(level: ClientLevel, player: LocalPlayer) {
        if (!hideChumBuckets.value || !GsmMod.skyBlock.inSkyBlock) {
            chumStands = emptySet()
            return
        }
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, AABB.ofSize(player.position(), CHUM_SCAN_SIZE,
            CHUM_SCAN_SIZE, CHUM_SCAN_SIZE)).map { stand ->
            ChumBuckets.Stand(stand.id, stand.customName?.string, stand.x, stand.z,
                ChumBuckets.isBucket(stand.getItemBySlot(EquipmentSlot.HEAD).hoverName.string))
        }
        chumStands = ChumBuckets.hidden(stands, player.gameProfile.name())
    }

    private fun hideEntity(check: EntityRenderCheck) {
        when (val entity = check.entity) {
            is ArmorStand -> if (entity.id in chumStands || hidesTadgang(entity)) check.hide()
            is FishingHook -> if (hideOthersBobbers.value && GsmMod.skyBlock.inSkyBlock &&
                entity.playerOwner !== Minecraft.getInstance().player) check.hide()
        }
    }

    private fun muted(sound: SoundInstance): Boolean = when (GsmMod.skyBlock.island) {
        SkyBlockIsland.BACKWATER_BAYOU -> muteBanshee.value && sound.identifier == BANSHEE_SOUND && resolved(sound).pitch < BANSHEE_MAX_PITCH
        SkyBlockIsland.GALATEA -> muteJadeDragon.value && FishingMutes.isJadeDragonSound(sound.identifier, GsmMod.skyBlock.area)
        SkyBlockIsland.JERRYS_WORKSHOP -> muteReindrakeGifts.value && FishingMutes.isGiftSound(sound.identifier) &&
            FishingMutes.isGiftVolume(resolved(sound).volume)
        else -> false
    }

    private fun resolved(sound: SoundInstance): SoundInstance {
        if (sound.sound == null) {
            //? if >=26.3 {
            /*sound.getOrResolve(Minecraft.getInstance().soundManager)
            *///?} else {
            sound.resolve(Minecraft.getInstance().soundManager)
            //?}
        }
        return sound
    }

    private fun hidesTadgang(stand: ArmorStand): Boolean =
        hideTadgang.value && GsmMod.skyBlock.island == SkyBlockIsland.GALATEA &&
            stand.customName?.string?.let(FishingMutes::isTadgangNametag) == true

    private fun hideParticle(check: ParticleSpawnCheck) {
        if (hideTotemParticles.value && check.particle.type == ParticleTypes.WITCH && totems.isNotEmpty()) {
            val position = Vec3(check.x, check.y, check.z)
            val now = nowMs()
            if (totems.any { it.active(now) && it.center.closerThan(position, TOTEM_PARTICLE_RANGE) }) check.cancel()
            return
        }
        if (!hideGeyserParticles.value || check.particle.type != ParticleTypes.CLOUD) return
        if (!onCrimsonIsle() || GsmMod.skyBlock.area != FishingHelpersLogic.GEYSER_AREA) return
        val center = geyser ?: return
        val bobber = Minecraft.getInstance().player?.fishing?.position() ?: return
        if (FishingHelpersLogic.hidesGeyserParticle(center, bobber, Vec3(check.x, check.y, check.z))) check.cancel()
    }

    private fun showGeyser(camera: Vec3): Boolean {
        val center = geyser ?: return false
        val dx = center.x - camera.x
        val dz = center.z - camera.z
        if (dx * dx + dz * dz > FishingHelpersLogic.GEYSER_RENDER_RANGE * FishingHelpersLogic.GEYSER_RENDER_RANGE) return false
        return !geyserOnlyFishing.value || Minecraft.getInstance().player?.fishing != null
    }

    private fun startParticleTap(client: Minecraft, level: ClientLevel) {
        particleTap.attach(client) { packet, isCurrent ->
            //? if >=26.3 {
            /*val speed = packet.xMaxSpeed
            *///?} else {
            val speed = packet.maxSpeed
            //?}
            if (packet.particle.type == ParticleTypes.CLOUD &&
                FishingHelpersLogic.isGeyserParticle(packet.count, speed, packet.xDist, packet.yDist, packet.zDist)
            ) {
                val position = Vec3(packet.x, packet.y, packet.z)
                client.execute {
                    if (client.level === level && isCurrent() && GsmMod.skyBlock.area == FishingHelpersLogic.GEYSER_AREA) geyser = position
                }
            }
        }
    }

    private fun stopParticleTap() = particleTap.detach()

    private fun clear() {
        stopParticleTap()
        geyser = null
        lavaHookId = null
        goldenFish.reset()
        goldenFishSighting.clear()
        goldenFishEntity = null
        totemWarnings.clear()
        totems = emptyList()
        chumStands = emptySet()
        ticks = 0
        bobber.clear()
        bait.clear()
    }

    private const val TOTEM_SCAN_TICKS = 20
    private const val BAIT_SCAN_TICKS = 10
    private const val BAIT_SLOT = 8
    private const val CHUM_SCAN_TICKS = 10
    private const val CHUM_SCAN_SIZE = 48.0
    private const val TOTEM_PARTICLE_RANGE = 4.5
    private const val BANSHEE_MAX_PITCH = 0.5f
    private val BANSHEE_SOUND = SoundEvents.GHAST_AMBIENT.location()
    private const val GOLDEN_FISH_SCAN_TICKS = 5
    private const val GOLDEN_FISH_SCAN_SIZE = 64.0
    private const val GOLDEN_FISH_LABEL_RANGE = 24.0
    private const val GOLDEN_FISH_SKULL = "GOLDEN_FISH"
    private const val GOLDEN_FISH_COLOR = 0xFFFFAA00.toInt()
    private const val GOLDEN_FISH_PULL_COLOR = 0xFF55FF55.toInt()
    private const val SCAN_SIZE = FishingHelpersLogic.TOTEM_SCAN_RANGE * 2
    private const val RING_SEGMENTS = 48
    private const val OPAQUE = 0xFF000000.toInt()
    private val RING_HEIGHTS = listOf(-12.0, -6.0, 0.0, 6.0, 12.0)
}

internal class GoldenFishSighting {
    private val firstSeen = mutableMapOf<Int, Long>()
    private var tracked: Int? = null

    fun observe(candidates: Collection<Int>, now: Long, spawnedAt: Long?): Int? {
        firstSeen.keys.retainAll(candidates.toSet())
        for (id in candidates) firstSeen.putIfAbsent(id, now)
        if (spawnedAt == null) {
            tracked = null
            return null
        }
        tracked = tracked?.takeIf { it in firstSeen } ?: firstSeen.entries
            .filter { (_, seenAt) -> abs(seenAt - spawnedAt) <= MATCH_WINDOW_MILLIS }
            .maxByOrNull { (_, seenAt) -> seenAt }?.key
        return tracked
    }

    fun clear() {
        firstSeen.clear()
        tracked = null
    }

    private companion object {
        const val MATCH_WINDOW_MILLIS = 10_000L
    }
}
