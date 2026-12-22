package dev.gsm.features.settings

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.ClientFeedback
import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import net.fabricmc.loader.api.FabricLoader
import net.fabricmc.loader.api.SemanticVersion
import net.fabricmc.loader.api.Version
import net.fabricmc.loader.api.VersionParsingException
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import org.slf4j.LoggerFactory
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import kotlin.concurrent.thread
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

@GsmFeature
internal object UpdateChecker : AutoUpdatingFeature(
    "update_checker", "Update Checker", "tells you once when a new release is out", Category.SETTINGS, defaultEnabled = true,
) {
    private val logger = LoggerFactory.getLogger(UpdateChecker::class.java)
    private const val DEFAULT_UPDATE_URL = "https://genericskyblockmod.com"
    private const val RELEASES_URL = "https://api.github.com/repos/Generic-Skyblock-Inc/generic-skyblock-mod/releases/latest"
    private val inFlight = AtomicBoolean()
    private var checked = false
    private var manualCheck = false
    private var retryAuto = false
    private var previousAuto = false
    private var announced: String? = null

    @Volatile
    private var checkThread: Thread? = null

    @Volatile
    private var closed = false

    init {
        action("check_now", "Check Now") { checkNow() }
        GsmMod.events.subscribe<WorldChangeEvent>(enabledCheck = { enabled }) { event ->
            if (event.current != null && !checked) {
                checked = true
                checkUpdate()
            }
        }
        GsmMod.events.subscribe<ClientTickEvent> { event ->
            if (event.client.player != null) {
                if (enabled && autoUpdateOn && !previousAuto && checked) checkUpdate()
                previousAuto = autoUpdateOn
            }
        }
    }

    private fun checkNow() {
        if (updatesManagedByLoader) {
            announce(UpdateNotice("updates are handled by gsm-loader"))
            return
        }
        manualCheck = true
        checkUpdate()
    }

    private fun checkUpdate() {
        if (closed || updatesManagedByLoader) return
        val current = version("gsm") ?: return
        val mc = version("minecraft") ?: return
        val download = enabled && autoUpdateOn && !FabricLoader.getInstance().isDevelopmentEnvironment
        if (!inFlight.compareAndSet(false, true)) {
            if (download) retryAuto = true
            return
        }
        val minecraft = Minecraft.getInstance()
        checkThread = thread(name = "gsm-update-check", isDaemon = true) {
            var release: Release? = null
            var checkFailed = false
            try {
                release = findRelease(mc, current).join()?.takeIf {
                    !it.draft && !it.prerelease && VersionCompare.isNewer(it.tag, current) && isReleaseUrl(it.page)
                }
            } catch (failure: Exception) {
                logger.debug("Could not check for updates", failure)
                checkFailed = true
            }
            val latest = release
            val finishInstall = if (latest != null && download) tryInstall(latest, mc) else null
            if (closed) return@thread
            minecraft.execute {
                if (closed) return@execute
                val manual = manualCheck
                manualCheck = false
                val retry = retryAuto
                retryAuto = false
                inFlight.set(false)
                val installNotice = finishInstall?.invoke()
                when {
                    retry && !download && autoUpdateOn -> {
                        manualCheck = manual
                        checkUpdate()
                    }
                    installNotice != null -> announce(installNotice)
                    latest != null && (manual || announced != latest.tag) -> {
                        val notice = UpdateNotice("update v${latest.tag.removePrefix("v")} is out, you have $current", latest.page)
                        if (announce(notice)) announced = latest.tag
                    }
                    latest != null -> Unit
                    manual && !checkFailed -> announce(UpdateNotice("you are on the latest version ($current)"))
                    manual -> announce(UpdateNotice("could not check for updates"))
                }
            }
        }
    }

    private fun findRelease(mc: String, current: String): CompletableFuture<Release?> {
        val base = (System.getProperty("gsm.updateUrl") ?: DEFAULT_UPDATE_URL).trim().trimEnd('/')
        if (base.isEmpty()) return githubRelease(mc)
        val url = "$base/api/updates/check?mc=${encode(mc)}&current=${encode(current)}"
        return fetch(url).thenApply { body ->
            val update = JsonFiles.compactJson.decodeFromString<Update>(body)
            if (!update.updateAvailable) return@thenApply null
            val artifact = requireNotNull(update.artifact)
            require(isReleaseUrl(artifact.downloadUrl))
            val page = requireNotNull(update.url)
            require(isReleaseUrl(page))
            Release(requireNotNull(update.tag), page, artifact = artifact)
        }.exceptionallyCompose { githubRelease(mc) }
    }

    internal fun close() {
        closed = true
        checkThread?.interrupt()
        cancelInstall()
    }

    private fun version(id: String): String? = FabricLoader.getInstance().getModContainer(id)
        .map { it.metadata.version.friendlyString }.orElse(null)

    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8)

    private fun githubRelease(mc: String): CompletableFuture<Release?> =
        fetch(RELEASES_URL).thenApply { body ->
            val release = JsonFiles.compactJson.decodeFromString<Release>(body)
            if (release.assets.any { it.isJarFor(mc) }) release else null
        }

    private fun fetch(url: String): CompletableFuture<String> = CompletableFuture.supplyAsync({
        var uri = URI.create(url)
        val allowHttp = uri.scheme.equals("http", ignoreCase = true)
        repeat(6) { hop ->
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Update check interrupted")
            val host = uri.host?.lowercase()
            require(host != null && uri.userInfo == null &&
                (uri.scheme.equals("https", ignoreCase = true) ||
                    (allowHttp && uri.scheme.equals("http", ignoreCase = true) && (host == "127.0.0.1" || host == "localhost")))) {
                "Invalid update metadata URL"
            }
            val connection = uri.toURL().openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Accept", "application/json")
            try {
                when (val status = connection.responseCode) {
                    301, 302, 303, 307, 308 -> {
                        check(hop < 5) { "Too many update metadata redirects" }
                        uri = uri.resolve(requireNotNull(connection.getHeaderField("Location")))
                    }
                    200 -> {
                        check(connection.contentLengthLong <= MAX_METADATA_BYTES) { "Update metadata exceeds size limit" }
                        return@supplyAsync connection.inputStream.use(::readMetadata)
                    }
                    else -> throw IOException("Update check returned HTTP $status")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Too many update metadata redirects")
    }, Executor { it.run() })

    private fun announce(notice: UpdateNotice): Boolean {
        val player = Minecraft.getInstance().player ?: return false
        val chat = ClientFeedback.chatMessage(notice.message)
        val page = notice.page
        if (page != null) {
            chat.append(" ").append(Component.literal("[${notice.label}]").withStyle { style ->
                style.withColor(ChatFormatting.AQUA).withUnderlined(true)
                    .withClickEvent(ClickEvent.OpenUrl(URI.create(page)))
                    .withHoverEvent(HoverEvent.ShowText(Component.literal(page)))
            })
        }
        player.sendSystemMessage(chat)
        return true
    }

    @Serializable
    private data class Update(
        val updateAvailable: Boolean,
        val tag: String? = null,
        val url: String? = null,
        val artifact: ReleaseArtifact? = null,
    )
}

internal object VersionCompare {
    fun isNewer(candidate: String, current: String): Boolean = try {
        val installed: Version = SemanticVersion.parse(current.removePrefix("v"))
        SemanticVersion.parse(candidate.removePrefix("v")) > installed
    } catch (_: VersionParsingException) {
        false
    }
}
