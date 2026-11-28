package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import net.minecraft.sounds.SoundEvents

internal object ProfessorHelper : Feature(
    "professor_helper", "Professor Helper", "fire freeze timer for the f3 guardians", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private val fireFreezeHud = hud(
        "fire_freeze_hud", "Fire Freeze timer", HudBounds(x = 0f, y = 30f, anchor = HudAnchor.CENTER),
        listOf("Fire Freeze in 3.45s"),
    )
    private val fireFreezeAlert = toggle("fire_freeze_alert", "Alert when it is time", true)
    private val timer = FireFreezeTimer()
    private var run = -1

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || !onProfessorFloor()) return@listen
            syncRun()
            timer.observeChat(event.plain)
        }
        listen<ClientTickEvent>(GsmMod.events) {
            syncRun()
            if (timer.tick() && fireFreezeAlert.value) {
                PopupManager.banner("Fire Freeze now", sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "fire_freeze")
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { timer.clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { timer.clear() }
        HudManager.registerTextHud(this, fireFreezeHud) { listOfNotNull(timer.hudLine()) }
    }

    override fun onDisable() = timer.clear()

    private fun syncRun() {
        if (run == DungeonState.run) return
        run = DungeonState.run
        timer.clear()
    }

    private fun onProfessorFloor(): Boolean {
        val floor = DungeonState.progress?.floor
        return floor == DungeonFloor.F3 || floor == DungeonFloor.M3
    }
}
