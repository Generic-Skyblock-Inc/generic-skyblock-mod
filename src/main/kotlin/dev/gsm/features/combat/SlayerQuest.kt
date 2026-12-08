package dev.gsm.features.combat

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.Setting
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.combat.SlayerBossLogic.Family
import dev.gsm.features.combat.SlayerQuestLogic.LevelProgress
import dev.gsm.features.combat.SlayerQuestLogic.ProgressUnit
import dev.gsm.features.inventory.StorageProfileSelector
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.formatInteger
import dev.gsm.util.formatSecondsTenths
import dev.gsm.util.highlightSlot
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.animal.wolf.Wolf
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.Blaze
import net.minecraft.world.entity.monster.spider.Spider
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.io.IOException

internal class SlayerQuest(
    private val wanted: () -> Boolean,
    private val questWarning: Setting<Boolean>,
    private val bossSoonAlert: Setting<Boolean>,
    private val bossSoonPercent: Setting<Double>,
    private val cocoonAlert: Setting<Boolean>,
    private val killTimes: Setting<Boolean>,
    private val spawnTimes: Setting<Boolean>,
    private val maddoxOnFail: Setting<Boolean>,
    private val maddoxOnKill: Setting<Boolean>,
    private val rewardHighlight: Setting<Boolean>,
) {
    private val logger = LoggerFactory.getLogger(SlayerQuest::class.java)
    private val store by lazy { SlayerTimesStore(with(GsmPaths.default) { resolveFile(slayerTimesFile) }) }
    private val tracker = SlayerTracker()
    private val spawnEstimate = SlayerQuestLogic.SpawnEstimate()
    private val spawnSoon = SlayerQuestLogic.SpawnSoonAlert()
    private val personalBests = SlayerQuestLogic.PersonalBests()
    private val profiles = StorageProfileSelector()
    private val levels = mutableMapOf<Family, LevelProgress>()
    private val questWarningCooldown = SlayerHelpersLogic.QuestWarningCooldown()
    private var storedBests: MutableMap<String, Map<String, Long>>? = null
    private var profile: String? = null
    private var activeKey: String? = null
    private var lastQuestBoss: String? = null
    private var lastWeaponUseMs: Long? = null
    private var awaitingQuestSinceMs: Long? = null
    private var tracking = false

    fun sync() {
        val next = wanted()
        if (next == tracking) return
        tracking = next
        if (!next) clearSession() else if (GsmMod.skyBlock.inSkyBlock) scoreboard(GsmMod.skyBlock.scoreboardLines)
    }

    fun tick(client: Minecraft) {
        sync()
        if (!tracking) return
        val now = nowMs()
        tracker.expireSidebar(now)
        watchQuestHits(client, now)
    }

    fun chat(plain: String) {
        if (!tracking) return
        if (GsmMod.skyBlock.onHypixel) profiles.chat(plain)?.let { profile = it }
        if (!GsmMod.skyBlock.inSkyBlock) return
        SlayerQuestLogic.levelProgress(plain)?.let { levels[it.family] = it }
        SlayerParsers.chat(plain)?.let { message ->
            if (message == SlayerParsers.Message.STARTED || message == SlayerParsers.Message.ENDED) resetSpawnProgress()
            trackKills { tracker.chat(message, nowMs()) }
        }
        callMaddox(plain)
    }

    fun tabList(lines: List<String>) {
        if (tracking) profiles.tab(lines)?.let { profile = it }
    }

    fun worldChanged() {
        tracker.clearQuest()
        resetSpawnProgress()
        profiles.worldChanged()
    }

    fun attacked(entity: Entity) {
        if (!tracking) return
        lastWeaponUseMs = nowMs()
        checkQuest(entity)
    }

    fun usedItem(item: ItemStack) {
        if (tracking && isWeaponUse(SkyBlockItemUtil.metadata(item).id)) lastWeaponUseMs = nowMs()
    }

    fun scoreboard(lines: List<String>) {
        if (!tracking) return
        val now = nowMs()
        var spawned = false
        val next = if (GsmMod.skyBlock.inSkyBlock) SlayerParsers.scoreboard(lines) else null
        if (next != null && next.boss != tracker.quest?.boss) resetSpawnProgress()
        trackKills { spawned = tracker.scoreboard(next, now) }
        val quest = tracker.quest ?: return
        lastQuestBoss = quest.boss
        if (spawned && spawnTimes.value) {
            tracker.lastSpawnTime?.let { ClientFeedback.sendClientMessage(SlayerQuestLogic.spawnMessage(quest.boss, it)) }
        }
        val progress = quest.progress?.let(SlayerQuestLogic::progress) ?: return
        spawnEstimate.update(progress)
        if (spawnSoon.update(progress, bossSoonPercent.value / 100.0) && bossSoonAlert.value) {
            ClientFeedback.sendTitle("boss spawning soon", quest.boss, stay = 30)
            ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value())
        }
    }

    private inline fun trackKills(update: () -> Unit) {
        val before = tracker.kills
        update()
        if (tracker.kills > before) onKill()
    }

    private fun onKill() {
        val boss = tracker.quest?.boss ?: lastQuestBoss ?: return
        if (tracker.bossCocooned && cocoonAlert.value) {
            ClientFeedback.sendTitle("boss cocooned", "hatches in 5s", stay = 30)
            ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), pitch = 1.6f)
        }
        val killMs = tracker.lastKill
        val record = killMs?.let { time -> activeBests()?.record(boss, time)?.also { saveBests() } }
        if (!killTimes.value) return
        SlayerQuestLogic.killMessage(boss, killMs, tracker.lastQuestTime, record)?.let(ClientFeedback::sendClientMessage)
    }

    private fun callMaddox(plain: String) {
        if (GsmMod.skyBlock.island == SkyBlockIsland.RIFT) return
        if (maddoxOnFail.value && SlayerHelpersLogic.isQuestFailure(plain)) {
            ClientFeedback.sendClickable("quest failed, click to call maddox", SlayerHelpersLogic.MADDOX_COMMAND)
        }
        if (maddoxOnKill.value && SlayerHelpersLogic.isQuestComplete(plain)) {
            ClientFeedback.sendClickable("quest complete, click to call maddox", SlayerHelpersLogic.MADDOX_COMMAND)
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
        val questFamily = SlayerFight.questFamily
        val questDone = awaitingQuestSinceMs?.let { nowMs() - it >= SlayerHelpersLogic.SLAIN_GRACE_MS } == true
        val warning = SlayerHelpersLogic.questWarning(areaFamily, questFamily, questDone) ?: return
        if (!questWarningCooldown.tryWarn(nowMs())) return
        val (title, subtitle) = SlayerHelpersLogic.warningText(warning, areaFamily, questFamily)
        PopupManager.banner(title, subtitle, accentColor = QUEST_WARNING_COLOR, sound = SoundEvents.NOTE_BLOCK_PLING.value(),
            tag = "slayer_quest_warning")
    }

    private fun watchQuestHits(client: Minecraft, now: Long) {
        awaitingQuestSinceMs = if (SlayerFight.awaitingNextQuest) awaitingQuestSinceMs ?: now else null
        val level = client.level ?: return
        val player = client.player ?: return
        if (!questWarning.value || !GsmMod.skyBlock.inSkyBlock || SlayerHelpersLogic.areaFamily(GsmMod.skyBlock.area) == null) return
        val range = SlayerHelpersLogic.QUEST_WARNING_RANGE
        checkNearbyHits(player, level.getEntitiesOfClass(LivingEntity::class.java, player.boundingBox.inflate(range)) {
            it !== player && it.isAlive && it !is ArmorStand
        }, now)
    }

    private fun checkNearbyHits(player: LocalPlayer, nearby: List<LivingEntity>, now: Long) {
        val used = lastWeaponUseMs ?: return
        if (now - used > SlayerHelpersLogic.WEAPON_USE_WINDOW_MS) return
        val range = SlayerHelpersLogic.QUEST_WARNING_RANGE * SlayerHelpersLogic.QUEST_WARNING_RANGE
        nearby.firstOrNull { it.hurtTime > 0 && it.distanceToSqr(player) <= range && player.hasLineOfSight(it) }?.let(::checkQuest)
    }

    fun renderRewards(event: ContainerRenderEvent.BeforeSlots) {
        if (!tracking || !rewardHighlight.value || !GsmMod.skyBlock.inSkyBlock) return
        if (!SlayerHelpersLogic.isRewardsMenu(event.screen.title.string)) return
        for (slot in event.screen.chestSlots()) {
            if (slot.item.isEmpty) continue
            if (SlayerHelpersLogic.isUnclaimedReward(SkyBlockItemUtil.metadata(slot.item).lore)) {
                event.highlightSlot(slot, REWARD_COLOR, fillAlpha = 0x58, borderAlpha = 0xA0)
            }
        }
    }

    fun hudLines(): List<HudLine> {
        if (!tracking || !GsmMod.skyBlock.inSkyBlock) return emptyList()
        val now = nowMs()
        val quest = tracker.quest
        val boss = tracker.bossStarted
        val title = quest?.boss ?: lastQuestBoss
        return buildList {
            if (quest != null) add(questLine(quest.boss))
            if (tracker.questStarted) add(HudText.text("Slayer quest started", HudText.AQUA))
            val cocoon = SlayerQuestLogic.cocoonRemainingMs(tracker.cocoonedAt, now)
            when {
                cocoon != null -> add(HudLine(listOf(
                    HudSpan("cocoon hatches in ", HudText.LABEL), HudSpan(formatSecondsTenths(cocoon), HudText.WARN),
                )))
                tracker.bossCocooned -> add(HudText.text("Boss cocooned!", HudText.WARN))
                tracker.bossSlain -> add(HudText.text("Boss slain!", HudText.GOOD))
                boss != null -> add(bossTimeLine(formatDuration(now - boss)))
                quest?.progress != null -> add(HudText.text(quest.progress, HudText.VALUE))
            }
            if (boss == null && quest != null) remainingLine(quest.progress)?.let(::add)
            tracker.lastKill?.let { add(HudText.line("last kill", formatSecondsTenths(it))) }
            title?.let { personalBest(it) }?.let { add(pbLine(formatSecondsTenths(it))) }
            title?.let(::levelLine)?.let(::add)
            if (isNotEmpty() || tracker.kills > 0) add(bossesLine(tracker.kills))
        }
    }

    fun previewLines(): List<HudLine> = listOf(
        questLine("Voidgloom Seraph IV"),
        remainingXpLine("1.2k", 4),
        bossTimeLine("00:17"),
        HudText.line("last kill", "31.0s"),
        pbLine("28.4s"),
        nextLevelLine(7, 120_000, 240),
        bossesLine(6),
    )

    private fun questLine(boss: String): HudLine {
        val color = SlayerQuestLogic.tierColor(boss) ?: HudText.VALUE
        return HudText.line("Quest", boss, color)
    }

    private fun bossTimeLine(elapsed: String): HudLine = HudText.line("Boss", elapsed, HudText.BAD)

    private fun pbLine(time: String): HudLine = HudText.line("pb", time, HudText.GOOD)

    private fun bossesLine(kills: Int): HudLine = HudText.line("Bosses", kills.toString(), HudText.COINS)

    private fun remainingLine(progressText: String?): HudLine? {
        val progress = progressText?.let(SlayerQuestLogic::progress) ?: return null
        if (progress.remaining <= 0.0) return null
        val kills = spawnEstimate.killsLeft(progress)
        return when (progress.unit) {
            ProgressUnit.KILLS -> HudText.line("left", "${kills ?: return null} kills")
            ProgressUnit.XP -> remainingXpLine(formatCoins(progress.remaining), kills)
        }
    }

    private fun remainingXpLine(xp: String, kills: Int?): HudLine {
        val line = HudText.line("left", "$xp xp")
        return if (kills == null) line else HudLine(line.spans + HudSpan(", ~$kills kills", HudText.MUTED))
    }

    private fun levelLine(bossTitle: String): HudLine? {
        val family = SlayerBossLogic.nametag(bossTitle)?.mob?.family ?: return null
        val level = levels[family] ?: return null
        val remaining = level.xpToNext
            ?: return HudLine(listOf(HudSpan("lvl ${level.level} ", HudText.AQUA), HudSpan("maxed", HudText.GOOD)))
        val bosses = SlayerQuestLogic.tier(bossTitle)?.let { SlayerQuestLogic.bossesToLevel(remaining, family, it) }
        return nextLevelLine(level.level + 1, remaining, bosses)
    }

    private fun nextLevelLine(level: Int, xp: Long, bosses: Int?): HudLine = HudLine(buildList {
        add(HudSpan("lvl $level", HudText.AQUA))
        add(HudSpan(" in ", HudText.LABEL))
        add(HudSpan("${formatInteger(xp)} xp", HudText.VALUE))
        bosses?.let { add(HudSpan(", ~$it bosses", HudText.MUTED)) }
    })

    private fun personalBest(bossTitle: String): Long? = activeBests()?.best(bossTitle)

    private fun activeBests(): SlayerQuestLogic.PersonalBests? {
        val name = profile ?: return null
        val player = Minecraft.getInstance().player ?: return null
        val key = "${player.uuid}/$name"
        if (key == activeKey) return personalBests
        val stored = loadBests() ?: return null
        activeKey = key
        personalBests.replace(stored[key].orEmpty())
        return personalBests
    }

    private fun loadBests(): MutableMap<String, Map<String, Long>>? {
        storedBests?.let { return it }
        return try {
            store.load().toMutableMap().also { storedBests = it }
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read slayer personal bests", error)
            null
        }
    }

    private fun saveBests() {
        val key = activeKey ?: return
        val stored = storedBests ?: return
        stored[key] = personalBests.all
        try {
            store.save(stored)
        } catch (error: IOException) {
            logger.warn("Could not save slayer personal bests", error)
        }
    }

    fun clearSession() {
        tracker.reset()
        resetSpawnProgress()
        levels.clear()
        profile = null
        activeKey = null
        lastQuestBoss = null
        questWarningCooldown.reset()
        lastWeaponUseMs = null
        awaitingQuestSinceMs = null
    }

    private fun resetSpawnProgress() {
        spawnEstimate.reset()
        spawnSoon.reset()
    }

    private companion object {
        const val QUEST_WARNING_COLOR = 0xFFFFFF55.toInt()
        const val REWARD_COLOR = 0xFF55FF55.toInt()
        val TELEPORT_ITEMS = setOf("ASPECT_OF_THE_END", "ASPECT_OF_THE_VOID")
    }
}
