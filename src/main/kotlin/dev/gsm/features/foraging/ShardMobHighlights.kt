package dev.gsm.features.foraging

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.foraging.HuntingLogic.ParticleShape
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ambient.Bat
import net.minecraft.world.entity.animal.axolotl.Axolotl
import net.minecraft.world.entity.animal.frog.Tadpole
import net.minecraft.world.entity.animal.parrot.Parrot
import net.minecraft.world.entity.animal.turtle.Turtle
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.Shulker
import net.minecraft.world.item.DyeColor
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory

@GsmFeature
internal object ShardMobHighlights : Feature(
    "shard_mob_highlights", "Shard Mob Highlights", "boxes around shard mobs", Category.FORAGING,
    ForagingLogic.skyBlockIslands + SkyBlockIsland.CRIMSON_ISLE, defaultEnabled = true,
) {
    enum class ShardMob(val label: String, val color: Int) {
        HIDEONLEAF("Hideonleaf", 0xFFFED83D.toInt()),
        SHELLWISE("Shellwise", 0xFFF9801D.toInt()),
        CORALOT("Coralot", 0xFF3C44AA.toInt()),
        INVISIBUG("Invisibug", 0xFFFF5555.toInt()),
        BIRRIES("Birries", 0xFF55FF55.toInt()),
        HIDEONSUN("Hideonsun", 0xFF169C9C.toInt()),
        BLUE_JAY("Blue Jay", 0xFF5E7C16.toInt()),
        CINDERBAT("Cinderbat", 0xFF00FF00.toInt()),
    }

    private val shown = multiSelect(
        "mobs", "Mobs", ShardMob.entries.map(ShardMob::label), ShardMob.entries.mapTo(mutableSetOf(), ShardMob::label),
    )

    @Volatile
    private var mobs: Map<LivingEntity, ShardMob> = emptyMap()

    @Volatile
    private var invisibugs: List<Vec3> = emptyList()
    private val invisibugIds = mutableSetOf<Int>()
    private val particleTap = ParticlePacketTap(LoggerFactory.getLogger("GSM Shard Mob Highlights"), "invisibug")
    private var ticks = 0

    private val sunShulkers = setOf(DyeColor.YELLOW, DyeColor.ORANGE, DyeColor.BROWN)

    init {
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = { enabled }) { tick(it.client) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        stopInvisibugs()
        mobs = emptyMap()
        ticks = 0
    }

    private fun tick(client: Minecraft) {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island !in islands) {
            clear()
            return
        }
        if (ticks++ % SCAN_INTERVAL != 0) return
        val level = client.level
        val player = client.player
        if (level == null || player == null) {
            clear()
            return
        }
        val island = ForagingLogic.island(GsmMod.skyBlock.island)
        val onCrimsonIsle = GsmMod.skyBlock.island == SkyBlockIsland.CRIMSON_ISLE
        mobs = if (island == null && !(onCrimsonIsle && shows(ShardMob.CINDERBAT))) emptyMap() else {
            level.getEntitiesOfClass(LivingEntity::class.java, player.boundingBox.inflate(MOB_RANGE)) { it.isAlive }
                .mapNotNull { entity -> classify(entity, island)?.takeIf { visible(it, entity, player) }?.let { entity to it } }
                .toMap()
        }
        if (shows(ShardMob.INVISIBUG) && island == ForagingIsland.GALATEA) {
            startInvisibugTap(client, level)
            invisibugs = visibleInvisibugs(level, player)
        } else {
            stopInvisibugs()
        }
    }

    private fun startInvisibugTap(client: Minecraft, level: ClientLevel) {
        particleTap.attach(client) { packet, isCurrent ->
            if (packet.particle.type != ParticleTypes.CRIT) return@attach
            val shape = ParticleShape(packet.count, Triple(packet.xDist, packet.yDist, packet.zDist), packet.alwaysShow())
            if (!HuntingLogic.isInvisibugParticle(shape)) return@attach
            val position = Vec3(packet.x, packet.y, packet.z)
            client.execute {
                if (client.level === level && isCurrent()) markInvisibug(level, position)
            }
        }
    }

    private fun markInvisibug(level: ClientLevel, position: Vec3) {
        val marker = level.getEntitiesOfClass(ArmorStand::class.java, AABB.ofSize(position, 1.0, 2.0, 1.0)).singleOrNull() ?: return
        if (marker.isMarker && marker.customName == null && marker.mainHandItem.isEmpty) invisibugIds.add(marker.id)
    }

    private fun visibleInvisibugs(level: ClientLevel, player: LocalPlayer): List<Vec3> = buildList {
        val iterator = invisibugIds.iterator()
        while (iterator.hasNext()) {
            val marker = level.getEntity(iterator.next())
            if (marker == null || marker.isRemoved) {
                iterator.remove()
                continue
            }
            if (marker.distanceToSqr(player) <= INVISIBUG_RANGE * INVISIBUG_RANGE && player.hasLineOfSight(marker)) add(marker.position())
        }
    }

    private fun stopInvisibugs() {
        particleTap.detach()
        invisibugIds.clear()
        invisibugs = emptyList()
    }

    private fun classify(entity: LivingEntity, island: ForagingIsland?): ShardMob? = when (island) {
        null -> ShardMob.CINDERBAT.takeIf { entity is Bat && HuntingLogic.isCinderbat(entity.health, entity.maxHealth) }
        ForagingIsland.GALATEA -> when {
            entity is Shulker && entity.color == DyeColor.GREEN -> ShardMob.HIDEONLEAF
            entity is Turtle -> ShardMob.SHELLWISE
            entity is Axolotl -> ShardMob.CORALOT
            entity is Tadpole -> ShardMob.BIRRIES
            else -> null
        }
        ForagingIsland.TORRHUS_CANYON -> when {
            entity is Shulker && entity.color in sunShulkers -> ShardMob.HIDEONSUN
            entity is Parrot && entity.variant == Parrot.Variant.BLUE -> ShardMob.BLUE_JAY
            else -> null
        }
    }?.takeIf(::shows)

    private fun shows(mob: ShardMob): Boolean = mob.label in shown.value

    private fun visible(mob: ShardMob, entity: LivingEntity, player: LocalPlayer): Boolean = when (mob) {
        ShardMob.BIRRIES -> entity.distanceToSqr(player) <= BIRRIES_RANGE * BIRRIES_RANGE && player.hasLineOfSight(entity)
        ShardMob.CINDERBAT -> player.hasLineOfSight(entity)
        else -> true
    }

    private fun render(event: WorldRenderEvent) {
        val targets = mobs
        val bugs = invisibugs
        if (targets.isEmpty() && bugs.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context) {
            for ((entity, mob) in targets) {
                if (!entity.isAlive) continue
                val color = mob.color
                WorldRenderUtil.emitBox(this, entity.interpolatedBox(event.tickDelta, inflate = 0.05), color, ColorUtil.withAlpha(color, 0x30))
            }
            val bugColor = ShardMob.INVISIBUG.color
            for (bug in bugs) {
                val box = AABB.ofSize(bug.add(0.0, INVISIBUG_LIFT, 0.0), INVISIBUG_SIZE, INVISIBUG_SIZE, INVISIBUG_SIZE)
                WorldRenderUtil.emitBox(this, box, bugColor, ColorUtil.withAlpha(bugColor, 0x50))
            }
        }
    }

    private const val SCAN_INTERVAL = 4
    private const val MOB_RANGE = 48.0
    private const val INVISIBUG_RANGE = 32.0
    private const val BIRRIES_RANGE = 16.0
    private const val INVISIBUG_SIZE = 0.6
    private const val INVISIBUG_LIFT = 0.2
}
