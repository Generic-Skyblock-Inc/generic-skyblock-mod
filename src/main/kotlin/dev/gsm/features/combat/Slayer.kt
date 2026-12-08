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
    private const val HUD = "HUD"
    private const val ALERTS = "Alerts"
    private const val HIGHLIGHTS = "World Highlights"
    private const val QUEST = "Quest"
    private const val MINIBOSS_COLOR = 0xFFFF933E.toInt()
    private const val BIG_BOY_COLOR = 0xFFFF3E7F.toInt()

    private val showBossHud = group(HUD) { toggle("show_boss_hud", "Boss HUD", true) }
    private val bossHud = group(HUD) {
        hud("boss_hud", "Slayer Boss", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT),
            listOf("Boss: Voidgloom Seraph IV", "Hits shield: 30", "Elapsed: 00:17", "attunement: auric, firedust ✔",
                "Last kill: 14.2s", "RNG Meter: 12,500 Stored XP"), visibleWhen = showBossHud::value)
    }
    private val boss = SlayerBoss(
        active = { enabled },
        hudShown = showBossHud,
        spawnAndKillPopups = group(ALERTS) { toggle("spawn_and_kill_popups", "Spawn and Kill Popups", true) },
        minibossAlert = group(ALERTS) { toggle("miniboss_alert", "Miniboss Alert", true) },
        highlightBoss = group(HIGHLIGHTS) { toggle("highlight_boss", "Boss Highlight", true) },
        bossColor = group(HIGHLIGHTS) { color("boss_color", "Boss Color", 0xFFFF5252.toInt()) },
        highlightMiniboss = group(HIGHLIGHTS) { toggle("highlight_miniboss", "Miniboss Highlight", true) },
        minibossColor = group(HIGHLIGHTS) { color("miniboss_color", "Miniboss Color", MINIBOSS_COLOR) },
        highlightBigBoys = group(HIGHLIGHTS) { toggle("highlight_big_boys", "Big Boy Highlight", true) },
        bigBoyColor = group(HIGHLIGHTS) { color("big_boy_color", "Big Boy Color", BIG_BOY_COLOR) },
        questMinibossesOnly = group(HIGHLIGHTS) { toggle("quest_minibosses_only", "Only Minibosses of Your Quest") },
    )

    private val questTracker = group(QUEST) {
        toggle("quest_tracker", "Quest Tracker").describedAs("quest progress, boss times and maddox calls")
    }
    private val questHud = group(QUEST) {
        hud("slayer", "Slayer Quest", HudBounds(x = 8f, y = 8f),
            listOf("Quest: Voidgloom Seraph IV", "left: 1.2k xp, ~4 kills", "Boss: 00:17", "Last kill: 00:31", "pb: 28.4s",
                "lvl 7 in 120,000 xp, ~240 bosses", "Bosses: 6"), visibleWhen = questTracker::value)
    }
    private val quest = group(QUEST) {
        SlayerQuest(
            wanted = { enabled && questTracker.value },
            questWarning = toggle("quest_warning", "Quest Warning", visibleWhen = questTracker::value)
                .describedAs("warns when you hit slayer mobs without the right quest"),
            bossSoonAlert = toggle("boss_soon_alert", "Boss Spawning Soon Alert", true, questTracker::value),
            bossSoonPercent = slider("boss_soon_percent", "Alert at Quest Percent", 90.0, 50.0..99.0, questTracker::value),
            cocoonAlert = toggle("cocoon_alert", "Cocoon Alert", true, questTracker::value),
            killTimes = toggle("kill_time_message", "Kill Time Message", true, questTracker::value),
            spawnTimes = toggle("spawn_time_message", "Spawn Time Message", visibleWhen = questTracker::value),
            maddoxOnFail = toggle("call_maddox_on_fail", "Call Maddox on Quest Fail", visibleWhen = questTracker::value),
            maddoxOnKill = toggle("call_maddox_on_kill", "Call Maddox After a Kill", visibleWhen = questTracker::value),
            rewardHighlight = toggle("unclaimed_rewards", "Highlight Unclaimed Slayer Rewards", visibleWhen = questTracker::value),
        )
    }

    private val tarantula = group("Tarantula") {
        val helpers = toggle("tarantula_slayer", "Tarantula Helpers", true)
        TarantulaSlayer(
            active = { enabled && helpers.value },
            eggSacHits = toggle("egg_sac_hits", "Egg Sac Hits", true, helpers::value),
            hatchlingAlert = toggle("hatchling_alert", "Hatchling Alert", true, helpers::value),
        )
    }

    private val voidgloom = group("Voidgloom") {
        val helpers = toggle("voidgloom_slayer", "Voidgloom Helpers", true)
        VoidgloomSlayer(
            active = { enabled && helpers.value },
            beaconAlerts = toggle("voidgloom_helpers", "Beacon and Nukekubi Alerts", true, helpers::value),
            beaconColor = color("beacon_color", "Beacon Color", 0xFF49F5FF.toInt(), helpers::value),
            lazerTimer = toggle("lazer_timer", "Lazer Phase Timer", visibleWhen = helpers::value),
        )
    }

    private val inferno = group("Inferno") {
        val helpers = toggle("inferno_slayer", "Inferno Helpers", true)
        InfernoSlayer(
            active = { enabled && helpers.value },
            attunementsAndPillars = toggle("blaze_helpers", "Attunements and Fire Pillars", true, helpers::value),
            firePitsWarning = toggle("fire_pits_warning", "Fire Pits Warning", true, helpers::value),
            demonHud = toggle("demon_hud", "Demon HP and Timer", true, helpers::value),
            daggerHint = toggle("dagger_hint", "Dagger to Use", true, helpers::value),
            attunementHighlights = toggle("attunement_highlights", "Attunement Highlights", visibleWhen = helpers::value)
                .describedAs("colours the boss and demons by dagger attunement"),
        )
    }

    private val riftstalker = group("Riftstalker") {
        val helpers = toggle("riftstalker_slayer", "Riftstalker Helpers", true)
            .describedAs("steak, twinclaws, mania and ichor alerts")
        RiftstalkerSlayer(
            active = { enabled && helpers.value },
            holyIceAlert = toggle("holy_ice_alert", "Holy Ice Indicator", true, helpers::value),
            holyIceDelay = slider("holy_ice_delay", "Holy Ice Delay (ms)", 250.0, 0.0..1_500.0, helpers::value),
            killerSprings = toggle("killer_spring_highlight", "Killer Spring Highlight", true, helpers::value),
        )
    }

    private val fighters = listOf(boss, tarantula, voidgloom, inferno, riftstalker)

    init {
        SlayerFight.follow(this)
        fighters.forEach(SlayerFight::join)
        listen<ScoreboardUpdateEvent>(GsmMod.events) { event -> quest.scoreboard(event.lines) }
        listen<ClientTickEvent>(GsmMod.events) { event ->
            quest.tick(event.client)
            if (voidgloom.fightsHere) voidgloom.scanLazer(event.client)
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            quest.chat(event.plain)
            if (GsmMod.skyBlock.inSkyBlock) for (fighter in SlayerFight.fightersHere()) fighter.chat(event.plain)
        }
        listen<TabListUpdateEvent>(GsmMod.events) { event -> quest.tabList(event.lines) }
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events, handler = quest::renderRewards)
        listen<WorldRenderEvent>(GsmMod.events) { event -> if (voidgloom.fightsHere) voidgloom.render(event) }
        GsmMod.events.subscribe<WorldChangeEvent> { quest.worldChanged() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            boss.clearRngMeters()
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
}
