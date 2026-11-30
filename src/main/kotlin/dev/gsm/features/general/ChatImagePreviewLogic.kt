package dev.gsm.features.general

import java.net.URI
import java.net.URISyntaxException
import kotlin.math.min
import kotlin.math.roundToInt

internal object ChatImagePreviewLogic {
    const val MAX_BYTES = 5L * 1024 * 1024
    const val MAX_REDIRECTS = 3
    const val DEFAULT_HOSTS = "i.imgur.com, cdn.discordapp.com, media.discordapp.net, i.redd.it"
    private const val HTTPS = "https"
    private const val HTTPS_PORT = 443
    private val imageExtensions = setOf("png", "jpg", "jpeg", "gif", "webp")
    private val imgurPageHosts = setOf("imgur.com", "www.imgur.com", "m.imgur.com")
    private val imgurId = Regex("/([A-Za-z0-9]{5,10})")

    data class PreviewSize(val width: Int, val height: Int)

    fun parseHosts(text: String): Set<String> =
        text.split(',', ' ', ';', '\n').map { it.trim().trimEnd('.').lowercase() }.filter { it.isNotEmpty() }.toSet()

    fun imageUri(link: String, hosts: Set<String>): URI? {
        val uri = parse(link) ?: return null
        val host = uri.host?.lowercase() ?: return null
        val path = uri.rawPath.orEmpty()
        val image = when {
            hasImageExtension(path) -> uri
            host in imgurPageHosts -> imgurId.matchEntire(path)?.let { URI("https://i.imgur.com/${it.groupValues[1]}.png") }
            else -> null
        }
        return image?.takeIf { isFetchAllowed(it, hosts) }
    }

    fun isFetchAllowed(uri: URI, hosts: Set<String>): Boolean {
        if (!uri.isAbsolute || !uri.scheme.equals(HTTPS, ignoreCase = true)) return false
        if (uri.rawUserInfo != null || (uri.port != -1 && uri.port != HTTPS_PORT)) return false
        val host = uri.host?.lowercase() ?: return false
        return host in hosts
    }

    fun redirectTarget(from: URI, location: String?, hosts: Set<String>): URI? {
        val target = location?.let(::parseRelative)?.let(from::resolve) ?: return null
        return target.takeIf { isFetchAllowed(it, hosts) }
    }

    fun isImageContentType(contentType: String?): Boolean =
        contentType?.trim()?.lowercase()?.startsWith("image/") == true

    fun fits(contentLength: Long): Boolean = contentLength in 0..MAX_BYTES

    fun fit(width: Int, height: Int, maxWidth: Int, maxHeight: Int): PreviewSize {
        require(width > 0 && height > 0 && maxWidth > 0 && maxHeight > 0)
        val scale = min(1.0, min(maxWidth.toDouble() / width, maxHeight.toDouble() / height))
        return PreviewSize((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
    }

    private fun hasImageExtension(path: String): Boolean =
        path.substringAfterLast('/').substringAfterLast('.', "").lowercase() in imageExtensions

    private fun parse(link: String): URI? = parseRelative(link.trim())?.takeIf { it.isAbsolute && it.host != null }

    private fun parseRelative(text: String): URI? = try {
        URI(text)
    } catch (_: URISyntaxException) {
        null
    }
}
