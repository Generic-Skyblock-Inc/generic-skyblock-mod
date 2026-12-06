package dev.gsm.features.slayers

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.slayers.SlayerBossLogic.Family
import dev.gsm.features.slayers.SlayerBossLogic.FightUpdate
import dev.gsm.features.slayers.SlayerBossLogic.Mechanic
import dev.gsm.features.slayers.SlayerBossLogic.NameClassification
import dev.gsm.features.slayers.SlayerBossLogic.Nametag
import dev.gsm.features.slayers.SlayerBossLogic.SCAN_RANGE
import dev.gsm.ui.hud.HudLine
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.player.RemotePlayer
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.util.ARGB
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.animal.wolf.Wolf
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.Blaze
import net.minecraft.world.entity.monster.spider.Spider
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

internal abstract class SlayerFightFeature(
    id: String, name: String, description: String, defaultEnabled: Boolean, islands: Set<SkyBlockIsland> = emptySet(),
) : Feature(id, name, description, Category.SLAYERS, islands, defaultEnabled) {
    init {
        SlayerFight.join(this)
    }

    open val scansWithoutBoss: Boolean get() = false

    val fightsHere: Boolean get() = enabled && (islands.isEmpty() || GsmMod.skyBlock.island in islands)

    open fun fightUpdated(update: FightUpdate) {}

    open fun mobsScanned(scan: SlayerFight.MobScan) {}

    open fun bossFound(scan: SlayerFight.BossScan) {}

    open fun mechanicsScanned(scan: SlayerFight.BossScan) {}

    open fun bossLost() {}

    open fun fightCleared() {}

    open fun worldCleared() {}

    open fun bossHudLines(): List<HudLine> = emptyList()

    protected open fun reset() {
        fightCleared()
        worldCleared()
    }

    final override fun onEnable() = SlayerFight.followerEnabled()

    final override fun onDisable() {
        reset()
        SlayerFight.followerDisabled()
    }
}

internal object SlayerFight {
    private const val ENTITY_SCAN_INTERVAL_TICKS = 3
    private const val BEFORE_FEATURES = 1
    private val skyBlockOnly = emptySet<SkyBlockIsland>()

    enum class Shape { NAMETAG, SKULL, PILLAR }

    class Highlight(val shape: Shape, val tint: () -> Int?)

    data class Tag(val stand: ArmorStand, val name: Component, val classification: NameClassification)

    data class Boss(val tag: Tag, val nametag: Nametag, val body: LivingEntity?) {
        val entity: LivingEntity get() = body ?: tag.stand
    }

    class MobScan(
        val mobs: List<Pair<Tag, Nametag>>,
        val tags: List<Tag>,
        val nearby: List<LivingEntity>,
        val highlights: MutableMap<LivingEntity, Highlight>,
    )

    class BossScan(
        val level: ClientLevel,
        val family: Family,
        val boss: Boss,
        val stands: List<ArmorStand>,
        val tags: List<Tag>,
        val nearby: List<LivingEntity>,
        val highlights: MutableMap<LivingEntity, Highlight>,
        val now: Long,
    ) {
        val origin: Vec3 = boss.entity.position()
        private val tagsByStand by lazy { tags.associateBy(Tag::stand) }

        fun tagOf(stand: ArmorStand): Tag? = tagsByStand[stand]
    }

    private class RenderTargets(
        val minibosses: Map<LivingEntity, Highlight> = emptyMap(),
        val entities: Map<LivingEntity, Highlight> = minibosses,
    )

    private val followers = CopyOnWriteArrayList<Feature>()
    private val fighters = CopyOnWriteArrayList<SlayerFightFeature>()
    private var following = false
    private var fight = SlayerBossLogic.Fight()
    private var recentQuestFamily: Family? = null
    private var entityScanDelay = 0
    private var classifiedFamily: Family? = null
    private val tagCache = mutableMapOf<ArmorStand, Tag>()

    var activeBoss: Boss? = null
        private set

