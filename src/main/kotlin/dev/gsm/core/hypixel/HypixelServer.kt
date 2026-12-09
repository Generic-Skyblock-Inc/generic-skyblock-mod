package dev.gsm.core.hypixel

import net.minecraft.client.multiplayer.resolver.ServerAddress

object HypixelServer {
    private val domains = listOf("hypixel.net", "hypixel.io")
    private const val PROXY_BRAND = "Hypixel BungeeCord"
    private const val ALPHA_HOST = "alpha.hypixel.net"

    fun matches(address: String?, brand: String?): Boolean =
        brand?.contains(PROXY_BRAND) == true || address?.let(::isHypixelHost) == true

    fun isAlpha(address: String?): Boolean = address?.let(::host) == ALPHA_HOST

    private fun isHypixelHost(address: String): Boolean {
        val host = host(address)
        return domains.any { host == it || host.endsWith(".$it") }
    }

    private fun host(address: String): String = ServerAddress.parseString(address).host.trimEnd('.').lowercase()
}
