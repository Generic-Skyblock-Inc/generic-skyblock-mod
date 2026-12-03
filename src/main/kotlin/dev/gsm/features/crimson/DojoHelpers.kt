package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.drawChestHeader
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.Locale

@GsmFeature
internal object DojoHelpers : Feature(
    "dojo_helpers", "Dojo Helpers", "solves the dojo tests", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.CRIMSON_ISLE), defaultEnabled = true,
) {
    private const val MOB_RANGE = 50.0
    private const val MOB_HEIGHT = 12.0
    private const val WOOL_RADIUS = 20
    private const val WOOL_BELOW = 3
    private const val WOOL_ABOVE = 12
    private const val WOOL_SCAN_INTERVAL_TICKS = 2
    private const val BASE_SEARCH_RADIUS = 10
    private const val BASE_SEARCH_DEPTH = 5
    private const val FIREBALL_RAY_LENGTH = 100.0
    private const val CONTROL_LOOK_RANGE = 30.0
    private const val ORANGE = 0xFFFFA300.toInt()
    private const val LIGHT_GRAY = 0xFFC0C0C0.toInt()

    private val forceHelper = toggle("force_helper", "Force", true).describedAs("marks negative zombies and shows despawn timers")
    private val staminaHelper = toggle("stamina_helper", "Stamina", true).describedAs("shows wall holes, green when coming at you")
    private val masteryHelper = toggle("mastery_helper", "Mastery", true).describedAs("orders wool blocks with shoot timers")
    private val disciplineHelper = toggle("discipline_helper", "Discipline", true).describedAs("marks zombies matching your sword")
    private val swiftnessHelper = toggle("swiftness_helper", "Swiftness", true).describedAs("marks the next wool block")
    private val controlHelper = toggle("control_helper", "Control", true).describedAs("predicts where to look")
    private val tenacityHelper = toggle("tenacity_helper", "Tenacity", true).describedAs("shows fireball paths and landing spots")
    private val rankDisplay = toggle("rank_display", "Ranks and Next Belt", true)

    private data class RankPanel(val screen: AbstractContainerScreen<*>, val lines: List<Component>)

    private data class ZombieMark(val zombie: Zombie, val color: Int, val timerMs: Long?)
    private data class FireballLine(val from: Vec3, val to: Vec3, val hit: BlockPos?)

    private val session = DojoSession()
    private val forceTimers = ForceTimers()
    private val hurtTimes = mutableMapOf<Int, Int>()
    private val wool = WoolTracker()
    private val control = ControlPredictor()
    private val fireballs = FireballPaths()
    private var staminaBase: BlockPos? = null
    private var staminaHoles = emptyList<TrackedHole>()
    private var sampleDelay = 0

    @Volatile
    private var zombieMarks = emptyList<ZombieMark>()

    @Volatile
    private var woolMarks = emptyList<WoolTracker.Seen>()

    @Volatile
    private var holeMarks = emptyList<TrackedHole>()

    @Volatile
    private var controlTarget: WitherSkeleton? = null

    @Volatile
    private var fireballLines = emptyList<FireballLine>()

    @Volatile
    private var pingMs = 0

    private var rankPanel: RankPanel? = null

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderRanks)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun updateRanks(screen: AbstractContainerScreen<*>?) {
        if (!rankDisplay.value || screen == null || stripFormatting(screen.title.string).trim() != DojoRanks.MENU_TITLE) {
            rankPanel = null
            return
        }
        val tests = screen.chestSlots().mapNotNull { slot ->
            if (slot.item.isEmpty) return@mapNotNull null
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            DojoRanks.test(metadata.displayName, metadata.lore)
        }
        val summary = DojoRanks.summary(tests)
        rankPanel = summary?.let { RankPanel(screen, DojoRanks.lines(it).map(Component::literal)) }
    }

    private fun renderRanks(event: ContainerRenderEvent) {
        if (!rankDisplay.value) return
        val panel = rankPanel ?: return
        if (panel.screen !== event.screen) return
        drawChestHeader(event.graphics, event.screen, panel.lines, ORANGE)
    }

    private fun clear() {
        session.reset()
        clearChallenge()
        rankPanel = null
    }

    private fun clearChallenge() {
        forceTimers.clear()
        hurtTimes.clear()
        wool.clear()
        control.clear()
        fireballs.clear()
        staminaBase = null
        staminaHoles = emptyList()
        sampleDelay = 0
        zombieMarks = emptyList()
        woolMarks = emptyList()
        holeMarks = emptyList()
        controlTarget = null
        fireballLines = emptyList()
        pingMs = 0
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        when (val change = session.onChat(event.plain)) {
            is DojoSession.Change.Started -> {
                clearChallenge()
                if (change.challenge == DojoChallenge.TENACITY) ignoreExistingStands()
            }
            DojoSession.Change.Ended -> clearChallenge()
            null -> Unit
        }
    }

    private fun ignoreExistingStands() {
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val player = client.player ?: return
        fireballs.ignore(level.getEntitiesOfClass(ArmorStand::class.java, mobArea(player)) { true }.map { it.id })
    }

    private fun isActive(challenge: DojoChallenge): Boolean = session.challenge == challenge && when (challenge) {
        DojoChallenge.FORCE -> forceHelper.value
        DojoChallenge.STAMINA -> staminaHelper.value
        DojoChallenge.MASTERY -> masteryHelper.value
        DojoChallenge.DISCIPLINE -> disciplineHelper.value
        DojoChallenge.SWIFTNESS -> swiftnessHelper.value
        DojoChallenge.CONTROL -> controlHelper.value
        DojoChallenge.TENACITY -> tenacityHelper.value
    }

    private fun onTick(event: ClientTickEvent) {
        updateRanks(event.client.gui.screen() as? AbstractContainerScreen<*>)
        val challenge = session.challenge ?: return
        val client = event.client
        val level = client.level ?: return
        val player = client.player ?: return
        if (!isActive(challenge)) return
        pingMs = client.connection?.getPlayerInfo(player.uuid)?.latency ?: 0
        val now = nowMs()
        when (challenge) {
            DojoChallenge.FORCE, DojoChallenge.DISCIPLINE -> zombieMarks = markZombies(level, player, challenge, now)
            DojoChallenge.MASTERY, DojoChallenge.SWIFTNESS -> if (sampleDelay-- <= 0) {
                sampleDelay = WOOL_SCAN_INTERVAL_TICKS - 1
                wool.update(scanLimeWool(level, player.blockPosition()), now)
                woolMarks = wool.ordered
            }
            DojoChallenge.STAMINA -> if (sampleDelay-- <= 0) {
                sampleDelay = ControlPredictor.SAMPLE_INTERVAL_TICKS - 1
                updateStamina(level, player)
            }
            DojoChallenge.CONTROL -> if (sampleDelay-- <= 0) {
                sampleDelay = ControlPredictor.SAMPLE_INTERVAL_TICKS - 1
                val target = controlTarget?.takeIf { it.isAlive && !it.isRemoved }
                    ?: level.getEntitiesOfClass(WitherSkeleton::class.java, mobArea(player)) { it.isAlive }
                        .minByOrNull { it.distanceToSqr(player) }
                if (target !== controlTarget) control.clear()
                controlTarget = target
                if (target != null) control.sample(target.position(), pingMs, now)
            }
            DojoChallenge.TENACITY -> fireballLines = traceFireballs(level, player)
        }
    }

    private fun mobArea(player: LocalPlayer): AABB = AABB.ofSize(player.position(), 2 * MOB_RANGE, 2 * MOB_HEIGHT, 2 * MOB_RANGE)

    private fun markZombies(level: ClientLevel, player: LocalPlayer, challenge: DojoChallenge, now: Long): List<ZombieMark> {
        val area = mobArea(player)
        val zombies = level.getEntitiesOfClass(Zombie::class.java, area) { it.isAlive }
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, area) { it.hasCustomName() && !it.isPassenger }
        fun nameOf(zombie: Zombie): String? {
            val tagArea = zombie.boundingBox.inflate(0.0, 2.0, 0.0)
            return stands.firstOrNull { tagArea.contains(it.position()) }?.customName?.string
        }
        if (challenge == DojoChallenge.DISCIPLINE) {
            val sword = DisciplineSword.forItem(SkyBlockItemUtil.metadata(player.mainHandItem).id) ?: return emptyList()
            return zombies.filter { zombie -> nameOf(zombie)?.let(sword::matches) == true }.map { ZombieMark(it, sword.color, null) }
        }
        forceTimers.observe(zombies.map { it.id }, now)
        hurtTimes.keys.retainAll(zombies.map { it.id }.toSet())
        return zombies.map { zombie ->
            val previousHurt = hurtTimes.put(zombie.id, zombie.hurtTime) ?: 0
            if (zombie.hurtTime > previousHurt) forceTimers.hit(zombie.id, now)
            val negative = nameOf(zombie)?.let(ForceTimers::isNegative) == true
            ZombieMark(zombie, if (negative) HudText.RED else 0, forceTimers.remainingMs(zombie.id, now))
        }
    }

    private fun scanLimeWool(level: ClientLevel, center: BlockPos): Set<GridPos> {
        val limeWool = Blocks.WOOL.lime()
        val minX = center.x - WOOL_RADIUS
        val maxX = center.x + WOOL_RADIUS
        val minY = center.y - WOOL_BELOW
        val maxY = center.y + WOOL_ABOVE
        val minZ = center.z - WOOL_RADIUS
        val maxZ = center.z + WOOL_RADIUS
        val found = mutableSetOf<GridPos>()
        for (chunkX in SectionPos.blockToSectionCoord(minX)..SectionPos.blockToSectionCoord(maxX)) {
            for (chunkZ in SectionPos.blockToSectionCoord(minZ)..SectionPos.blockToSectionCoord(maxZ)) {
                val chunk = level.chunkSource.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false) ?: continue
                for (sectionY in SectionPos.blockToSectionCoord(minY)..SectionPos.blockToSectionCoord(maxY)) {
                    val index = chunk.getSectionIndexFromSectionY(sectionY)
                    if (index !in chunk.sections.indices) continue
                    val section = chunk.getSection(index)
                    if (section.hasOnlyAir() || !section.maybeHas { it.`is`(limeWool) }) continue
                    val originX = SectionPos.sectionToBlockCoord(chunkX)
                    val originY = SectionPos.sectionToBlockCoord(sectionY)
                    val originZ = SectionPos.sectionToBlockCoord(chunkZ)
                    for (x in maxOf(minX, originX)..minOf(maxX, originX + 15)) {
                        for (z in maxOf(minZ, originZ)..minOf(maxZ, originZ + 15)) {
                            for (y in maxOf(minY, originY)..minOf(maxY, originY + 15)) {
                                if (section.getBlockState(x - originX, y - originY, z - originZ).`is`(limeWool)) found.add(GridPos(x, y, z))
                            }
                        }
                    }
                }
            }
        }
        return found
    }

    private fun updateStamina(level: ClientLevel, player: LocalPlayer) {
        val base = staminaBase ?: findStaminaBase(level, player.blockPosition()).also { staminaBase = it } ?: return
        val cursor = BlockPos.MutableBlockPos()
        val holes = StaminaWalls.findHoles(base.x, base.y, base.z) { x, y, z -> !level.getBlockState(cursor.set(x, y, z)).isAir }
        staminaHoles = StaminaWalls.track(staminaHoles, holes)
        holeMarks = staminaHoles
    }

    private fun findStaminaBase(level: ClientLevel, feet: BlockPos): BlockPos? {
        for (dy in -BASE_SEARCH_DEPTH..-1) {
            for (dx in -BASE_SEARCH_RADIUS..BASE_SEARCH_RADIUS) {
                for (dz in -BASE_SEARCH_RADIUS..BASE_SEARCH_RADIUS) {
                    val pos = feet.offset(dx, dy, dz)
                    if (level.getBlockState(pos).`is`(Blocks.CHISELED_STONE_BRICKS)) return pos
                }
            }
        }
        return null
    }

    private fun traceFireballs(level: ClientLevel, player: LocalPlayer): List<FireballLine> {
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, mobArea(player)) { it.isAlive }
        val paths = fireballs.observe(stands.associate { it.id to it.position() })
        return paths.map { path ->
            val end = path.from.add(path.direction.scale(FIREBALL_RAY_LENGTH))
            val hit = level.clip(ClipContext(path.from, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, player))
            if (hit.type == HitResult.Type.BLOCK) FireballLine(path.from, hit.location, hit.blockPos) else FireballLine(path.from, end, null)
        }
    }

    private fun render(event: WorldRenderEvent) {
        val challenge = session.challenge ?: return
        if (!isActive(challenge)) return
        val player = Minecraft.getInstance().player ?: return
        val camera = WorldRenderUtil.cameraPos(event.context)
        val now = nowMs()
        when (challenge) {
            DojoChallenge.FORCE, DojoChallenge.DISCIPLINE -> renderZombies(event, camera)
            DojoChallenge.MASTERY -> renderMastery(event, player, camera, now)
            DojoChallenge.SWIFTNESS -> renderSwiftness(event)
            DojoChallenge.STAMINA -> renderStamina(event, player)
            DojoChallenge.CONTROL -> renderControl(event, player, now)
            DojoChallenge.TENACITY -> renderTenacity(event)
        }
    }

    private fun renderZombies(event: WorldRenderEvent, camera: Vec3) {
        val marks = zombieMarks
        if (marks.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context) {
            for (mark in marks) {
                if (!mark.zombie.isAlive) continue
                if (mark.color != 0) {
                    WorldRenderUtil.emitBox(this, mark.zombie.interpolatedBox(event.tickDelta, inflate = 0.05), mark.color,
                        ColorUtil.withAlpha(mark.color, 0x30))
                }
                val remaining = mark.timerMs ?: continue
                val eye = mark.zombie.getEyePosition(event.tickDelta)
                val color = when {
                    remaining > 1_000 -> HudText.GREEN
                    remaining > 0 -> HudText.YELLOW
                    else -> HudText.RED
                }
                WorldRenderUtil.emitDistanceText(this, camera, eye.x, eye.y + 0.8, eye.z, seconds(remaining, 1), color)
            }
        }
    }

    private fun renderMastery(event: WorldRenderEvent, player: LocalPlayer, camera: Vec3, now: Long) {
        val blocks = woolMarks
        if (blocks.isEmpty()) return
        val eye = player.getEyePosition(event.tickDelta)
        val ping = pingMs
        WorldRenderUtil.drawGizmos(event.context) {
            val start = eye.add(player.getViewVector(event.tickDelta).scale(2.0))
            WorldRenderUtil.emitPolyline(this, listOf(start) + blocks.take(2).map { it.position.center() }, LIGHT_GRAY, lineWidth = 1f)
            for ((index, block) in blocks.withIndex()) {
                val center = block.position.center()
                val remaining = MasteryTiming.shootInMs(block.firstSeenMs, now, ping, eye.distanceTo(center))
                val color = if (index == 0) HudText.GREEN else HudText.YELLOW
                WorldRenderUtil.emitBlockBox(this, block.position.x, block.position.y, block.position.z, color)
                WorldRenderUtil.emitDistanceText(this, camera, center.x, center.y + 1.0, center.z, seconds(remaining, 2), color)
            }
        }
    }

    private fun renderSwiftness(event: WorldRenderEvent) {
        val next = woolMarks.lastOrNull()?.position ?: return
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitBlockBox(this, next.x, next.y, next.z, HudText.GREEN, ColorUtil.withAlpha(HudText.GREEN, 0x80))
        }
    }

    private fun renderStamina(event: WorldRenderEvent, player: LocalPlayer) {
        val holes = holeMarks
        if (holes.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context) {
            for (tracked in holes) {
                val hole = tracked.hole
                val color = if (tracked.isIncoming(player.x, player.z)) HudText.GREEN else ORANGE
                val box = AABB(hole.minX.toDouble(), hole.minY.toDouble(), hole.minZ.toDouble(),
                    hole.maxX + 1.0, hole.maxY + 1.0, hole.maxZ + 1.0)
                WorldRenderUtil.emitBox(this, box, color, ColorUtil.withAlpha(color, 0x4C))
            }
        }
    }

    private fun renderControl(event: WorldRenderEvent, player: LocalPlayer, now: Long) {
        val target = controlTarget?.takeIf { it.isAlive } ?: return
        val aim = control.aim(target.getEyePosition(event.tickDelta), now) ?: return
        val box = AABB.ofSize(aim, 1.0, 1.0, 1.0)
        val eye = player.getEyePosition(event.tickDelta)
        val looking = box.clip(eye, eye.add(player.getViewVector(event.tickDelta).scale(CONTROL_LOOK_RANGE))).isPresent
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitBox(this, box, if (looking) HudText.GREEN else LIGHT_GRAY, lineWidth = 3f)
        }
    }

    private fun renderTenacity(event: WorldRenderEvent) {
        val lines = fireballLines
        if (lines.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context) {
            for (line in lines) {
                addLine(line.from, line.to, HudText.RED, 1f)
                val hit = line.hit ?: continue
                WorldRenderUtil.emitBlockBox(this, hit.x, hit.y, hit.z, HudText.RED, ColorUtil.withAlpha(HudText.RED, 0x80))
            }
        }
    }

    private fun seconds(ms: Long, decimals: Int): String = String.format(Locale.ROOT, "%.${decimals}f", ms / 1000.0)
}
