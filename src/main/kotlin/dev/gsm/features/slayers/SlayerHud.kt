package dev.gsm.features.slayers

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.overlay.StorageProfileSelector
import dev.gsm.features.slayers.SlayerBossLogic.Family
import dev.gsm.features.slayers.SlayerQuestLogic.LevelProgress
import dev.gsm.features.slayers.SlayerQuestLogic.ProgressUnit
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.Locale

@GsmFeature
internal object SlayerHud : Feature(
    "slayer_tracker", "Slayer Tracker", "quest progress and boss times", Category.SLAYERS,
) {
    private val alert = toggle("spawn_alert", "Boss spawn alert", true)
    private val bossSoonAlert = group("Spawn") { toggle("boss_soon_alert", "boss spawning soon alert", true) }
    private val bossSoonPercent = group("Spawn") { slider("boss_soon_percent", "alert at quest percent", 90.0, 50.0..99.0) }
    private val cocoonAlert = group("Cocoon") { toggle("cocoon_alert", "cocoon alert", true) }
    private val killTimes = group("Times") { toggle("kill_time_message", "kill time message", true) }
    private val spawnTimes = group("Times") { toggle("spawn_time_message", "spawn time message") }
    private val display = hud("slayer", "Slayer quest", HudBounds(x = 8f, y = 8f),
        listOf("Quest: Voidgloom Seraph IV", "left: 1.2k xp, ~4 kills", "Boss: 00:17", "Last kill: 00:31", "pb: 28.4s",
            "lvl 7 in 120,000 xp, ~240 bosses", "Bosses: 6"))

    private val logger = LoggerFactory.getLogger(SlayerHud::class.java)
    private val store by lazy { SlayerTimesStore(with(GsmPaths.default) { resolveFile(slayerTimesFile) }) }
    private val tracker = SlayerTracker()
    private val spawnEstimate = SlayerQuestLogic.SpawnEstimate()
    private val spawnSoon = SlayerQuestLogic.SpawnSoonAlert()
    private val personalBests = SlayerQuestLogic.PersonalBests()
    private val profiles = StorageProfileSelector()
    private val levels = mutableMapOf<Family, LevelProgress>()
    private var storedBests: MutableMap<String, Map<String, Long>>? = null
    private var profile: String? = null
    private var activeKey: String? = null
    private var lastQuestBoss: String? = null

    init {
        listen<ScoreboardUpdateEvent>(GsmMod.events) { event -> onScoreboard(event.lines) }
        listen<ClientTickEvent>(GsmMod.events) { tracker.expireSidebar(nowMs()) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            if (GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let { profile = it }
            if (!GsmMod.skyBlock.inSkyBlock) return@listen
            SlayerQuestLogic.levelProgress(event.plain)?.let { levels[it.family] = it }
            SlayerParsers.chat(event.plain)?.let { message ->
                if (message == SlayerParsers.Message.STARTED || message == SlayerParsers.Message.ENDED) resetSpawnProgress()
                trackKills { tracker.chat(message, nowMs()) }
            }
        }
        listen<TabListUpdateEvent>(GsmMod.events) { event -> profiles.tab(event.lines)?.let { profile = it } }
        GsmMod.events.subscribe<WorldChangeEvent> {
            tracker.clearQuest()
            resetSpawnProgress()
            profiles.worldChanged()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearSession() }
        HudManager.registerTextHud(this, display) { hudLines() }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.inSkyBlock) onScoreboard(GsmMod.skyBlock.scoreboardLines)
    }

    override fun onDisable() = clearSession()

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

    private fun hudLines(): List<String> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val now = nowMs()
        val quest = tracker.quest
        val boss = tracker.bossStarted
        val title = quest?.boss ?: lastQuestBoss
        return buildList {
            if (quest != null) add("Quest: ${quest.boss}")
            if (tracker.questStarted) add("Slayer quest started")
            val cocoon = SlayerQuestLogic.cocoonRemainingMs(tracker.cocoonedAt, now)
            when {
                cocoon != null -> add("cocoon hatches in ${SlayerQuestLogic.seconds(cocoon)}")
                tracker.bossCocooned -> add("Boss cocooned!")
                tracker.bossSlain -> add("Boss slain!")
                boss != null -> add("Boss: ${formatDuration(now - boss)}")
                quest?.progress != null -> add(quest.progress)
            }
            if (boss == null && quest != null) remainingLine(quest.progress)?.let(::add)
            tracker.lastKill?.let { add("last kill: ${SlayerQuestLogic.seconds(it)}") }
            title?.let { personalBest(it) }?.let { add("pb: ${SlayerQuestLogic.seconds(it)}") }
            title?.let(::levelLine)?.let(::add)
            if (isNotEmpty() || tracker.kills > 0) add("Bosses: ${tracker.kills}")
        }
    }

    private fun remainingLine(progressText: String?): String? {
        val progress = progressText?.let(SlayerQuestLogic::progress) ?: return null
        if (progress.remaining <= 0.0) return null
        val kills = spawnEstimate.killsLeft(progress)
        return when (progress.unit) {
            ProgressUnit.KILLS -> "left: ${kills ?: return null} kills"
            ProgressUnit.XP -> "left: ${formatCoins(progress.remaining)} xp" + (kills?.let { ", ~$it kills" }.orEmpty())
        }
    }

    private fun levelLine(bossTitle: String): String? {
        val family = SlayerBossLogic.nametag(bossTitle)?.mob?.family ?: return null
        val level = levels[family] ?: return null
        val remaining = level.xpToNext ?: return "lvl ${level.level} maxed"
        val bosses = SlayerQuestLogic.tier(bossTitle)?.let { SlayerQuestLogic.bossesToLevel(remaining, family, it) }
        val next = String.format(Locale.ROOT, "lvl %d in %,d xp", level.level + 1, remaining)
        return next + (bosses?.let { ", ~$it bosses" }.orEmpty())
    }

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
    }

    private fun resetSpawnProgress() {
        spawnEstimate.reset()
        spawnSoon.reset()
    }
}
