package dev.gsm.features.slayers

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.sounds.SoundEvents

internal object SlayerHud : Feature(
    "slayer_tracker", "Slayer Tracker", "quest progress and boss times", Category.SLAYERS,
) {
    private val alert = toggle("spawn_alert", "Boss spawn alert", true)
    private val display = hud("slayer", "Slayer quest", HudBounds(x = 8f, y = 212f, anchor = HudAnchor.TOP_LEFT),
        listOf("Quest: Voidgloom Seraph IV", "Boss: 00:17", "Last kill: 00:31", "Bosses: 6"))
    private val tracker = SlayerTracker()

    init {
        listen<ScoreboardUpdateEvent>(GsmMod.events) { event ->
            if (tracker.scoreboard(SlayerParsers.scoreboard(event.lines), nowMs()) && alert.value) {
                ClientFeedback.sendTitle("Slayer boss spawned", tracker.quest?.boss.orEmpty())
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            }
        }
        listen<ClientTickEvent>(GsmMod.events) { tracker.expireSidebar(nowMs()) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) SlayerParsers.chat(event.plain)?.let { tracker.chat(it, nowMs()) }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { tracker.clearQuest() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { tracker.reset() }
        HudManager.registerTextHud(this, display) {
            if (!GsmMod.skyBlock.inSkyBlock) return@registerTextHud emptyList()
            val quest = tracker.quest
            val boss = tracker.bossStarted
            buildList {
                if (quest != null) add("Quest: ${quest.boss}")
                if (tracker.questStarted) add("Slayer quest started")
                when {
                    tracker.bossCocooned -> add("Boss cocooned!")
                    tracker.bossSlain -> add("Boss slain!")
                    boss != null -> add("Boss: ${formatDuration(nowMs() - boss)}")
                    quest?.progress != null -> add(quest.progress)
                }
                tracker.lastKill?.let { add("Last kill: ${formatDuration(it)}") }
                if (isNotEmpty() || tracker.kills > 0) add("Bosses: ${tracker.kills}")
            }
        }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.inSkyBlock) tracker.scoreboard(SlayerParsers.scoreboard(GsmMod.skyBlock.scoreboardLines), nowMs())
    }

    override fun onDisable() = tracker.reset()
}
