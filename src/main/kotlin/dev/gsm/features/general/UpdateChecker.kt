package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import org.slf4j.LoggerFactory
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

internal object UpdateChecker : Feature(
    "update_checker", "update checker", "tells you once when a new release is out", Category.GENERAL, defaultEnabled = true,
) {
    private val logger = LoggerFactory.getLogger(UpdateChecker::class.java)
    private const val RELEASES_URL = "https://api.github.com/repos/rielreal/generic-skyblock-mod/releases/latest"
    private const val RELEASE_PAGE_PREFIX = "https://github.com/rielreal/generic-skyblock-mod/"
    private val checked = AtomicBoolean()
    private val json = Json { ignoreUnknownKeys = true }
    private val client by lazy {
        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build()
    }

    init {
        GsmMod.events.subscribe<WorldChangeEvent>(enabledCheck = { enabled }) { event ->
            if (event.current != null && checked.compareAndSet(false, true)) check()
        }
    }

    private fun check() {
        val current = FabricLoader.getInstance().getModContainer("gsm").map { it.metadata.version.friendlyString }.orElse(null)
            ?: return
        val request = HttpRequest.newBuilder(URI.create(RELEASES_URL))
            .timeout(Duration.ofSeconds(15))
            .header("Accept", "application/vnd.github+json")
            .GET()
            .build()
        client.sendAsync(request, HttpResponse.BodyHandlers.ofString()).whenComplete { response, failure ->
            if (failure != null) {
                logger.debug("Could not check for updates", failure)
                return@whenComplete
            }
            if (response.statusCode() != 200) {
                logger.debug("Update check returned HTTP {}", response.statusCode())
                return@whenComplete
            }
            val release = try {
                json.decodeFromString<Release>(response.body())
            } catch (error: IllegalArgumentException) {
                logger.debug("Could not read latest release", error)
                return@whenComplete
            }
            if (release.draft || release.prerelease || !VersionCompare.isNewer(release.tag, current)) return@whenComplete
            val page = release.page.takeIf { it.startsWith(RELEASE_PAGE_PREFIX) } ?: return@whenComplete
            Minecraft.getInstance().execute { announce(release.tag, current, page) }
        }
    }

    private fun announce(latest: String, current: String, page: String) {
        val player = Minecraft.getInstance().player ?: return
        val link = Component.literal("open release").withStyle { style ->
            style.withColor(ChatFormatting.AQUA).withUnderlined(true)
                .withClickEvent(ClickEvent.OpenUrl(URI.create(page)))
                .withHoverEvent(HoverEvent.ShowText(Component.literal(page)))
        }
        player.sendSystemMessage(
            Component.literal("GSM · ").withStyle(ChatFormatting.GRAY)
                .append(Component.literal("update $latest is out, you have $current ").withStyle(ChatFormatting.WHITE))
                .append(link),
        )
    }

    @Serializable
    private data class Release(
        @SerialName("tag_name") val tag: String,
        @SerialName("html_url") val page: String,
        val draft: Boolean = false,
        val prerelease: Boolean = false,
    )
}

internal object VersionCompare {
    private val numbers = Regex("""\d+(?:\.\d+)*""")

    fun isNewer(candidate: String, current: String): Boolean {
        val next = parts(candidate) ?: return false
        val installed = parts(current) ?: return false
        for (index in 0 until maxOf(next.size, installed.size)) {
            val difference = next.getOrElse(index) { 0 } - installed.getOrElse(index) { 0 }
            if (difference != 0) return difference > 0
        }
        return false
    }

    private fun parts(version: String): List<Int>? =
        numbers.find(version)?.value?.split('.')?.map { it.toIntOrNull() ?: return null }
}
