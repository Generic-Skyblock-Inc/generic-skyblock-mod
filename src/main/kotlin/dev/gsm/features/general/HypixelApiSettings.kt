package dev.gsm.features.general

import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.net.HypixelApi
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.minecraft.client.Minecraft

@GsmFeature(order = -1)
internal object HypixelApiSettings : Feature(
    "hypixel_api", "Hypixel API", "your hypixel api key for museum and secrets", Category.GENERAL,
    defaultEnabled = true, toggleable = false,
) {
    const val MISSING_KEY_HINT = "set a hypixel api key in gsm settings"

    private val key = text("api_key", "API Key")
        .storedLocally()
        .describedAs("from developer.hypixel.net, only sent to api.hypixel.net")

    val api: HypixelApi by lazy {
        HypixelApi.create(apiKey = { key.value }, deliver = { Minecraft.getInstance().execute(it) }).also { api ->
            ClientLifecycleEvents.CLIENT_STOPPING.register { api.close() }
        }
    }
}
