package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import net.minecraft.client.Minecraft

@GsmFeature
internal object AutoSprint : Feature(
    "auto_sprint", "Auto Sprint", "holds sprint automatically", Category.GENERAL,
) {
    private val stopInWater = toggle("stop_in_water", "Disable in Water")
        .describedAs("doesnt force sprint while swimming in water")

    private var forcedSprint = false

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            val client = event.client
            val player = client.player ?: return@listen
            if (client.gui.screen() != null) return@listen
            val blocked = stopInWater.value && (player.isInWater || player.isUnderWater)
            if (blocked) {
                if (forcedSprint) setSprintDown(client, false)
                forcedSprint = false
                return@listen
            }
            setSprintDown(client, true)
            forcedSprint = true
        }
    }

    override fun onDisable() {
        if (!forcedSprint) return
        forcedSprint = false
        val client: Minecraft? = Minecraft.getInstance()
        if (client != null) setSprintDown(client, false)
    }

    private fun setSprintDown(client: Minecraft, down: Boolean) {
        val key = client.options.keySprint
        if (client.options.toggleSprint().get()) {
            if (key.isDown != down) key.isDown = true
        } else {
            key.isDown = down
        }
    }
}
