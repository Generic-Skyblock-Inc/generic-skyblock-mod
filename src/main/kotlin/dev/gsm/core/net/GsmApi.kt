package dev.gsm.core.net

import dev.gsm.CoreShutdown
import net.minecraft.client.Minecraft

internal object GsmApi {
    val api: HypixelApi by lazy {
        HypixelApi.create(apiKey = { "" }, deliver = { Minecraft.getInstance().execute(it) }).also { client ->
            CoreShutdown.onStop { client.close() }
        }
    }

    val pvClient: GsmPvClient by lazy {
        GsmPvClient.create().also { client ->
            CoreShutdown.onStop { client.close() }
        }
    }
}
