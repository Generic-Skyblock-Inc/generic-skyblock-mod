package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves
import dev.gsm.core.config.ConfigMoves.ListedToggle
import dev.gsm.features.combat.Slayer.Alert
import dev.gsm.features.combat.Slayer.Helper
import dev.gsm.features.combat.Slayer.Highlight
import dev.gsm.features.combat.Slayer.InfernoHelper
import dev.gsm.features.combat.Slayer.QuestAlert
import dev.gsm.features.combat.Slayer.QuestMessage
import dev.gsm.features.combat.Slayer.RiftstalkerHelper
import dev.gsm.features.combat.Slayer.TarantulaHelper
import dev.gsm.features.combat.Slayer.VoidgloomHelper
import dev.gsm.features.combat.SlayerCleanup.Hidden
import dev.gsm.features.combat.SlayerCleanup.Muted

private val slayerLists = mapOf(
    "alerts" to listOf(
        ListedToggle("spawn_and_kill_popups", true, Alert.SPAWN_AND_KILL.label),
        ListedToggle("miniboss_alert", true, Alert.MINIBOSS.label),
    ),
    "highlights" to listOf(
        ListedToggle("highlight_boss", true, Highlight.BOSS.label),
        ListedToggle("highlight_miniboss", true, Highlight.MINIBOSSES.label),
        ListedToggle("highlight_big_boys", true, Highlight.BIG_BOYS.label),
    ),
    "quest_alerts" to listOf(
        ListedToggle("quest_warning", false, QuestAlert.QUEST_WARNING.label),
        ListedToggle("boss_soon_alert", true, QuestAlert.BOSS_SOON.label),
        ListedToggle("cocoon_alert", true, QuestAlert.COCOON.label),
        ListedToggle("unclaimed_rewards", false, QuestAlert.UNCLAIMED_REWARDS.label),
    ),
    "chat_messages" to listOf(
        ListedToggle("kill_time_message", true, QuestMessage.KILL_TIME.label),
        ListedToggle("spawn_time_message", false, QuestMessage.SPAWN_TIME.label),
        ListedToggle("call_maddox_on_fail", false, QuestMessage.MADDOX_ON_FAIL.label),
        ListedToggle("call_maddox_on_kill", false, QuestMessage.MADDOX_AFTER_KILL.label),
    ),
    "helpers" to listOf(
        ListedToggle("tarantula_slayer", true, Helper.TARANTULA.label),
        ListedToggle("voidgloom_slayer", true, Helper.VOIDGLOOM.label),
        ListedToggle("inferno_slayer", true, Helper.INFERNO.label),
        ListedToggle("riftstalker_slayer", true, Helper.RIFTSTALKER.label),
    ),
    "tarantula" to listOf(
        ListedToggle("egg_sac_hits", true, TarantulaHelper.EGG_SAC_HITS.label),
        ListedToggle("hatchling_alert", true, TarantulaHelper.HATCHLING_ALERT.label),
    ),
    "voidgloom" to listOf(
        ListedToggle("voidgloom_helpers", true, VoidgloomHelper.BEACONS.label),
        ListedToggle("lazer_timer", false, VoidgloomHelper.LAZER_TIMER.label),
    ),
    "inferno" to listOf(
        ListedToggle("blaze_helpers", true, InfernoHelper.ATTUNEMENTS.label),
        ListedToggle("fire_pits_warning", true, InfernoHelper.FIRE_PITS.label),
        ListedToggle("demon_hud", true, InfernoHelper.DEMON_HUD.label),
        ListedToggle("dagger_hint", true, InfernoHelper.DAGGER_HINT.label),
        ListedToggle("attunement_highlights", false, InfernoHelper.ATTUNEMENT_HIGHLIGHTS.label),
    ),
    "riftstalker" to listOf(
        ListedToggle("holy_ice_alert", true, RiftstalkerHelper.HOLY_ICE.label),
        ListedToggle("killer_spring_highlight", true, RiftstalkerHelper.KILLER_SPRINGS.label),
    ),
)

private val cleanupLists = mapOf(
    "hidden" to listOf(
        ListedToggle("hide_miniboss_spawn_chat", false, Hidden.MINIBOSS_SPAWN_CHAT.label),
        ListedToggle("hide_attunement_spam", false, Hidden.ATTUNEMENT_CHAT.label),
        ListedToggle("hide_boss_particles", false, Hidden.BOSS_PARTICLES.label),
        ListedToggle("hide_sven_pup_names", false, Hidden.SVEN_PUP_NAMES.label),
    ),
    "muted" to listOf(
        ListedToggle("mute_wolf_sounds", false, Muted.WOLF.label),
        ListedToggle("mute_spider_sounds", false, Muted.SPIDER.label),
        ListedToggle("mute_blaze_sounds", false, Muted.BLAZE.label),
        ListedToggle("mute_enderman_sounds", false, Muted.ENDERMAN.label),
    ),
)

internal fun ConfigMoves.Builder.slayerMovesFrom0119() {
    fromLive("slayer", enabledByDefault = true) {
        for ((key, toggles) in slayerLists) ownTogglesToList(key, *toggles.toTypedArray())
    }
    fromLive("slayer_cleanup", enabledByDefault = false) {
        for ((key, toggles) in cleanupLists) ownTogglesToList(key, *toggles.toTypedArray())
    }
}