    @Volatile
    private var renderTargets = RenderTargets()

    val quest: Nametag? get() = fight.quest
    val questFamily: Family? get() = fight.quest?.mob?.family
    val lastQuestFamily: Family? get() = questFamily ?: recentQuestFamily
    val spawnedAtMs: Long? get() = fight.spawnedAtMs
    val spawnedFamily: Family? get() = questFamily?.takeIf { fight.spawnedAtMs != null }
    val lastKillMs: Long? get() = fight.lastKillMs
    val awaitingNextQuest: Boolean get() = fight.awaitingNextQuest

    init {
        GsmMod.events.subscribe<ScoreboardUpdateEvent>(BEFORE_FEATURES, skyBlockOnly, ::tracking) { event ->
            val lines = if (GsmMod.skyBlock.inSkyBlock) event.lines else emptyList()
            val previousSpawn = fight.spawnedAtMs
            fightUpdated(fight.scoreboard(lines, nowMs()), previousSpawn)
        }
        GsmMod.events.subscribe<ChatMessageEvent>(BEFORE_FEATURES, skyBlockOnly, ::tracking, ::onChat)
        GsmMod.events.subscribe<ClientTickEvent>(BEFORE_FEATURES, skyBlockOnly, ::tracking, ::onTick)
        GsmMod.events.subscribe<WorldRenderEvent>(islandScope = skyBlockOnly, enabledCheck = ::scanning, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
    }

    fun follow(feature: Feature) {
        followers += feature
    }

    fun join(feature: SlayerFightFeature) {
        followers += feature
        fighters += feature
    }

    fun followerEnabled() {
        if (following) return
        following = true
        if (GsmMod.skyBlock.inSkyBlock) fight.scoreboard(GsmMod.skyBlock.scoreboardLines, nowMs())
    }

    fun followerDisabled() {
        if (!tracking()) {
            following = false
            reset()
        } else if (!scanning()) {
            clearScan()
        }
    }

    fun bossHudLines(): List<HudLine> = fighters.filter { it.enabled }.flatMap { it.bossHudLines() }

    fun nearbyEntities(level: ClientLevel, player: LocalPlayer): List<LivingEntity> {
        val position = player.position()
        val area = AABB.ofSize(position, 2 * SCAN_RANGE, 2 * SCAN_RANGE, 2 * SCAN_RANGE)
        return level.getEntitiesOfClass(LivingEntity::class.java, area) {
            it !== player && it.isAlive && SlayerBossLogic.withinScanRange(it.distanceToSqr(position))
        }
    }

    fun findBody(tag: ArmorStand, nametag: Nametag, entities: List<LivingEntity>): LivingEntity? {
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

    fun skullMechanic(stand: ArmorStand): Mechanic? {
        val head = stand.getItemBySlot(EquipmentSlot.HEAD)
        val profile = head.get(DataComponents.PROFILE)?.partialProfile() ?: return null
        return profile.properties().get("textures").firstNotNullOfOrNull { SlayerBossLogic.skullMechanic(it.value()) }
    }

    private fun tracking(): Boolean = followers.any { it.enabled }

    private fun scanning(): Boolean = fighters.any { it.enabled }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !GsmMod.skyBlock.inSkyBlock) return
        val previousSpawn = fight.spawnedAtMs
        fightUpdated(fight.chat(event.plain, nowMs()), previousSpawn)
    }

    private fun fightUpdated(update: FightUpdate?, previousSpawn: Long?) {
        fight.quest?.mob?.family?.let { recentQuestFamily = it }
        if (update != null || previousSpawn != fight.spawnedAtMs) {
            entityScanDelay = 0
            clearFight()
            renderTargets = RenderTargets(renderTargets.minibosses)
        }
        if (update == null) return
        for (feature in fighters) if (feature.enabled) feature.fightUpdated(update)
    }

    private fun onTick(event: ClientTickEvent) {
        val now = nowMs()
        fight.expireSidebar(now)
        if (scanning()) scan(event.client, now)
    }

