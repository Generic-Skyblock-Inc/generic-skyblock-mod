package dev.gsm.features.slayers

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.overlay.StorageProfileSelector
import dev.gsm.features.slayers.SlayerBossLogic.Family
import dev.gsm.features.slayers.SlayerQuestLogic.LevelProgress
import dev.gsm.features.slayers.SlayerQuestLogic.ProgressUnit
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.highlightSlot
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.event.player.AttackEntityCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.animal.wolf.Wolf
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.Blaze
import net.minecraft.world.entity.monster.spider.Spider
import net.minecraft.world.entity.monster.zombie.Zombie
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.Locale

@GsmFeature
internal object SlayerQuest : Feature(
    "slayer_tracker", "Slayer Quest", "quest progress, boss times and maddox calls", Category.SLAYERS,
) {
    private const val QUEST_WARNING_COLOR = 0xFFFFFF55.toInt()
    private const val REWARD_COLOR = 0xFF55FF55.toInt()
    private val TELEPORT_ITEMS = setOf("ASPECT_OF_THE_END", "ASPECT_OF_THE_VOID")

    private val alert = toggle("spawn_alert", "Boss Spawn Alert", true)
    private val questWarning = toggle("quest_warning", "Quest Warning")
        .describedAs("warns when you hit slayer mobs without the right quest")
    private val bossSoonAlert = group("Spawn") { toggle("boss_soon_alert", "Boss Spawning Soon Alert", true) }
    private val bossSoonPercent = group("Spawn") { slider("boss_soon_percent", "Alert at Quest Percent", 90.0, 50.0..99.0) }
    private val cocoonAlert = group("Cocoon") { toggle("cocoon_alert", "Cocoon Alert", true) }
    private val killTimes = group("Times") { toggle("kill_time_message", "Kill Time Message", true) }
    private val spawnTimes = group("Times") { toggle("spawn_time_message", "Spawn Time Message") }
    private val maddoxOnFail = group("Maddox") { toggle("call_maddox_on_fail", "Call Maddox on Quest Fail") }
    private val maddoxOnKill = group("Maddox") { toggle("call_maddox_on_kill", "Call Maddox After a Kill") }
    private val rewardHighlight = group("Menus") { toggle("unclaimed_rewards", "Highlight Unclaimed Slayer Rewards") }
    private val display = hud("slayer", "Slayer Quest", HudBounds(x = 8f, y = 8f),
        listOf("Quest: Voidgloom Seraph IV", "left: 1.2k xp, ~4 kills", "Boss: 00:17", "Last kill: 00:31", "pb: 28.4s",
            "lvl 7 in 120,000 xp, ~240 bosses", "Bosses: 6"))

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

    init {
        SlayerFight.follow(this)
        listen<ScoreboardUpdateEvent>(GsmMod.events) { event -> onScoreboard(event.lines) }
        listen<ClientTickEvent>(GsmMod.events) { event ->
            val now = nowMs()
            tracker.expireSidebar(now)
            watchQuestHits(event.client, now)
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            if (GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let { profile = it }
            if (!GsmMod.skyBlock.inSkyBlock) return@listen
            SlayerQuestLogic.levelProgress(event.plain)?.let { levels[it.family] = it }
            SlayerParsers.chat(event.plain)?.let { message ->
                if (message == SlayerParsers.Message.STARTED || message == SlayerParsers.Message.ENDED) resetSpawnProgress()
                trackKills { tracker.chat(message, nowMs()) }
            }
            callMaddox(event.plain)
        }
        listen<TabListUpdateEvent>(GsmMod.events) { event -> profiles.tab(event.lines)?.let { profile = it } }
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events, handler = ::renderRewards)
        GsmMod.events.subscribe<WorldChangeEvent> {
            tracker.clearQuest()
            resetSpawnProgress()
            profiles.worldChanged()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearSession() }
        HudManager.registerLineHud(this, display, preview = ::previewLines, lines = ::hudLines)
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

    override fun onEnable() {
        SlayerFight.followerEnabled()
        if (GsmMod.skyBlock.inSkyBlock) onScoreboard(GsmMod.skyBlock.scoreboardLines)
    }

    override fun onDisable() {
        clearSession()
        SlayerFight.followerDisabled()
    }

    private fun onScoreboard(lines: List<String>) {
        val now = nowMs()
        var spawned = false
        val next = if (GsmMod.skyBlock.inSkyBlock) SlayerParsers.scoreboard(lines) else null
        if (next != null && next.boss != tracker.quest?.boss) resetSpawnProgress()
        trackKills { spawned = tracker.scoreboard(next, now) }
        val quest = tracker.quest ?: return
        lastQuestBoss = quest.boss
        if (spawned && alert.value) {
            ClientFeedback.sendTitle("Slayer boss spawned", quest.boss)
            ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
        }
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

    private fun renderRewards(event: ContainerRenderEvent.BeforeSlots) {
        if (!rewardHighlight.value || !GsmMod.skyBlock.inSkyBlock || !SlayerHelpersLogic.isRewardsMenu(event.screen.title.string)) return
        for (slot in event.screen.chestSlots()) {
            if (slot.item.isEmpty) continue
            if (SlayerHelpersLogic.isUnclaimedReward(SkyBlockItemUtil.metadata(slot.item).lore)) {
                event.highlightSlot(slot, REWARD_COLOR, fillAlpha = 0x58, borderAlpha = 0xA0)
            }
        }
    }

    private fun hudLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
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
                    HudSpan("cocoon hatches in ", HudText.LABEL), HudSpan(SlayerQuestLogic.seconds(cocoon), HudText.WARN),
                )))
                tracker.bossCocooned -> add(HudText.text("Boss cocooned!", HudText.WARN))
                tracker.bossSlain -> add(HudText.text("Boss slain!", HudText.GOOD))
                boss != null -> add(bossTimeLine(formatDuration(now - boss)))
                quest?.progress != null -> add(HudText.text(quest.progress, HudText.VALUE))
            }
            if (boss == null && quest != null) remainingLine(quest.progress)?.let(::add)
            tracker.lastKill?.let { add(HudText.line("last kill", SlayerQuestLogic.seconds(it))) }
            title?.let { personalBest(it) }?.let { add(pbLine(SlayerQuestLogic.seconds(it))) }
            title?.let(::levelLine)?.let(::add)
            if (isNotEmpty() || tracker.kills > 0) add(bossesLine(tracker.kills))
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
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
        add(HudSpan(String.format(Locale.ROOT, "%,d xp", xp), HudText.VALUE))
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

    private fun clearSession() {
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
}
