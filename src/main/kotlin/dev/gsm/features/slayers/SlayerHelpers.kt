package dev.gsm.features.slayers

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.EntityRenderCheck
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.ParticleSpawnCheck
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.slayers.SlayerBossLogic.Family
import dev.gsm.features.slayers.SlayerHelpersLogic.Shield
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.event.player.AttackEntityCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.ClickEvent
import net.minecraft.client.player.LocalPlayer
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.animal.wolf.Wolf
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.Blaze
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton
import net.minecraft.world.entity.monster.spider.Spider
import net.minecraft.world.entity.monster.zombie.Zombie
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
    private val hideAttunementSpam = group("Inferno") { toggle("hide_attunement_spam", "hide attunement and hellion chat") }
    private val maddoxOnFail = group("Maddox") { toggle("call_maddox_on_fail", "Call Maddox on quest fail", true) }
    private val maddoxOnKill = group("Maddox") { toggle("call_maddox_on_kill", "call maddox after a kill") }
    private val hideMinibossSpawnChat = group("Chat") { toggle("hide_miniboss_spawn_chat", "hide miniboss spawn messages") }
    private val hideSvenPups = group("Sven") { toggle("hide_sven_pup_names", "hide sven pup nametags") }
    private val hideBossParticles = group("Boss") { toggle("hide_boss_particles", "hide particles during your boss") }
    private val questWarning = group("Quest") {
        toggle("quest_warning", "quest warning", true).describedAs("warns when you hit slayer mobs without the right quest")
    }
    private val rewardHighlight = group("Menus") { toggle("unclaimed_rewards", "Highlight unclaimed slayer rewards", true) }
    private val mutedSounds = mapOf(
        Family.SVEN to group("Sounds") { toggle("mute_wolf_sounds", "mute wolf sounds") },
        Family.TARANTULA to group("Sounds") { toggle("mute_spider_sounds", "mute spider sounds") },
        Family.INFERNO to group("Sounds") { toggle("mute_blaze_sounds", "mute blaze sounds") },
        Family.VOIDGLOOM to group("Sounds") { toggle("mute_enderman_sounds", "mute enderman sounds") },
    )

    private data class LazerTarget(val boss: LivingEntity, val remainingMs: Long)
    private data class RenderTargets(
        val shields: Map<LivingEntity, Shield> = emptyMap(),
        val lazer: LazerTarget? = null,
    )

    private var fight = SlayerBossLogic.Fight()
    private val lazer = SlayerHelpersLogic.LazerTimer()
    private val questWarningCooldown = SlayerHelpersLogic.QuestWarningCooldown()
    private var scanDelay = 0
    private var lastWeaponUseMs: Long? = null
    private var awaitingQuestSinceMs: Long? = null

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
        listen<SoundPlayCheck>(GsmMod.events, handler = ::muteSound)
        listen<ParticleSpawnCheck>(GsmMod.events) { check ->
            if (hideBossParticles.value && GsmMod.skyBlock.inSkyBlock && fight.spawnedAtMs != null) check.cancel()
        }
        listen<ChatReceiveCheck>(GsmMod.events, handler = ::hideChat)
        listen<EntityRenderCheck>(GsmMod.events, handler = ::hidePupName)
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
        AttackEntityCallback.EVENT.register { player, _, _, entity, _ ->
            if (player is LocalPlayer && enabled) {
                lastWeaponUseMs = nowMs()
                checkQuest(entity)
            }
            InteractionResult.PASS
        }
        UseItemCallback.EVENT.register { player, _, hand ->
            if (player is LocalPlayer && enabled && isWeaponUse(player.getItemInHand(hand).let { SkyBlockItemUtil.metadata(it).id })) {
                lastWeaponUseMs = nowMs()
            }
            InteractionResult.PASS
        }
    }

    private fun isWeaponUse(id: String?): Boolean = id != null && id !in TELEPORT_ITEMS

    private fun mobFamily(entity: Entity): Family? = when {
        entity is Zombie -> Family.REVENANT
        entity is Spider -> Family.TARANTULA
        entity is Wolf -> Family.SVEN
        entity.type === EntityTypes.ENDERMAN -> Family.VOIDGLOOM
        entity is Blaze -> Family.INFERNO
        else -> null
    }

    private fun checkQuest(entity: Entity) {
        if (!questWarning.value || !GsmMod.skyBlock.inSkyBlock) return
        val areaFamily = SlayerHelpersLogic.areaFamily(GsmMod.skyBlock.area) ?: return
        if (mobFamily(entity) != areaFamily) return
        val questFamily = fight.quest?.mob?.family
        val questDone = awaitingQuestSinceMs?.let { nowMs() - it >= SlayerHelpersLogic.SLAIN_GRACE_MS } == true
        val warning = SlayerHelpersLogic.questWarning(areaFamily, questFamily, questDone) ?: return
        if (!questWarningCooldown.tryWarn(nowMs())) return
        val (title, subtitle) = SlayerHelpersLogic.warningText(warning, areaFamily, questFamily)
        PopupManager.banner(title, subtitle, accentColor = QUEST_WARNING_COLOR, sound = SoundEvents.NOTE_BLOCK_PLING.value(),
            tag = "slayer_quest_warning")
    }

    private fun checkNearbyHits(player: LocalPlayer, nearby: List<LivingEntity>, now: Long) {
        val used = lastWeaponUseMs ?: return
        if (now - used > SlayerHelpersLogic.WEAPON_USE_WINDOW_MS) return
        val range = SlayerHelpersLogic.QUEST_WARNING_RANGE * SlayerHelpersLogic.QUEST_WARNING_RANGE
        nearby.firstOrNull { it.hurtTime > 0 && it.distanceToSqr(player) <= range && player.hasLineOfSight(it) }?.let(::checkQuest)
    }

    private fun trackQuestState(now: Long) {
        awaitingQuestSinceMs = if (fight.awaitingNextQuest) awaitingQuestSinceMs ?: now else null
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.inSkyBlock) fight.scoreboard(GsmMod.skyBlock.scoreboardLines, nowMs())
    }

    override fun onDisable() = reset()

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !GsmMod.skyBlock.inSkyBlock) return
        fight.chat(event.plain, nowMs())
        if (maddoxOnFail.value && SlayerHelpersLogic.isQuestFailure(event.plain) && GsmMod.skyBlock.island != SkyBlockIsland.RIFT) {
            sendMaddoxPrompt("quest failed, click to call maddox")
        }
        if (maddoxOnKill.value && SlayerHelpersLogic.isQuestComplete(event.plain) && GsmMod.skyBlock.island != SkyBlockIsland.RIFT) {
            sendMaddoxPrompt("quest complete, click to call maddox")
        }
    }

    private fun hideChat(check: ChatReceiveCheck) {
        if (check.message.actionbar || !GsmMod.skyBlock.inSkyBlock) return
        val hidden = when (SlayerHelpersLogic.chatSpam(check.message.plain)) {
            SlayerHelpersLogic.ChatSpam.ATTUNEMENT -> hideAttunementSpam.value
            SlayerHelpersLogic.ChatSpam.MINIBOSS_SPAWN -> hideMinibossSpawnChat.value
            null -> false
        }
        if (hidden) check.hide()
    }

    private fun hidePupName(check: EntityRenderCheck) {
        if (!hideSvenPups.value || !GsmMod.skyBlock.inSkyBlock) return
        val stand = check.entity as? ArmorStand ?: return
        val name = stand.customName ?: return
        if (SlayerHelpersLogic.isSvenPupName(name.string)) check.hide()
    }

    private fun muteSound(check: SoundPlayCheck) {
        if (!GsmMod.skyBlock.inSkyBlock) return
        val family = SlayerHelpersLogic.soundFamily(check.sound.identifier.path) ?: return
        if (mutedSounds[family]?.value != true) return
        if (SlayerHelpersLogic.mutesOn(family, GsmMod.skyBlock.island, fight.quest?.mob?.family)) check.cancel()
    }

    private fun sendMaddoxPrompt(text: String) {
        val client = Minecraft.getInstance()
        client.execute {
            val message = Component.literal("GSM · ").withStyle(ChatFormatting.GRAY).append(
                Component.literal(text).withStyle {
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
        trackQuestState(now)
        if (questWarning.value && level != null && player != null && GsmMod.skyBlock.inSkyBlock &&
            SlayerHelpersLogic.areaFamily(GsmMod.skyBlock.area) != null
        ) {
            val range = SlayerHelpersLogic.QUEST_WARNING_RANGE
            checkNearbyHits(player, level.getEntitiesOfClass(LivingEntity::class.java, player.boundingBox.inflate(range)) {
                it !== player && it.isAlive && it !is ArmorStand
            }, now)
        }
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
        WorldRenderUtil.drawGizmos(event.context) {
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
        questWarningCooldown.reset()
        lastWeaponUseMs = null
        awaitingQuestSinceMs = null
        clearWorld()
    }

    private val TELEPORT_ITEMS = setOf("ASPECT_OF_THE_END", "ASPECT_OF_THE_VOID")
    private const val QUEST_WARNING_COLOR = 0xFFFFFF55.toInt()
}
