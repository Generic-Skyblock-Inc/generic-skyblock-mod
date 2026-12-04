package dev.gsm.core.hypixel

import net.minecraft.client.multiplayer.resolver.ServerAddress

object HypixelServer {
    private val domains = listOf("hypixel.net", "hypixel.io")
    private const val PROXY_BRAND = "Hypixel BungeeCord"

    fun matches(address: String?, brand: String?): Boolean =
        brand?.contains(PROXY_BRAND) == true || address?.let(::isHypixelHost) == true

    private fun isHypixelHost(address: String): Boolean {
        val host = ServerAddress.parseString(address).host.trimEnd('.').lowercase()
        return domains.any { host == it || host.endsWith(".$it") }
    }
}
