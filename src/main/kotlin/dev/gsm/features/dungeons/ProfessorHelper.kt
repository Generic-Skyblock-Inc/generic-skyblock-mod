package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.ServerTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object ProfessorHelper : Feature(
    "professor_helper", "Fire Freeze Timer", "fire freeze timer for the professor in f3 and m3", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private val showHud = toggle("show_hud", "Fire Freeze HUD", true)
    private val fireFreezeHud = hud(
        "fire_freeze_hud", "Fire Freeze Timer", HudBounds(x = 0f, y = 40f, anchor = HudAnchor.CENTER),
        listOf("Fire Freeze in 3.45s"), toggle = showHud,
    )
    private val fireFreezeAlert = toggle("fire_freeze_alert", "Fire Freeze Alert", true)
    private val timer = FireFreezeTimer()
    private var run = -1

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || !onProfessorFloor()) return@listen
            syncRun()
            timer.observeChat(event.plain)
        }
        listen<ServerTickEvent>(GsmMod.events) {
            syncRun()
            if (DungeonState.runFinished) {
                timer.clear()
                return@listen
            }
            if (timer.tick() && fireFreezeAlert.value) {
                PopupManager.banner("fire freeze now", sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "fire_freeze", urgent = true)
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { timer.clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { timer.clear() }
        HudManager.registerLineHud(this, fireFreezeHud, preview = { listOf(FireFreezeTimer.countdownLine("3.45s")) }) {
            listOfNotNull(timer.hudLine())
        }
    }

    override fun onDisable() = timer.clear()

    private fun syncRun() {
        if (run == DungeonState.run) return
        run = DungeonState.run
        timer.clear()
    }

    private fun onProfessorFloor(): Boolean {
        val floor = DungeonState.progress?.floor
        return !DungeonState.runFinished && (floor == DungeonFloor.F3 || floor == DungeonFloor.M3)
    }
}
