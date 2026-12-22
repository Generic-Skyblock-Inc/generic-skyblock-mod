package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves
import dev.gsm.core.config.ConfigMoves.ListedToggle
import dev.gsm.features.hud.MayorDetail
import dev.gsm.features.hud.ScoreboardCover
import dev.gsm.features.hud.StatusBarKind
import dev.gsm.features.hud.StatusBars
import dev.gsm.features.render.NoRenderMenu
import dev.gsm.features.render.NoRenderOverlay
import dev.gsm.features.render.NoRenderParticle
import dev.gsm.features.render.NoRenderPlayer
import dev.gsm.features.render.NoRenderWorld

private const val STATUS_BARS = "status_bars"
internal const val VANILLA_BARS = "Vanilla Bars"

private fun hides(vararg toggles: Pair<String, String>) = toggles.map { (id, entry) -> ListedToggle(id, false, entry) }

private val noRenderLists = mapOf(
    "overlays" to hides(
        "fire_overlay" to NoRenderOverlay.FIRE.label, "low_fire" to NoRenderOverlay.LOWER_FIRE.label,
        "status_effects" to NoRenderOverlay.STATUS_EFFECTS.label, "hurt_cam" to NoRenderOverlay.HURT_CAM.label,
        "nausea" to NoRenderOverlay.NAUSEA.label, "blindness" to NoRenderOverlay.BLINDNESS.label,
        "darkness" to NoRenderOverlay.DARKNESS.label, "water_overlay" to NoRenderOverlay.UNDERWATER.label,
        "instant_water_fog" to NoRenderOverlay.WATER_FOG_FADE.label, "nether_fog_darkening" to NoRenderOverlay.NETHER_FOG_DARKENING.label,
        "in_wall_overlay" to NoRenderOverlay.IN_WALL.label, "held_item_name" to NoRenderOverlay.HELD_ITEM_NAME.label,
    ),
    "players" to hides(
        "own_armor" to NoRenderPlayer.OWN_ARMOR.label, "others_armor" to NoRenderPlayer.OTHERS_ARMOR.label,
        "stuck_arrows" to NoRenderPlayer.STUCK_ARROWS.label,
    ),
    "world" to hides(
        "lightning" to NoRenderWorld.LIGHTNING.label, "exp_orbs" to NoRenderWorld.EXP_ORBS.label,
        "falling_blocks" to NoRenderWorld.FALLING_BLOCKS.label, "fireworks" to NoRenderWorld.FIREWORKS.label,
        "dying_mobs" to NoRenderWorld.DYING_MOBS.label, "entity_fire" to NoRenderWorld.ENTITY_FIRE.label,
    ),
    "particles" to hides(
        "explosions" to NoRenderParticle.EXPLOSIONS.label, "fire_particles" to NoRenderParticle.FLAME_AND_SMOKE.label,
        "portal_particles" to NoRenderParticle.PORTAL.label,
    ),
    "menus" to hides(
        "empty_tooltips" to NoRenderMenu.BLANK_TOOLTIPS.label, "inventory_effects" to NoRenderMenu.INVENTORY_EFFECTS.label,
        "recipe_book_button" to NoRenderMenu.RECIPE_BOOK_BUTTON.label, "tutorial_toasts" to NoRenderMenu.TUTORIAL_TOASTS.label,
        "chat_warning_toast" to NoRenderMenu.INSECURE_CHAT_TOAST.label,
    ),
)

private val statusBarLists = mapOf(
    "bars" to (StatusBarKind.entries - StatusBarKind.VITALITY).map { ListedToggle("show_${it.id}", true, it.label) },
    "hide" to listOf(ListedToggle("hide_vanilla", true, VANILLA_BARS)),
)

private val scoreboardLists = mapOf(
    "hide_when" to hides(
        "hide_chat" to ScoreboardCover.CHAT.label, "hide_f3" to ScoreboardCover.F3.label, "hide_tab" to ScoreboardCover.TAB.label,
    ),
    "mayor_details" to listOf(
        ListedToggle("mayor_timer", true, MayorDetail.TIMER.label),
        ListedToggle("mayor_perks", true, MayorDetail.PERKS.label),
        ListedToggle("minister", true, MayorDetail.MINISTER.label),
    ),
)

internal fun ConfigMoves.Builder.generalMovesFrom0119() {
    fromLive("no_render", enabledByDefault = false) {
        for ((key, toggles) in noRenderLists) ownTogglesToList(key, *toggles.toTypedArray())
    }
    fromLive(STATUS_BARS, enabledByDefault = false) {
        for ((key, toggles) in statusBarLists) ownTogglesToList(key, *toggles.toTypedArray())
    }
    from("actionbar_hud", enabledByDefault = false) {
        feature(STATUS_BARS)
        gatedSelection(STATUS_BARS, "bars", StatusBars.STATS_TEXT)
        gatedSelection(STATUS_BARS, "hide", StatusBars.ACTION_BAR_STATS)
        setting("stats", to = STATUS_BARS)
    }
    fromLive("custom_scoreboard", enabledByDefault = false) {
        for ((key, toggles) in scoreboardLists) ownTogglesToList(key, *toggles.toTypedArray())
    }
}