    private fun scan(client: Minecraft, now: Long) {
        val level = client.level ?: return
        val player = client.player ?: return
        if (!GsmMod.skyBlock.inSkyBlock) {
            clearScan()
            return
        }
        val family = spawnedFamily
        if (family == null && (activeBoss != null || classifiedFamily != null)) {
            clearFight()
            renderTargets = RenderTargets(renderTargets.minibosses)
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
        if (family == null && fighters.none { it.fightsHere && it.scansWithoutBoss }) {
            tagCache.clear()
            renderTargets = RenderTargets()
            return
        }

        val playerPosition = player.position()
        val nearby = nearbyEntities(level, player)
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
        val minibosses = mutableMapOf<LivingEntity, Highlight>()
        val mobScan = MobScan(mobs, tags, nearby, minibosses)
        for (feature in fighters) if (feature.fightsHere) feature.mobsScanned(mobScan)
        if (family == null) {
            renderTargets = RenderTargets(minibosses)
            return
        }

        val candidates = mobs.filter { (_, name) -> !name.mob.miniboss && name.mob.family == family }
        val boss = findBoss(candidates, tags, nearby, player.gameProfile.name, playerPosition)
        if (boss == null) {
            activeBoss = null
            for (feature in fighters) feature.bossLost()
            renderTargets = RenderTargets(minibosses)
            return
        }
        activeBoss = boss
        val otherBosses = candidates.map { it.first.stand }.filter { it !== boss.tag.stand }
        val mechanicStands = if (otherBosses.isEmpty()) stands else stands.filter { stand ->
            val distance = stand.distanceToSqr(boss.tag.stand)
            otherBosses.none { stand.distanceToSqr(it) <= distance }
        }
        val highlights = LinkedHashMap<LivingEntity, Highlight>(minibosses)
        val bossScan = BossScan(level, family, boss, mechanicStands, mechanicStands.mapNotNull(tagCache::get), nearby, highlights, now)
        for (feature in fighters) if (feature.fightsHere) feature.bossFound(bossScan)
        for (feature in fighters) if (feature.fightsHere) feature.mechanicsScanned(bossScan)
        renderTargets = RenderTargets(minibosses, highlights)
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

    private fun clearFight() {
        activeBoss = null
        for (feature in fighters) feature.fightCleared()
    }

    private fun clearScan() {
        clearFight()
        classifiedFamily = null
        entityScanDelay = 0
        tagCache.clear()
        renderTargets = RenderTargets()
    }

    private fun clearWorld() {
        fight.clearQuest()
        recentQuestFamily = null
        clearScan()
        for (feature in fighters) feature.worldCleared()
    }

    private fun reset() {
        fight = SlayerBossLogic.Fight()
        clearWorld()
    }

    private fun render(event: WorldRenderEvent) {
        val targets = renderTargets.entities
        if (targets.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context) {
            for ((entity, highlight) in targets) {
                if (!entity.isAlive) continue
                val color = highlight.tint()?.let(ARGB::opaque) ?: continue
                WorldRenderUtil.emitBox(this, bounds(entity, highlight.shape, event.tickDelta), color, ColorUtil.withAlpha(color, 0x30))
            }
        }
    }

    private fun bounds(entity: LivingEntity, shape: Shape, tickDelta: Float): AABB {
        if (entity !is ArmorStand) return entity.interpolatedBox(tickDelta, inflate = 0.08)
        val position = entity.getPosition(tickDelta)
        return when (shape) {
            Shape.SKULL -> AABB.ofSize(position.add(0.0, entity.eyeHeight.toDouble(), 0.0), 0.75, 0.75, 0.75)
            Shape.PILLAR -> AABB.ofSize(position.add(0.0, -0.5, 0.0), 1.0, 2.0, 1.0)
            Shape.NAMETAG -> AABB.ofSize(position.add(0.0, -0.75, 0.0), 1.1, 2.3, 1.1)
        }
    }
}
