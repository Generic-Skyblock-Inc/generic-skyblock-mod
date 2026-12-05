package dev.gsm.core.net

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.minecraft.client.Minecraft

internal object GsmApi {
    val api: HypixelApi by lazy {
        HypixelApi.create(apiKey = { "" }, deliver = { Minecraft.getInstance().execute(it) }).also { client ->
            ClientLifecycleEvents.CLIENT_STOPPING.register { client.close() }
        }
    }

    val pvClient: GsmPvClient by lazy {
        GsmPvClient.create().also { client ->
            ClientLifecycleEvents.CLIENT_STOPPING.register { client.close() }
        }
    }
}
