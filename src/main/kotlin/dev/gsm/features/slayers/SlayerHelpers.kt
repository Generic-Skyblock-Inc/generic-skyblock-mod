package dev.gsm.features.slayers

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.slayers.SlayerBossLogic.Family
import dev.gsm.features.slayers.SlayerHelpersLogic.Shield
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.Blaze
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton
import net.minecraft.world.entity.monster.zombie.ZombifiedPiglin
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.Locale
import kotlin.math.abs

internal object SlayerHelpers : Feature(
    "slayer_helpers", "Slayer Helpers", "small slayer helpers", Category.SLAYERS,
) {
    private const val SCAN_INTERVAL_TICKS = 3
    private const val LAZER_TEXT_COLOR = 0xFF55FFFF.toInt()
    private const val REWARD_COLOR = 0xFF55FF55.toInt()

    private val lazerTimer = group("Voidgloom") { toggle("lazer_timer", "Lazer phase timer", true) }
    private val attunementHighlights = group("Inferno") {
        toggle("attunement_highlights", "Attunement highlights", true).describedAs("colours the boss and demons by dagger attunement")
    }
    private val maddoxOnFail = group("Maddox") { toggle("call_maddox_on_fail", "Call Maddox on quest fail", true) }
    private val rewardHighlight = group("Menus") { toggle("unclaimed_rewards", "Highlight unclaimed slayer rewards", true) }

    private data class LazerTarget(val boss: LivingEntity, val remainingMs: Long)
    private data class RenderTargets(
        val shields: Map<LivingEntity, Shield> = emptyMap(),
        val lazer: LazerTarget? = null,
    )

    private var fight = SlayerBossLogic.Fight()
    private val lazer = SlayerHelpersLogic.LazerTimer()
    private var scanDelay = 0

    @Volatile
    private var renderTargets = RenderTargets()

    init {
        listen<ScoreboardUpdateEvent>(GsmMod.events) { event ->
            fight.scoreboard(if (GsmMod.skyBlock.inSkyBlock) event.lines else emptyList(), nowMs())
        }
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events, handler = ::scan)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events, handler = ::renderRewards)
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.inSkyBlock) fight.scoreboard(GsmMod.skyBlock.scoreboardLines, nowMs())
    }

    override fun onDisable() = reset()

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !GsmMod.skyBlock.inSkyBlock) return
        fight.chat(event.plain, nowMs())
        if (maddoxOnFail.value && SlayerHelpersLogic.isQuestFailure(event.plain) && GsmMod.skyBlock.island != SkyBlockIsland.RIFT) {
            sendMaddoxPrompt()
        }
    }

    private fun sendMaddoxPrompt() {
        val client = Minecraft.getInstance()
        client.execute {
            val message = Component.literal("GSM · ").withStyle(ChatFormatting.GRAY).append(
                Component.literal("Quest failed, click to call Maddox").withStyle {
                    it.withColor(ChatFormatting.AQUA).withClickEvent(ClickEvent.RunCommand(SlayerHelpersLogic.MADDOX_COMMAND))
                },
            )
            client.player?.sendSystemMessage(message)
        }
    }

    private fun scan(event: ClientTickEvent) {
        val now = nowMs()
        fight.expireSidebar(now)
        val level = event.client.level
        val player = event.client.player
        val family = fight.quest?.mob?.family?.takeIf { fight.spawnedAtMs != null }
        if (level == null || player == null || !GsmMod.skyBlock.inSkyBlock || family == null) {
            lazer.reset()
            renderTargets = RenderTargets()
            return
        }
        if (scanDelay > 0) {
            scanDelay--
            renderTargets = renderTargets.copy(lazer = renderTargets.lazer?.let { lazerTarget(it.boss, now) })
            return
        }
        scanDelay = SCAN_INTERVAL_TICKS - 1
        val origin = player.position()
        val range = SlayerBossLogic.SCAN_RANGE
        val nearby = level.getEntitiesOfClass(LivingEntity::class.java, AABB.ofSize(origin, 2 * range, 2 * range, 2 * range)) {
            it !== player && it.isAlive && SlayerBossLogic.withinScanRange(it.distanceToSqr(origin))
        }
        val stands = nearby.filterIsInstance<ArmorStand>().filter { it.hasCustomName() }
        val shields = if (family == Family.INFERNO && attunementHighlights.value) shields(nearby, stands) else emptyMap()
        val lazerTarget = if (family == Family.VOIDGLOOM && lazerTimer.value) {
            val boss = ownedVoidgloom(nearby, stands, player.gameProfile.name)
            lazer.update(boss?.vehicle is ArmorStand, now)
            boss?.let { lazerTarget(it, now) }
        } else {
            lazer.reset()
            null
        }
        renderTargets = RenderTargets(shields, lazerTarget)
    }

    private fun lazerTarget(boss: LivingEntity, now: Long): LazerTarget? =
        lazer.remainingMs(now)?.takeIf { boss.isAlive }?.let { LazerTarget(boss, it) }

    private fun shields(entities: List<LivingEntity>, stands: List<ArmorStand>): Map<LivingEntity, Shield> {
        val tagged = stands.mapNotNull { stand -> stand.customName?.string?.let(SlayerHelpersLogic::shield)?.let { stand to it } }
        if (tagged.isEmpty()) return emptyMap()
        return entities.asSequence()
            .filter { it is Blaze || it is WitherSkeleton || it is ZombifiedPiglin }
            .mapNotNull { mob ->
                val box = mob.boundingBox.inflate(SlayerHelpersLogic.ATTUNEMENT_TAG_RANGE)
                tagged.asSequence()
                    .filter { (stand, _) -> box.contains(stand.position()) }
                    .minByOrNull { (stand, _) -> stand.distanceToSqr(mob) }
                    ?.let { (_, shield) -> mob to shield }
            }
            .toMap()
    }

    private fun ownedVoidgloom(entities: List<LivingEntity>, stands: List<ArmorStand>, playerName: String): LivingEntity? {
        val owners = stands.filter { stand ->
            stand.customName?.string?.let(SlayerBossLogic::owner)?.equals(playerName, ignoreCase = true) == true
        }
        if (owners.isEmpty()) return null
        val tag = stands.filter { stand ->
            val mob = stand.customName?.string?.let(SlayerBossLogic::nametag)?.mob
            mob != null && mob.family == Family.VOIDGLOOM && !mob.miniboss && owners.any { owner ->
                owner.position().subtract(stand.position()).horizontalDistanceSqr() <= 0.36 && abs(owner.y - stand.y) <= 2.0
            }
        }.minByOrNull { it.distanceToSqr(owners.first()) } ?: return null
        return endermanUnder(tag, entities)
    }

    private fun endermanUnder(tag: ArmorStand, entities: List<LivingEntity>): LivingEntity? =
        entities.asSequence().filter { it.type === EntityTypes.ENDERMAN }.mapNotNull { mob ->
            val horizontal = tag.position().subtract(mob.position()).horizontalDistanceSqr()
            val vertical = tag.y - mob.boundingBox.maxY
            if (horizontal > 0.81 || vertical !in -3.0..1.5) null else mob to horizontal + vertical * vertical * 0.25
        }.minByOrNull { it.second }?.first

    private fun render(event: WorldRenderEvent) {
        val targets = renderTargets
        if (targets.shields.isEmpty() && targets.lazer == null) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context, throughWalls = true) {
            for ((entity, shield) in targets.shields) {
                if (!entity.isAlive) continue
                WorldRenderUtil.emitBox(this, entity.interpolatedBox(event.tickDelta, inflate = 0.08), shield.color,
                    ColorUtil.withAlpha(shield.color, 0x30))
            }
            targets.lazer?.let { (boss, remaining) ->
                val position: Vec3 = boss.getPosition(event.tickDelta).add(0.0, boss.bbHeight + 1.5, 0.0)
                WorldRenderUtil.emitDistanceText(this, camera, position.x, position.y, position.z,
                    String.format(Locale.ROOT, "Lazer %.1fs", remaining / 1_000.0), LAZER_TEXT_COLOR, baseScale = 0.06f, minScale = 0.6f)
            }
        }
    }

    private fun renderRewards(event: ContainerRenderEvent.BeforeSlots) {
        if (!rewardHighlight.value || !GsmMod.skyBlock.inSkyBlock || !SlayerHelpersLogic.isRewardsMenu(event.screen.title.string)) return
        for (slot in event.screen.chestSlots()) {
            if (slot.item.isEmpty) continue
            if (SlayerHelpersLogic.isUnclaimedReward(SkyBlockItemUtil.metadata(slot.item).lore)) {
                event.highlightSlot(slot, REWARD_COLOR, fillAlpha = 0x58, borderAlpha = 0xA0)
            }
        }
    }

    private fun clearWorld() {
        fight.clearQuest()
        lazer.reset()
        scanDelay = 0
        renderTargets = RenderTargets()
    }

    private fun reset() {
        fight = SlayerBossLogic.Fight()
        clearWorld()
    }
}
