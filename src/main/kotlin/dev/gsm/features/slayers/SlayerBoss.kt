package dev.gsm.features.slayers

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.slayers.SlayerBossLogic.Attunement
import dev.gsm.features.slayers.SlayerBossLogic.Demon
import dev.gsm.features.slayers.SlayerBossLogic.DemonTag
import dev.gsm.features.slayers.SlayerBossLogic.EggSac
import dev.gsm.features.slayers.SlayerBossLogic.Family
import dev.gsm.features.slayers.SlayerBossLogic.FightUpdate
import dev.gsm.features.slayers.SlayerBossLogic.FirePillar
import dev.gsm.features.slayers.SlayerBossLogic.MECHANIC_RANGE
import dev.gsm.features.slayers.SlayerBossLogic.Mechanic
import dev.gsm.features.slayers.SlayerBossLogic.NameClassification
import dev.gsm.features.slayers.SlayerBossLogic.Nametag
import dev.gsm.features.slayers.SlayerBossLogic.RngMeter
import dev.gsm.features.slayers.SlayerBossLogic.SCAN_RANGE
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ColorUtil
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.RemotePlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.animal.wolf.Wolf
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.Blaze
import net.minecraft.world.entity.monster.spider.Spider
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.BeaconBlockEntity
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

@GsmFeature
internal object SlayerBoss : Feature(
    "slayer_boss", "Slayer Boss Helper", "boss fight helpers and rng meter", Category.SLAYERS,
    defaultEnabled = true,
) {
    private const val ENTITY_SCAN_INTERVAL_TICKS = 3
    private const val BEACON_SCAN_INTERVAL_MS = 350L
    private const val BEACON_DURATION_MS = 5_000L
    private const val MINIBOSS_COLOR = 0xFFFF933E.toInt()
    private const val PILLAR_COLOR = 0xFFFF4545.toInt()
    private const val STEAK_COLOR = 0xFFFFD166.toInt()
    private const val ICHOR_COLOR = 0xFFF83B78.toInt()
    private const val EGG_SAC_COLOR = 0xFFB46CFF.toInt()
    private const val HOLY_ICE_COLOR = 0xFF9BE7FF.toInt()
    private const val KILLER_SPRING_COLOR = 0xFFFF8A3D.toInt()

    private val bossHud = group("HUD") {
        hud("boss_hud", "Slayer Boss", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT),
            listOf("Boss: Voidgloom Seraph IV", "Hits shield: 30", "Elapsed: 00:17", "attunement: auric, firedust ✔",
                "Last kill: 14.2s", "RNG Meter: 12,500 Stored XP"))
    }
    private val spawnAndKillPopups = group("Alerts") { toggle("spawn_and_kill_popups", "Spawn and Kill Popups", true) }
    private val highlightBoss = group("World Highlights") { toggle("highlight_boss", "Boss Highlight", true) }
    private val bossColor = group("World Highlights") { color("boss_color", "Boss Color", 0xFFFF5252.toInt()) }
    private val highlightMiniboss = group("World Highlights") { toggle("highlight_miniboss", "Miniboss Highlight and Alert", true) }
    private val questMinibossesOnly = group("World Highlights") { toggle("quest_minibosses_only", "Only Minibosses of Your Quest") }
    private val voidgloomHelpers = group("World Highlights") { toggle("voidgloom_helpers", "Voidgloom Helpers", true) }
    private val beaconColor = group("World Highlights") { color("beacon_color", "Beacon Color", 0xFF49F5FF.toInt()) }
    private val blazeHelpers = group("World Highlights") { toggle("blaze_helpers", "Blaze Helpers", true) }
    private val vampireHelpers = group("World Highlights") { toggle("vampire_helpers", "Vampire Helpers", true) }
    private val eggSacHits = group("Tarantula") { toggle("egg_sac_hits", "Egg Sac Hits", true) }
    private val hatchlingAlert = group("Tarantula") { toggle("hatchling_alert", "Hatchling Alert", true) }
    private val firePitsWarning = group("Inferno") { toggle("fire_pits_warning", "Fire Pits Warning", true) }
    private val demonHud = group("Inferno") { toggle("demon_hud", "Demon HP and Timer", true) }
    private val daggerHint = group("Inferno") { toggle("dagger_hint", "Dagger to Use", true) }
    private val holyIceAlert = group("Riftstalker") { toggle("holy_ice_alert", "Holy Ice Indicator", true) }
    private val holyIceDelay = group("Riftstalker") { slider("holy_ice_delay", "Holy Ice Delay (ms)", 250.0, 0.0..1_500.0) }
    private val killerSprings = group("Riftstalker") { toggle("killer_spring_highlight", "Killer Spring Highlight", true) }

    private enum class Highlight {
        BOSS, MINIBOSS, BEACON, NUKEKUBI, FIRE_PILLAR, ICHOR, STEAK, KILLER_SPRING
    }
    private data class Tag(val stand: ArmorStand, val name: Component, val classification: NameClassification)
    private data class Boss(val tag: Tag, val nametag: Nametag, val body: LivingEntity?) {
        val entity get() = body ?: tag.stand
    }

    private data class RenderTargets(
        val entities: Map<LivingEntity, Highlight> = emptyMap(),
        val beacons: List<BlockPos> = emptyList(),
    )

    private data class BeaconScan(val atMs: Long, val center: Vec3, val blocks: Set<BlockPos>)

    private var entityScanDelay = 0
    private var classifiedFamily: Family? = null
    private val tagCache = mutableMapOf<ArmorStand, Tag>()
    private var fight = SlayerBossLogic.Fight()
    private var activeBoss: Boss? = null
    private var hitsShield: Int? = null
    private val rngMeters = mutableMapOf<Family?, RngMeter>()
    private var recentQuestFamily: Family? = null
    private var lastRngFamily: Family? = null
    private val seenMinibosses = mutableSetOf<UUID>()
    private var lastAttunement: Attunement? = null
    private var lastPillar: FirePillar? = null
    private var vampirePhases = emptySet<Mechanic>()
    private var carriedBeacon = false
    private var lastBeaconScan: BeaconScan? = null
    private var lastFlyingBeacon: Vec3? = null
    private var lastGlyphSignalMs: Long? = null
    private var glyphAlertMs: Long? = null
    private val placedBeacons = mutableMapOf<BlockPos, Long>()
    private var eggSac: EggSac? = null
    private val seenEggSacs = mutableSetOf<UUID>()
    private var demons = emptyMap<Demon, DemonTag>()
    private var demonsSinceMs: Long? = null
    private var currentAttunement: Attunement? = null
    private val firePits = SlayerBossLogic.FirePits()
    private val holyIce = SlayerBossLogic.HolyIce()
    private var twinclawsSeconds: Double? = null

    @Volatile
    private var renderTargets = RenderTargets()

    init {
        listen<ScoreboardUpdateEvent>(GsmMod.events) { event ->
            val lines = if (GsmMod.skyBlock.inSkyBlock) event.lines else emptyList()
            val previousSpawn = fight.spawnedAtMs
            onFightUpdate(fight.scoreboard(lines, nowMs()), previousSpawn)
        }
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events, handler = ::scan)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
        HudManager.registerTextHud(this, bossHud, ::hudLines)
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.inSkyBlock) fight.scoreboard(GsmMod.skyBlock.scoreboardLines, nowMs())
    }

    override fun onDisable() = reset()

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !GsmMod.skyBlock.inSkyBlock) return
        if (hatchlingAlert.value && SlayerBossLogic.isHatchlingWarning(event.plain)) {
            PopupManager.banner("boss invulnerable", "kill the hatchlings", accentColor = EGG_SAC_COLOR,
                durationMs = 2_000, tag = "slayer_hatchlings")
        }
        val now = nowMs()
        val previousSpawn = fight.spawnedAtMs
        onFightUpdate(fight.chat(event.plain, now), previousSpawn)
        val family = fight.quest?.mob?.family ?: recentQuestFamily
        SlayerBossLogic.rngMeter(event.plain)?.let { meter ->
            val key = meter.family ?: family
            val previous = rngMeters[key]
            val xp = meter.storedXp ?: previous?.storedXp
            val percent = meter.percent ?: previous?.percent?.takeIf { xp == previous.storedXp }
            rngMeters[key] = RngMeter(key, xp, percent)
            lastRngFamily = key
        }
        if (fight.spawnedAtMs == null) return
        if (family == Family.INFERNO && blazeHelpers.value && event.plain.startsWith("Strike using the ")) {
            SlayerBossLogic.attunement(event.plain)?.let(::announceAttunement)
        }
        if (family == Family.VOIDGLOOM && voidgloomHelpers.value &&
            Mechanic.BEACON in SlayerBossLogic.mechanics(event.plain, Family.VOIDGLOOM)
        ) {
            lastGlyphSignalMs = now
            announceBeacon(now)
        }
    }

    private fun onFightUpdate(update: FightUpdate?, previousSpawn: Long?) {
        fight.quest?.mob?.family?.let { recentQuestFamily = it }
        if (update != null || previousSpawn != fight.spawnedAtMs) {
            entityScanDelay = 0
            clearFightVisuals()
            renderTargets = RenderTargets(renderTargets.entities.filterValues { it == Highlight.MINIBOSS })
        }
        if (!spawnAndKillPopups.value) return
        when (update) {
            is FightUpdate.Spawned -> PopupManager.banner("Slayer Spawned", update.name,
                accentColor = ARGB.opaque(bossColor.value), sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "slayer_spawn")
            is FightUpdate.Slain -> PopupManager.toast("Boss Slain", "TTK: ${seconds(update.ttkMs)}",
                accentColor = STEAK_COLOR, tag = "slayer_slain")
            null -> Unit
        }
    }

    private fun scan(event: ClientTickEvent) {
        val now = nowMs()
        fight.expireSidebar(now)
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        if (!GsmMod.skyBlock.inSkyBlock) {
            clearFightVisuals()
            clearTagCache()
            renderTargets = RenderTargets()
            return
        }
        val family = fight.quest?.mob?.family?.takeIf { fight.spawnedAtMs != null }
        if (family == null && (activeBoss != null || classifiedFamily != null)) {
            clearFightVisuals()
            renderTargets = RenderTargets(renderTargets.entities.filterValues { it == Highlight.MINIBOSS })
        }
        if (entityScanDelay > 0 && classifiedFamily == family) {
            entityScanDelay--
            return
        }
        entityScanDelay = ENTITY_SCAN_INTERVAL_TICKS - 1
        if (classifiedFamily != family) {
            tagCache.clear()
            classifiedFamily = family
        }
        if (family == null && !highlightMiniboss.value) {
            tagCache.clear()
            renderTargets = RenderTargets()
            return
        }

        val playerPosition = player.position()
        val area = AABB.ofSize(playerPosition, 2 * SCAN_RANGE, 2 * SCAN_RANGE, 2 * SCAN_RANGE)
        val nearby = level.getEntitiesOfClass(LivingEntity::class.java, area) {
            it !== player && it.isAlive && SlayerBossLogic.withinScanRange(it.distanceToSqr(playerPosition))
        }
        tagCache.keys.removeIf {
            !it.isAlive || !it.hasCustomName() || !SlayerBossLogic.withinScanRange(it.distanceToSqr(playerPosition))
        }
        val stands = nearby.filterIsInstance<ArmorStand>().filter { stand ->
            (stand.hasCustomName() || !stand.getItemBySlot(EquipmentSlot.HEAD).isEmpty) && player.hasLineOfSight(stand)
        }
        val tags = stands.mapNotNull { stand ->
            val name = stand.customName ?: return@mapNotNull null
            val cached = tagCache[stand]
            if (cached != null && cached.name == name) cached
            else Tag(stand, name, SlayerBossLogic.classifyName(name.string, family)).also { tagCache[stand] = it }
        }
        val mobs = tags.mapNotNull { tag -> tag.classification.nametag?.let { tag to it } }
        val targets = mutableMapOf<LivingEntity, Highlight>()
        if (highlightMiniboss.value) {
            val questFamily = fight.quest?.mob?.family
            for ((tag, nametag) in mobs) {
                if (!SlayerBossLogic.minibossShown(nametag.mob, questFamily, questMinibossesOnly.value)) continue
                val body = findBody(tag.stand, nametag, nearby)
                targets[body ?: tag.stand] = Highlight.MINIBOSS
                if (seenMinibosses.add(tag.stand.uuid)) {
                    PopupManager.toast("Slayer Miniboss", nametag.mob.name, accentColor = MINIBOSS_COLOR)
                }
            }
        }

        if (family != null) {
            val candidates = mobs.filter { (_, name) -> !name.mob.miniboss && name.mob.family == family }
            val boss = findBoss(candidates, tags, nearby, player.gameProfile.name, playerPosition)
            if (boss == null) {
                activeBoss = null
                hitsShield = null
                eggSac = null
                demons = emptyMap()
                demonsSinceMs = null
                currentAttunement = null
                twinclawsSeconds = null
                clearBeacons()
                renderTargets = RenderTargets(targets)
                return
            }
            activeBoss = boss
            if (highlightBoss.value) targets[boss.entity] = Highlight.BOSS
            val origin = boss.entity.position()
            val otherBosses = candidates.map { it.first.stand }.filter { it !== boss.tag.stand }
            val mechanicStands = if (otherBosses.isEmpty()) stands else stands.filter { stand ->
                val distance = stand.distanceToSqr(boss.tag.stand)
                otherBosses.none { stand.distanceToSqr(it) <= distance }
            }
            val mechanicTags = mechanicStands.mapNotNull(tagCache::get)
            when (family) {
                Family.VOIDGLOOM -> {
                    hitsShield = boss.nametag.shieldHits ?: run {
                        val position = boss.tag.stand.position()
                        mechanicTags.asSequence().filter { it.stand.distanceToSqr(position) <= 2.25 }
                            .firstNotNullOfOrNull { it.classification.shieldHits }
                    }
                    if (voidgloomHelpers.value) {
                        scanVoidgloom(level, origin, boss, mechanicStands, targets, now)
                    } else {
                        clearBeacons()
                    }
                }
                Family.TARANTULA -> scanEggSacs(origin, mechanicTags)
                Family.INFERNO -> scanBlaze(origin, boss, mechanicTags, targets, now)
                Family.BLOODFIEND -> scanVampire(boss, mechanicTags, mechanicStands, targets, now)
                else -> Unit
            }
        }
        renderTargets = RenderTargets(targets, placedBeacons.keys.toList())
    }

    private fun findBoss(
        candidates: List<Pair<Tag, Nametag>>, tags: List<Tag>, entities: List<LivingEntity>,
        playerName: String, playerPosition: Vec3,
    ): Boss? {
        val owners = tags.mapNotNull { tag -> tag.classification.owner?.let { tag.stand to it } }
        val owned = candidates.filter { (tag, _) ->
            val owner = owners.asSequence().filter { (stand, _) ->
                stand.position().subtract(tag.stand.position()).horizontalDistanceSqr() <= 0.36 &&
                    abs(stand.y - tag.stand.y) <= 2.0
            }.minByOrNull { (stand, _) -> stand.distanceToSqr(tag.stand) }
            if (owner != null) owner.second.equals(playerName, ignoreCase = true)
            else tag.stand === activeBoss?.tag?.stand
        }
        val (tag, name) = owned.minByOrNull { (tag, _) -> tag.stand.distanceToSqr(playerPosition) }
            ?: return null
        return Boss(tag, name, findBody(tag.stand, name, entities))
    }

    private fun findBody(tag: ArmorStand, nametag: Nametag, entities: List<LivingEntity>): LivingEntity? {
        val tarantulaType = when (nametag.mob.name) {
            SlayerBossLogic.PRIMORDIAL_JOCKEY -> EntityTypes.SKELETON
            SlayerBossLogic.PRIMORDIAL_VISCOUNT -> EntityTypes.CAVE_SPIDER
            else -> null
        }
        fun matches(entity: LivingEntity) = when (nametag.mob.family) {
            Family.REVENANT -> entity is Zombie
            Family.TARANTULA -> if (tarantulaType == null) entity is Spider else entity.type === tarantulaType
            Family.SVEN -> entity is Wolf
            Family.VOIDGLOOM -> entity.type === EntityTypes.ENDERMAN
            Family.INFERNO -> entity is Blaze
            Family.BLOODFIEND -> entity is RemotePlayer && entity.name.string.startsWith("Bloodfiend ")
        }

        val vehicle = tag.vehicle as? LivingEntity
        if (vehicle != null && vehicle.isAlive && matches(vehicle)) return vehicle
        return entities.asSequence().filter(::matches).mapNotNull { mob ->
            val horizontal = tag.position().subtract(mob.position()).horizontalDistanceSqr()
            val vertical = tag.y - mob.boundingBox.maxY
            if (horizontal > 0.81 || vertical !in -3.0..1.5) return@mapNotNull null
            mob to (horizontal + vertical * vertical * 0.25)
        }.minByOrNull { it.second }?.first
    }

    private fun scanVoidgloom(
        level: ClientLevel, origin: Vec3, boss: Boss, stands: List<ArmorStand>,
        targets: MutableMap<LivingEntity, Highlight>, now: Long,
    ) {
        val enderman = boss.body?.let { EntityTypes.ENDERMAN.tryCast(it) }
        val hasBeacon = enderman?.carriedBlock?.`is`(Blocks.BEACON) == true
        val thrown = enderman != null && carriedBeacon && !hasBeacon
        carriedBeacon = hasBeacon
        var flying: ArmorStand? = null
        var nearestFlight = Double.POSITIVE_INFINITY
        for (stand in stands) {
            val distance = stand.distanceToSqr(origin)
            if (distance > MECHANIC_RANGE * MECHANIC_RANGE) continue
            val mechanics = tagCache[stand]?.classification?.mechanics.orEmpty()
            if (Mechanic.BEACON in mechanics || stand.getItemBySlot(EquipmentSlot.HEAD).`is`(Items.BEACON)) {
                targets[stand] = Highlight.BEACON
                if (distance < nearestFlight) {
                    flying = stand
                    nearestFlight = distance
                }
            } else if (Mechanic.NUKEKUBI in mechanics || skullMechanic(stand) == Mechanic.NUKEKUBI) {
                targets[stand] = Highlight.NUKEKUBI
            }
        }
        val newFlight = flying != null && lastFlyingBeacon == null
        if (thrown || flying != null) lastGlyphSignalMs = now
        if (flying != null) lastFlyingBeacon = flying.position()

        val recentlyThrown = lastGlyphSignalMs?.let { now - it < 2_000L } == true
        val placed = updatePlacedBeacons(level, origin, now, recentlyThrown)
        if (thrown || newFlight || placed) announceBeacon(now)
        if (!recentlyThrown) lastFlyingBeacon = null
    }

    private fun updatePlacedBeacons(level: ClientLevel, origin: Vec3, now: Long, recentlyThrown: Boolean): Boolean {
        placedBeacons.entries.removeIf { (_, expiry) -> now >= expiry }
        val previous = lastBeaconScan
        if (previous != null && now - previous.atMs < BEACON_SCAN_INTERVAL_MS) return false
        val blocks = beaconBlocks(level, origin)
        var placed = false
        for (pos in blocks) {
            if (pos in placedBeacons || pos in previous?.blocks.orEmpty()) continue
            val center = Vec3.atCenterOf(pos)
            val previouslyInRange = previous != null && center.distanceToSqr(previous.center) <= MECHANIC_RANGE * MECHANIC_RANGE
            val nearFlight = recentlyThrown && lastFlyingBeacon?.let { center.distanceToSqr(it) <= 36.0 } == true
            if (recentlyThrown && (previouslyInRange || nearFlight)) {
                placedBeacons[pos] = now + BEACON_DURATION_MS
                placed = true
            }
        }
        lastBeaconScan = BeaconScan(now, origin, blocks)
        placedBeacons.keys.retainAll(blocks)
        return placed
    }

    private fun beaconBlocks(level: ClientLevel, center: Vec3): Set<BlockPos> {
        val min = BlockPos.containing(center.add(-MECHANIC_RANGE, 0.0, -MECHANIC_RANGE))
        val max = BlockPos.containing(center.add(MECHANIC_RANGE, 0.0, MECHANIC_RANGE))
        return buildSet {
            for (x in (min.x shr 4)..(max.x shr 4)) {
                for (z in (min.z shr 4)..(max.z shr 4)) {
                    val chunk = level.chunkSource.getChunk(x, z, ChunkStatus.FULL, false) ?: continue
                    for ((pos, entity) in chunk.blockEntities) {
                        if (entity is BeaconBlockEntity && Vec3.atCenterOf(pos).distanceToSqr(center) <= MECHANIC_RANGE * MECHANIC_RANGE) {
                            add(pos)
                        }
                    }
                }
            }
        }
    }

    private fun announceBeacon(now: Long) {
        val last = glyphAlertMs
        if (last != null && now - last < BEACON_DURATION_MS + 1_000L) return
        glyphAlertMs = now
        PopupManager.banner("BEACON!", "Yang Glyph", accentColor = ARGB.opaque(beaconColor.value),
            durationMs = 2_000, sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "slayer_beacon")
    }

    private fun scanEggSacs(origin: Vec3, tags: List<Tag>) {
        if (!eggSacHits.value) {
            eggSac = null
            return
        }
        val sacs = tags.mapNotNull { tag ->
            val sac = tag.classification.eggSac ?: return@mapNotNull null
            val distance = tag.stand.distanceToSqr(origin)
            if (distance > MECHANIC_RANGE * MECHANIC_RANGE) null else Triple(tag.stand, sac, distance)
        }
        eggSac = sacs.minByOrNull { it.third }?.second
        val fresh = sacs.filter { (stand, _, _) -> seenEggSacs.add(stand.uuid) }
        if (fresh.isNotEmpty()) {
            PopupManager.banner("egg sac", "shoot it", accentColor = EGG_SAC_COLOR,
                durationMs = 1_500, sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "slayer_egg_sac")
        }
    }

    private fun scanBlaze(origin: Vec3, boss: Boss, tags: List<Tag>, targets: MutableMap<LivingEntity, Highlight>, now: Long) {
        scanDemons(origin, tags, now)
        if (firePits.update(fight.quest?.tier?.let(SkyBlockNumbers::parseRomanNumeral), boss.nametag.health) &&
            firePitsWarning.value
        ) {
            PopupManager.banner("fire pits", "get off the ground", accentColor = PILLAR_COLOR, durationMs = 2_000,
                sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "slayer_fire_pits")
        }
        if (!blazeHelpers.value) {
            currentAttunement = null
            return
        }
        val attunementOrigin = boss.tag.stand.position()
        val attunementRange = 2.5
        val attunement = boss.nametag.attunement ?: tags.asSequence().mapNotNull { tag ->
            val distance = tag.stand.distanceToSqr(attunementOrigin)
            if (distance > attunementRange * attunementRange) return@mapNotNull null
            tag.classification.attunement?.let { it to distance }
        }.minByOrNull { it.second }?.first
        currentAttunement = attunement
        attunement?.let(::announceAttunement)
        val pillars = tags.mapNotNull { tag ->
            val pillar = tag.classification.firePillar ?: return@mapNotNull null
            if (tag.stand.distanceToSqr(origin) > MECHANIC_RANGE * MECHANIC_RANGE) return@mapNotNull null
            tag.stand to pillar
        }
        for ((stand, _) in pillars) targets[stand] = Highlight.FIRE_PILLAR
        val pillar = pillars.minByOrNull { (stand, _) -> stand.distanceToSqr(origin) }?.second
        if (pillar != null && pillar != lastPillar) {
            PopupManager.banner("Fire Pillar", "${pillar.seconds}s, ${pillar.hits} hits", accentColor = PILLAR_COLOR,
                durationMs = 1_200, tag = "slayer_fire_pillar")
        }
        lastPillar = pillar
    }

    private fun scanDemons(origin: Vec3, tags: List<Tag>, now: Long) {
        demons = if (!demonHud.value) emptyMap() else tags.asSequence()
            .filter { it.stand.distanceToSqr(origin) <= MECHANIC_RANGE * MECHANIC_RANGE }
            .mapNotNull { it.classification.demon }
            .associateBy { it.demon }
        demonsSinceMs = if (demons.isEmpty()) null else demonsSinceMs ?: now
    }

    private fun announceAttunement(attunement: Attunement) {
        if (attunement == lastAttunement) return
        lastAttunement = attunement
        val color = when (attunement) {
            Attunement.ASHEN -> 0xFFA2A2AA.toInt()
            Attunement.AURIC -> STEAK_COLOR
            Attunement.SPIRIT -> 0xFFF7F5FF.toInt()
            Attunement.CRYSTAL -> 0xFF58E4FF.toInt()
        }
        PopupManager.banner(attunement.name, "Inferno Demonlord attunement", accentColor = color, tag = "slayer_attunement")
    }

    private fun scanVampire(
        boss: Boss, tags: List<Tag>, stands: List<ArmorStand>, targets: MutableMap<LivingEntity, Highlight>, now: Long,
    ) {
        if (!vampireHelpers.value) {
            vampirePhases = emptySet()
            twinclawsSeconds = null
            holyIce.reset()
            return
        }
        val position = boss.entity.position()
        val phases = boss.nametag.mechanics.toMutableSet()
        var twinclaws: Double? = null
        for (tag in tags) {
            val stand = tag.stand
            val distance = stand.distanceToSqr(position)
            if (distance > MECHANIC_RANGE * MECHANIC_RANGE) continue
            val mechanics = tag.classification.mechanics
            if (Mechanic.ICHOR in mechanics) targets[stand] = Highlight.ICHOR
            if (distance <= 25.0) {
                phases.addAll(mechanics)
                twinclaws = twinclaws ?: tag.classification.twinclawsSeconds
            }
        }
        twinclawsSeconds = twinclaws
        if (holyIce.update(Mechanic.TWINCLAWS in phases, now, holyIceDelay.value.toLong()) && holyIceAlert.value) {
            PopupManager.banner("holy ice", "twinclaws incoming", accentColor = HOLY_ICE_COLOR, durationMs = 1_500,
                sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "slayer_holy_ice")
        }
        for (stand in stands) {
            if (stand.distanceToSqr(position) > MECHANIC_RANGE * MECHANIC_RANGE) continue
            when (skullMechanic(stand)) {
                Mechanic.ICHOR -> targets[stand] = Highlight.ICHOR
                Mechanic.KILLER_SPRING -> if (killerSprings.value) targets[stand] = Highlight.KILLER_SPRING
                else -> Unit
            }
        }
        if (Mechanic.STEAK in phases) {
            targets[boss.entity] = Highlight.STEAK
            if (Mechanic.STEAK !in vampirePhases) {
                PopupManager.banner("STEAK NOW!", boss.nametag.title, accentColor = STEAK_COLOR,
                    sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "slayer_steak")
            }
        }
        if (Mechanic.TWINCLAWS in phases && Mechanic.TWINCLAWS !in vampirePhases) {
            PopupManager.banner("TWINCLAWS!", accentColor = ICHOR_COLOR, durationMs = 1_750, tag = "slayer_twinclaws")
        }
        vampirePhases = phases
    }

    private fun skullMechanic(stand: ArmorStand): Mechanic? {
        val head = stand.getItemBySlot(EquipmentSlot.HEAD)
        val profile = head.get(DataComponents.PROFILE)?.partialProfile() ?: return null
        return profile.properties().get("textures").firstNotNullOfOrNull { SlayerBossLogic.skullMechanic(it.value()) }
    }

    private fun hudLines(): List<String> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        return buildList {
            fight.spawnedAtMs?.let { start ->
                add("Boss: ${fight.quest?.title.orEmpty()}")
                val health = activeBoss?.nametag?.health
                val hits = hitsShield
                if (hits != null) add("Hits shield: $hits")
                if (health != null) {
                    val current = formatCoins(health.current.toDouble())
                    val maximum = health.maximum?.let { "/${formatCoins(it.toDouble())}" }.orEmpty()
                    add("HP: $current$maximum ❤")
                }
                add("Elapsed: ${formatDuration(nowMs() - start)}")
                if (activeBoss != null && vampireHelpers.value && Mechanic.MANIA in vampirePhases) add("Phase: MANIA")
                twinclawsSeconds?.let { add(String.format(Locale.ROOT, "twinclaws: %.1fs", it)) }
                eggSac?.let { add("egg sac: ${it.hits}/${it.required} hits, ${it.seconds}s") }
                currentAttunement?.let(::attunementLine)?.let(::add)
                demonLines()?.let(::addAll)
            }
            fight.lastKillMs?.let { add("Last kill: ${seconds(it)}") }
            val family = fight.quest?.mob?.family ?: lastRngFamily
            rngMeters[family]?.let { meter ->
                val xp = meter.storedXp?.let { String.format(Locale.ROOT, "%,d Stored XP", it) }
                val percent = meter.percent?.let { "${it.toBigDecimal().stripTrailingZeros().toPlainString()}%" }
                val progress = if (xp != null && percent != null) "$xp ($percent)" else xp ?: percent
                if (progress != null) add("RNG Meter: $progress")
            }
        }
    }

    private fun attunementLine(attunement: Attunement): String {
        val dagger = SlayerBossLogic.dagger(attunement)
        val line = "attunement: ${attunement.name.lowercase(Locale.ROOT)}, ${dagger.label}"
        if (!daggerHint.value) return line
        val held = Minecraft.getInstance().player?.mainHandItem?.hoverName?.string?.let(SlayerBossLogic::heldDagger)
        return when (held) {
            null -> line
            dagger -> "$line ✔"
            else -> "$line ✘"
        }
    }

    private fun demonLines(): List<String>? {
        val since = demonsSinceMs ?: return null
        return buildList {
            add("demons: ${formatDuration(nowMs() - since)}")
            for (demon in Demon.entries) {
                val tag = demons[demon] ?: continue
                val health = tag.health?.let { " ${formatCoins(it.current.toDouble())} ❤" }.orEmpty()
                add("${demon.label}:$health")
            }
        }
    }

    private fun seconds(millis: Long) = String.format(Locale.ROOT, "%.1fs", millis / 1_000.0)

    private fun clearFightVisuals() {
        activeBoss = null
        hitsShield = null
        lastAttunement = null
        lastPillar = null
        vampirePhases = emptySet()
        eggSac = null
        demons = emptyMap()
        demonsSinceMs = null
        currentAttunement = null
        twinclawsSeconds = null
        firePits.reset()
        holyIce.reset()
        clearBeacons()
    }

    private fun clearBeacons() {
        carriedBeacon = false
        lastBeaconScan = null
        lastFlyingBeacon = null
        lastGlyphSignalMs = null
        glyphAlertMs = null
        placedBeacons.clear()
    }

    private fun clearWorld() {
        fight.clearQuest()
        recentQuestFamily = null
        clearTagCache()
        clearFightVisuals()
        renderTargets = RenderTargets()
        seenMinibosses.clear()
        seenEggSacs.clear()
    }

    private fun clearTagCache() {
        classifiedFamily = null
        entityScanDelay = 0
        tagCache.clear()
    }

    private fun reset() {
        fight = SlayerBossLogic.Fight()
        rngMeters.clear()
        lastRngFamily = null
        clearWorld()
    }

    private fun tint(kind: Highlight): Int? = when (kind) {
        Highlight.BOSS -> bossColor.value.takeIf { highlightBoss.value }
        Highlight.MINIBOSS -> MINIBOSS_COLOR.takeIf { highlightMiniboss.value }
        Highlight.BEACON -> beaconColor.value.takeIf { voidgloomHelpers.value }
        Highlight.NUKEKUBI -> 0xFFFF4CE8.toInt().takeIf { voidgloomHelpers.value }
        Highlight.FIRE_PILLAR -> PILLAR_COLOR.takeIf { blazeHelpers.value }
        Highlight.ICHOR -> ICHOR_COLOR.takeIf { vampireHelpers.value }
        Highlight.STEAK -> STEAK_COLOR.takeIf { vampireHelpers.value }
        Highlight.KILLER_SPRING -> KILLER_SPRING_COLOR.takeIf { vampireHelpers.value && killerSprings.value }
    }?.let(ARGB::opaque)

    private fun render(event: WorldRenderEvent) {
        val targets = renderTargets
        if (targets.entities.isEmpty() && targets.beacons.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context) {
            for ((entity, kind) in targets.entities) {
                if (!entity.isAlive) continue
                val color = tint(kind) ?: continue
                WorldRenderUtil.emitBox(this, bounds(entity, kind, event.tickDelta), color, ColorUtil.withAlpha(color, 0x30))
            }
            tint(Highlight.BEACON)?.let { color ->
                val fill = ColorUtil.withAlpha(color, 0x30)
                for (pos in targets.beacons) WorldRenderUtil.emitBlockBox(this, pos.x, pos.y, pos.z, color, fill)
            }
        }
    }

    private fun bounds(entity: LivingEntity, kind: Highlight, tickDelta: Float): AABB {
        if (entity !is ArmorStand) return entity.interpolatedBox(tickDelta, inflate = 0.08)
        val position = entity.getPosition(tickDelta)
        return when (kind) {
            Highlight.BEACON, Highlight.NUKEKUBI, Highlight.ICHOR, Highlight.KILLER_SPRING ->
                AABB.ofSize(position.add(0.0, entity.eyeHeight.toDouble(), 0.0), 0.75, 0.75, 0.75)
            Highlight.FIRE_PILLAR -> AABB.ofSize(position.add(0.0, -0.5, 0.0), 1.0, 2.0, 1.0)
            else -> AABB.ofSize(position.add(0.0, -0.75, 0.0), 1.1, 2.3, 1.1)
        }
    }
}
