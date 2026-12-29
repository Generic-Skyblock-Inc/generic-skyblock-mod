package dev.gsm.features.combat

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudManager
import net.fabricmc.fabric.api.event.player.AttackEntityCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.InteractionResult

@GsmFeature
internal object Slayer : Feature(
    "slayer", "Slayer", "boss hud, alerts, quest tracker and boss helpers", Category.COMBAT, defaultEnabled = true,
) {
    enum class Alert(val label: String) { SPAWN_AND_KILL("Spawn and Kill"), MINIBOSS("Miniboss") }
    enum class Highlight(val label: String) { BOSS("Boss"), MINIBOSSES("Minibosses"), BIG_BOYS("Big Boys") }
    enum class QuestAlert(val label: String) {
        QUEST_WARNING("Quest Warning"), BOSS_SOON("Boss Soon"), COCOON("Cocoon"), UNCLAIMED_REWARDS("Unclaimed Rewards"),
    }
    enum class QuestMessage(val label: String) {
        KILL_TIME("Kill Time"), SPAWN_TIME("Spawn Time"), MADDOX_ON_FAIL("Maddox on Fail"),
        MADDOX_AFTER_KILL("Maddox After Kill"),
    }
    enum class Helper(val label: String) {
        TARANTULA("Tarantula"), VOIDGLOOM("Voidgloom"), INFERNO("Inferno"), RIFTSTALKER("Riftstalker"),
    }
    enum class TarantulaHelper(val label: String) { EGG_SAC_HITS("Egg Sac Hits"), HATCHLING_ALERT("Hatchling Alert") }
    enum class VoidgloomHelper(val label: String) { BEACONS("Beacons and Nukekubi"), LAZER_TIMER("Lazer Timer") }
    enum class InfernoHelper(val label: String) {
        ATTUNEMENTS("Attunements and Pillars"), FIRE_PITS("Fire Pits"), DEMON_HUD("Demon HUD"), DAGGER_HINT("Dagger Hint"),
        ATTUNEMENT_HIGHLIGHTS("Attunement Highlights"),
    }
    enum class RiftstalkerHelper(val label: String) { HOLY_ICE("Holy Ice"), KILLER_SPRINGS("Killer Springs") }

    private const val BOSS = "Boss"
    private const val QUEST = "Quest"
    private const val HELPERS = "Helpers"
    private const val COLORS = "Colors"
    private const val MINIBOSS_COLOR = 0xFFFF933E.toInt()
    private const val BIG_BOY_COLOR = 0xFFFF3E7F.toInt()

    private val showBossHud = group(BOSS) { toggle("show_boss_hud", "Boss HUD", true) }
    private val bossHud = group(BOSS) {
        hud("boss_hud", "Slayer Boss", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT),
            listOf("Boss: Voidgloom Seraph IV", "Hits shield: 30", "Elapsed: 00:17", "Attunement: Auric, Firedust ✔",
                "Last kill: 14.2s", "Enderman Slayer 7: 280,000/400K XP", "Bosses to level 8: 240",
                "RNG Meter: 12,500/666.7K (1.9%)", "Judgement Core: 1,191 bosses"), toggle = showBossHud)
    }
    private val alerts = group(BOSS) {
        multiSelect("alerts", "Alerts", Alert.entries.map(Alert::label), Alert.entries.mapTo(mutableSetOf(), Alert::label))
    }
    private val highlights = group(BOSS) {
        multiSelect("highlights", "Highlights", Highlight.entries.map(Highlight::label),
            Highlight.entries.mapTo(mutableSetOf(), Highlight::label))
    }
    private val questMinibossesOnly = group(BOSS) {
        toggle("quest_minibosses_only", "Only Minibosses of Your Quest") {
            Alert.MINIBOSS.label in alerts.value ||
                Highlight.MINIBOSSES.label in highlights.value || Highlight.BIG_BOYS.label in highlights.value
        }
    }

    private val questTracker = group(QUEST) {
        toggle("quest_tracker", "Quest Tracker").describedAs("quest progress, boss times and maddox calls")
    }
    private val questHud = group(QUEST) {
        hud("slayer", "Slayer Quest", HudBounds(x = 8f, y = 8f),
            listOf("Quest: Voidgloom Seraph IV", "Left: 1.2k XP, ~4 kills", "Boss: 00:17", "Last kill: 00:31", "PB: 28.4s",
                "Bosses: 6"), toggle = questTracker)
    }
    private val questAlerts = group(QUEST) {
        multiSelect("quest_alerts", "Quest Alerts", QuestAlert.entries.map(QuestAlert::label),
            setOf(QuestAlert.BOSS_SOON.label, QuestAlert.COCOON.label), questTracker::value)
    }
    private val bossSoonPercent = group(QUEST) {
        slider("boss_soon_percent", "Boss Soon at Quest Percent", 90.0, 50.0..99.0) {
            questTracker.value && QuestAlert.BOSS_SOON.label in questAlerts.value
        }
    }
    private val questMessages = group(QUEST) {
        multiSelect("chat_messages", "Chat Messages", QuestMessage.entries.map(QuestMessage::label),
            setOf(QuestMessage.KILL_TIME.label), questTracker::value)
    }

    private val helpers = group(HELPERS) {
        multiSelect("helpers", "Boss Helpers", Helper.entries.map(Helper::label),
            Helper.entries.mapTo(mutableSetOf(), Helper::label))
    }
    private val tarantulaHelpers = group(HELPERS) {
        multiSelect("tarantula", "Tarantula", TarantulaHelper.entries.map(TarantulaHelper::label),
            TarantulaHelper.entries.mapTo(mutableSetOf(), TarantulaHelper::label)) { Helper.TARANTULA.label in helpers.value }
    }
    private val voidgloomHelpers = group(HELPERS) {
        multiSelect("voidgloom", "Voidgloom", VoidgloomHelper.entries.map(VoidgloomHelper::label),
            setOf(VoidgloomHelper.BEACONS.label)) { Helper.VOIDGLOOM.label in helpers.value }
    }
    private val infernoHelpers = group(HELPERS) {
        multiSelect("inferno", "Inferno", InfernoHelper.entries.map(InfernoHelper::label),
            (InfernoHelper.entries - InfernoHelper.ATTUNEMENT_HIGHLIGHTS).mapTo(mutableSetOf(), InfernoHelper::label)) {
            Helper.INFERNO.label in helpers.value
        }
    }
    private val riftstalkerHelpers = group(HELPERS) {
        multiSelect("riftstalker", "Riftstalker", RiftstalkerHelper.entries.map(RiftstalkerHelper::label),
            RiftstalkerHelper.entries.mapTo(mutableSetOf(), RiftstalkerHelper::label)) {
            Helper.RIFTSTALKER.label in helpers.value
        }.describedAs("steak, twinclaws, mania and ichor alerts always show")
    }
    private val holyIceDelay = group(HELPERS) {
        slider("holy_ice_delay", "Holy Ice Delay (ms)", 250.0, 0.0..1_500.0) {
            Helper.RIFTSTALKER.label in helpers.value && RiftstalkerHelper.HOLY_ICE.label in riftstalkerHelpers.value
        }
    }

    private val bossColor = group(COLORS) {
        color("boss_color", "Boss", 0xFFFF5252.toInt(), visibleWhen = {
            Highlight.BOSS.label in highlights.value || Alert.SPAWN_AND_KILL.label in alerts.value
        })
    }
    private val minibossColor = group(COLORS) {
        color("miniboss_color", "Miniboss", MINIBOSS_COLOR, visibleWhen = {
            Highlight.MINIBOSSES.label in highlights.value || Alert.MINIBOSS.label in alerts.value
        })
    }
    private val bigBoyColor = group(COLORS) {
        color("big_boy_color", "Big Boy", BIG_BOY_COLOR, visibleWhen = {
            Highlight.BIG_BOYS.label in highlights.value || Alert.MINIBOSS.label in alerts.value
        })
    }
    private val beaconColor = group(COLORS) {
        color("beacon_color", "Beacon", 0xFF49F5FF.toInt(), visibleWhen = {
            Helper.VOIDGLOOM.label in helpers.value && VoidgloomHelper.BEACONS.label in voidgloomHelpers.value
        })
    }

    private val levels = SlayerLevels()
    private val boss = SlayerBoss(
        active = { enabled },
        hudShown = showBossHud,
        spawnAndKillPopups = { Alert.SPAWN_AND_KILL.label in alerts.value },
        minibossAlert = { Alert.MINIBOSS.label in alerts.value },
        highlightBoss = { Highlight.BOSS.label in highlights.value },
        bossColor = bossColor,
        highlightMiniboss = { Highlight.MINIBOSSES.label in highlights.value },
        minibossColor = minibossColor,
        highlightBigBoys = { Highlight.BIG_BOYS.label in highlights.value },
        bigBoyColor = bigBoyColor,
        questMinibossesOnly = questMinibossesOnly,
        levels = levels,
    )
    private val quest = SlayerQuest(
        wanted = { enabled && questTracker.value },
        questWarning = { QuestAlert.QUEST_WARNING.label in questAlerts.value },
        bossSoonAlert = { QuestAlert.BOSS_SOON.label in questAlerts.value },
        bossSoonPercent = bossSoonPercent,
        cocoonAlert = { QuestAlert.COCOON.label in questAlerts.value },
        killTimes = { QuestMessage.KILL_TIME.label in questMessages.value },
        spawnTimes = { QuestMessage.SPAWN_TIME.label in questMessages.value },
        maddoxOnFail = { QuestMessage.MADDOX_ON_FAIL.label in questMessages.value },
        maddoxOnKill = { QuestMessage.MADDOX_AFTER_KILL.label in questMessages.value },
        rewardHighlight = { QuestAlert.UNCLAIMED_REWARDS.label in questAlerts.value },
        levelLines = { title -> if (showBossHud.value) emptyList() else levels.hudLines(title) },
    )
    private val tarantula = TarantulaSlayer(
        active = { helping(Helper.TARANTULA) },
        eggSacHits = { TarantulaHelper.EGG_SAC_HITS.label in tarantulaHelpers.value },
        hatchlingAlert = { TarantulaHelper.HATCHLING_ALERT.label in tarantulaHelpers.value },
    )
    private val voidgloom = VoidgloomSlayer(
        active = { helping(Helper.VOIDGLOOM) },
        beaconAlerts = { VoidgloomHelper.BEACONS.label in voidgloomHelpers.value },
        beaconColor = beaconColor,
        lazerTimer = { VoidgloomHelper.LAZER_TIMER.label in voidgloomHelpers.value },
    )
    private val inferno = InfernoSlayer(
        active = { helping(Helper.INFERNO) },
        attunementsAndPillars = { InfernoHelper.ATTUNEMENTS.label in infernoHelpers.value },
        firePitsWarning = { InfernoHelper.FIRE_PITS.label in infernoHelpers.value },
        demonHud = { InfernoHelper.DEMON_HUD.label in infernoHelpers.value },
        daggerHint = { InfernoHelper.DAGGER_HINT.label in infernoHelpers.value },
        attunementHighlights = { InfernoHelper.ATTUNEMENT_HIGHLIGHTS.label in infernoHelpers.value },
    )
    private val riftstalker = RiftstalkerSlayer(
        active = { helping(Helper.RIFTSTALKER) },
        holyIceAlert = { RiftstalkerHelper.HOLY_ICE.label in riftstalkerHelpers.value },
        holyIceDelay = holyIceDelay,
        killerSprings = { RiftstalkerHelper.KILLER_SPRINGS.label in riftstalkerHelpers.value },
    )

    private val fighters = listOf(boss, tarantula, voidgloom, inferno, riftstalker)

    init {
        SlayerFight.follow(this)
        fighters.forEach(SlayerFight::join)
        listen<ScoreboardUpdateEvent>(GsmMod.events) { event -> quest.scoreboard(event.lines) }
        listen<ClientTickEvent>(GsmMod.events) { event ->
            quest.tick(event.client)
            if (GsmMod.skyBlock.inSkyBlock) boss.tick(event.client)
            if (voidgloom.fightsHere) voidgloom.scanLazer(event.client)
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            quest.chat(event.plain)
            if (!GsmMod.skyBlock.inSkyBlock) return@listen
            levels.chat(event.plain)
            for (fighter in SlayerFight.fightersHere()) fighter.chat(event.plain)
        }
        listen<TabListUpdateEvent>(GsmMod.events) { event -> quest.tabList(event.lines) }
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events, handler = quest::renderRewards)
        listen<WorldRenderEvent>(GsmMod.events) { event -> if (voidgloom.fightsHere) voidgloom.render(event) }
        GsmMod.events.subscribe<WorldChangeEvent> { quest.worldChanged() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            boss.disconnected()
            quest.clearSession()
        }
        HudManager.registerLineHud(this, bossHud, preview = boss::previewLines, lines = boss::hudLines)
        HudManager.registerLineHud(this, questHud, preview = quest::previewLines, lines = quest::hudLines)
        AttackEntityCallback.EVENT.register { player, _, _, entity, _ ->
            if (player is LocalPlayer && enabled) quest.attacked(entity)
            InteractionResult.PASS
        }
        UseItemCallback.EVENT.register { player, _, hand ->
            if (player is LocalPlayer && enabled) quest.usedItem(player.getItemInHand(hand))
            InteractionResult.PASS
        }
    }

    override fun onEnable() {
        SlayerFight.followerEnabled()
        quest.sync()
    }

    override fun onDisable() {
        fighters.forEach(SlayerFightPart::reset)
        quest.sync()
        SlayerFight.followerDisabled()
    }

    private fun helping(helper: Helper): Boolean = enabled && helper.label in helpers.value
}
