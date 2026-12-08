package dev.gsm.features.settings

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.general.swapUpdate
import dev.gsm.util.ClientFeedback
import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import net.fabricmc.loader.api.FabricLoader
import net.fabricmc.loader.api.metadata.ModOrigin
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
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.HexFormat
import java.util.zip.ZipFile
import kotlin.concurrent.thread
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

@GsmFeature
internal object UpdateChecker : Feature(
    "update_checker", "Update Checker", "tells you once when a new release is out", Category.SETTINGS, defaultEnabled = true,
) {
    private val logger = LoggerFactory.getLogger(UpdateChecker::class.java)
    private const val DEFAULT_UPDATE_URL = "https://genericskyblockmod.com"
    private const val RELEASES_URL = "https://api.github.com/repos/Generic-Skyblock-Inc/generic-skyblock-mod/releases/latest"
    private const val RELEASE_PAGE_PREFIX = "https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod/"
    private const val MAX_METADATA_BYTES = 512 * 1024
    private const val MAX_JAR_BYTES = 25L * 1024 * 1024
    private val assetName = Regex("""^gsm-[0-9]+(?:\.[0-9]+)*-[0-9]+\.[0-9]+\.[0-9]+\.jar$""")
    private val stagedPrefix = Regex("^gsm-[0-9]+-(?=gsm-)")
    private val sha256 = Regex("[0-9a-fA-F]{64}")
    private val sumsLine = Regex("""([0-9a-fA-F]{64}) [ *](.+)""")
    private val downloadHosts = setOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com", "raw.githubusercontent.com")
    private val inFlight = AtomicBoolean()
    private val loader get() = FabricLoader.getInstance()
    private val updatesDir get() = loader.gameDir.resolve("gsm/updates")
    private var checked = false
    private var manualCheck = false
    private var retryAuto = false
    private var previousAuto = false
    private var announced: String? = null
    private var staged: StagedUpdate? = null
    private var installHook: Thread? = null
    private var cleanupThread: Thread? = null

    @Volatile
    private var checkThread: Thread? = null

    @Volatile
    private var closed = false
    private val managedByLoader: Boolean
        get() = (loader.objectShare.get("hotreload:updates") as? Collection<*>)?.contains("gsm") == true
    private val autoUpdate = toggle("auto_update", "Auto Update", default = false)
        .describedAs("download verified updates automatically and install on exit")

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
                if (enabled && autoUpdate.value && !previousAuto && checked) checkUpdate()
                previousAuto = autoUpdate.value
            }
        }
    }

    private val cleanup = CompletableFuture<Unit>().also { done ->
        if (managedByLoader) {
            done.complete(Unit)
            return@also
        }
        cleanupThread = thread(name = "gsm-update-cleanup", isDaemon = true) {
            try {
                if (Files.isDirectory(updatesDir, NOFOLLOW_LINKS)) {
                    val cutoff = Instant.now().minus(Duration.ofDays(1))
                    Files.list(updatesDir).use { files ->
                        files.takeWhile { !Thread.currentThread().isInterrupted }.filter {
                            Files.isRegularFile(it, NOFOLLOW_LINKS) &&
                                assetName.matches(it.fileName.toString().removeSuffix(".part").replaceFirst(stagedPrefix, "")) &&
                                Files.getLastModifiedTime(it, NOFOLLOW_LINKS).toInstant().isBefore(cutoff)
                        }.forEach { Files.deleteIfExists(it) }
                    }
                }
            } catch (failure: IOException) {
                logger.debug("Could not clean up staged updates", failure)
            } finally {
                done.complete(Unit)
            }
        }
    }

    private fun checkNow() {
        if (managedByLoader) {
            announce("updates are handled by gsm-loader")
            return
        }
        manualCheck = true
        checkUpdate()
    }

    private fun checkUpdate() {
        if (closed || managedByLoader) return
        val current = version("gsm") ?: return
        val mc = version("minecraft") ?: return
        val download = enabled && autoUpdate.value && !loader.isDevelopmentEnvironment
        if (!inFlight.compareAndSet(false, true)) {
            if (download) retryAuto = true
            return
        }
        val alreadyStaged = staged
        val minecraft = Minecraft.getInstance()
        checkThread = thread(name = "gsm-update-check", isDaemon = true) {
            var release: Release? = null
            var update: StagedUpdate? = null
            var checkFailed = false
            var downloadFailed = false
            try {
                release = findRelease(mc, current).join()?.takeIf {
                    !it.draft && !it.prerelease && VersionCompare.isNewer(it.tag, current) && validUrl(it.page)
                }
            } catch (failure: Exception) {
                logger.debug("Could not check for updates", failure)
                checkFailed = true
            }
            val latest = release
            if (latest != null && download) {
                try {
                    update = alreadyStaged ?: stage(latest, mc)
                } catch (failure: Exception) {
                    logger.warn("Could not stage GSM update {}", latest.tag, failure)
                    downloadFailed = true
                }
            }
            if (closed) return@thread
            minecraft.execute {
                if (closed) return@execute
                val manual = manualCheck
                manualCheck = false
                val retry = retryAuto
                retryAuto = false
                inFlight.set(false)
                if (update != null && staged == null) arm(update)
                when {
                    retry && !download && autoUpdate.value -> {
                        manualCheck = manual
                        checkUpdate()
                    }
                    latest != null -> {
                        val tag = "v" + latest.tag.removePrefix("v")
                        when {
                            autoUpdate.value && update != null ->
                                announce("downloaded v${update.tag.removePrefix("v")}, it will apply when you close the game", update.page, "changelog")
                            autoUpdate.value && downloadFailed ->
                                announce("auto update to $tag failed,", latest.page)
                            manual || announced != latest.tag -> {
                                if (announce("update $tag is out, you have $current", latest.page)) announced = latest.tag
                            }
                        }
                    }
                    manual && !checkFailed -> announce("you are on the latest version ($current)")
                    manual -> announce("could not check for updates")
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
            require(validUrl(artifact.downloadUrl))
            val page = requireNotNull(update.url)
            require(validUrl(page))
            Release(requireNotNull(update.tag), page, artifact = artifact)
        }.exceptionallyCompose { githubRelease(mc) }
    }

    private fun stage(release: Release, mc: String): StagedUpdate? {
        val origin = loader.getModContainer("gsm").orElse(null)?.origin ?: return null
        if (origin.kind != ModOrigin.Kind.PATH) return null
        val oldJar = origin.paths.singleOrNull {
            it.fileName.toString().endsWith(".jar") && Files.isRegularFile(it, NOFOLLOW_LINKS)
        }?.toAbsolutePath()?.normalize() ?: return null
        val asset = release.assets.singleOrNull { compatible(it, mc) }
        val url = release.artifact?.downloadUrl ?: asset?.downloadUrl ?: return null
        val name = URI.create(url).path.substringAfterLast('/')
        require(assetName.matches(name) && name.startsWith("gsm-$mc-") && (asset == null || asset.name == name))
        val expected = release.artifact?.sha256?.takeIf(sha256::matches)
            ?: asset?.digest?.takeIf { it.startsWith("sha256:", ignoreCase = true) }
                ?.substringAfter(':')?.takeIf(sha256::matches)
            ?: if (asset != null) readChecksum(release, name) else null
        if (expected == null) {
            logger.warn("No valid SHA-256 for GSM update {}", release.tag)
            return null
        }

        cleanup.join()
        val dir = Files.createDirectories(updatesDir)
        require(Files.isDirectory(dir, NOFOLLOW_LINKS))
        val stagedName = "gsm-${ProcessHandle.current().pid()}-$name"
        val part = dir.resolve("$stagedName.part")
        val stagedJar = dir.resolve(stagedName)
        val digest = MessageDigest.getInstance("SHA-256")
        val output = Files.newOutputStream(part, CREATE_NEW, WRITE)
        try {
            output.use { stream ->
                if (!(enabled && autoUpdate.value)) return null
                download(url, MAX_JAR_BYTES) { buffer, count ->
                    digest.update(buffer, 0, count)
                    stream.write(buffer, 0, count)
                }
            }
            check(HexFormat.of().formatHex(digest.digest()).equals(expected, ignoreCase = true)) {
                "GSM update SHA-256 mismatch"
            }
            ZipFile(part.toFile()).use { zip ->
                val entry = checkNotNull(zip.getEntry("fabric.mod.json")?.takeUnless { it.isDirectory }) {
                    "Missing fabric.mod.json"
                }
                val meta = zip.getInputStream(entry).use { JsonFiles.compactJson.decodeFromString<FabricModMeta>(readMetadata(it)) }
                check(meta.id == "gsm" && meta.version == release.tag.removePrefix("v")) {
                    "GSM update mod ID or version mismatch"
                }
                check(zip.getEntry("dev/gsm/features/general/UpdateApplierKt.class")?.isDirectory == false) {
                    "Missing standalone update applier"
                }
            }
            Files.move(part, stagedJar, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(part)
        }
        return StagedUpdate(release.tag, release.page, oldJar, stagedJar, oldJar.resolveSibling(name), expected)
    }

    private fun readChecksum(release: Release, name: String): String? {
        val sums = release.assets.singleOrNull { it.name == "SHA256SUMS.txt" && validUrl(it.downloadUrl) } ?: return null
        val body = java.io.ByteArrayOutputStream()
        download(sums.downloadUrl, 64L * 1024) { buffer, count -> body.write(buffer, 0, count) }
        return body.toString(Charsets.UTF_8).lineSequence().mapNotNull { sumsLine.matchEntire(it) }
            .filter { it.groupValues[2] == name }.map { it.groupValues[1] }.singleOrNull()
    }

    private fun download(url: String, limit: Long, write: (ByteArray, Int) -> Unit) {
        require(validUrl(url))
        var uri = URI.create(url)
        repeat(6) { hop ->
            require(uri.scheme == "https" && uri.host?.lowercase() in downloadHosts && uri.userInfo == null &&
                (uri.port == -1 || uri.port == 443)) { "Invalid update download URL" }
            val connection = uri.toURL().openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            try {
                when (val status = connection.responseCode) {
                    301, 302, 303, 307, 308 -> {
                        check(hop < 5) { "Too many update download redirects" }
                        uri = uri.resolve(requireNotNull(connection.getHeaderField("Location")))
                    }
                    200 -> {
                        check(connection.contentLengthLong <= limit) { "Update download exceeds size limit" }
                        connection.inputStream.use { input ->
                            val buffer = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Update download interrupted")
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                check(total <= limit) { "Update download exceeds size limit" }
                                write(buffer, count)
                            }
                        }
                        return
                    }
                    else -> throw IOException("Update download returned HTTP $status")
                }
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun arm(update: StagedUpdate) {
        val hook = Thread({
            try {
                if (enabled && autoUpdate.value) install(update)
                else Files.deleteIfExists(update.stagedJar)
            } catch (failure: Exception) {
                logger.warn("Could not process staged GSM update", failure)
            }
        }, "gsm-update-install")
        Runtime.getRuntime().addShutdownHook(hook)
        installHook = hook
        staged = update
    }

    internal fun close() {
        closed = true
        cleanupThread?.interrupt()
        checkThread?.interrupt()
        installHook?.let(Runtime.getRuntime()::removeShutdownHook)
        installHook = null
        staged = null
    }

    private fun install(update: StagedUpdate) {
        val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
        if (!windows) {
            try {
                swapUpdate(update.oldJar, update.stagedJar, update.targetJar, update.expectedSha256)
            } catch (failure: IOException) {
                logger.debug("Could not apply GSM update in shutdown hook", failure)
                spawnApplier(update, false)
                return
            }
            runCatching { Files.deleteIfExists(update.stagedJar) }
            return
        }
        spawnApplier(update, true)
    }

    private fun spawnApplier(update: StagedUpdate, windows: Boolean) {
        val bin = Path.of(System.getProperty("java.home"), "bin")
        val javaw = bin.resolve("javaw.exe")
        val java = if (windows && Files.isRegularFile(javaw)) javaw else bin.resolve(if (windows) "java.exe" else "java")
        val helper = "dev.gsm.features.general.UpdateApplierKt"
        val helperResource = helper.replace('.', '/') + ".class"
        val classpath = Files.createTempDirectory(updatesDir, ".gsm-applier-")
        try {
            val classFile = classpath.resolve(helperResource)
            Files.createDirectories(classFile.parent)
            checkNotNull(UpdateChecker::class.java.getResourceAsStream("/$helperResource")).use {
                Files.copy(it, classFile)
            }
            ProcessBuilder(
                java.toString(), "-Dgsm.applierDir=$classpath", "-cp", classpath.toString(), helper,
                ProcessHandle.current().pid().toString(), update.oldJar.toString(), update.stagedJar.toString(),
                update.targetJar.toString(), update.expectedSha256,
            ).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        } catch (failure: Exception) {
            runCatching { classpath.toFile().deleteRecursively() }
            throw failure
        }
    }

    private data class StagedUpdate(
        val tag: String,
        val page: String,
        val oldJar: Path,
        val stagedJar: Path,
        val targetJar: Path,
        val expectedSha256: String,
    )

    private fun version(id: String): String? = FabricLoader.getInstance().getModContainer(id)
        .map { it.metadata.version.friendlyString }.orElse(null)

    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8)

    private fun validUrl(url: String) = url.startsWith(RELEASE_PAGE_PREFIX) && runCatching { URI.create(url) }.isSuccess

    private fun githubRelease(mc: String): CompletableFuture<Release?> =
        fetch(RELEASES_URL).thenApply { body ->
            val release = JsonFiles.compactJson.decodeFromString<Release>(body)
            if (release.assets.any { compatible(it, mc) }) release else null
        }

    private fun compatible(asset: GitHubAsset, mc: String) =
        asset.name.startsWith("gsm-$mc-") && asset.name.endsWith(".jar") && validUrl(asset.downloadUrl)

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

    private fun readMetadata(input: java.io.InputStream): String {
        val bytes = input.readNBytes(MAX_METADATA_BYTES + 1)
        check(bytes.size <= MAX_METADATA_BYTES) { "Update metadata exceeds size limit" }
        return bytes.toString(Charsets.UTF_8)
    }

    private fun announce(message: String, page: String? = null, label: String = "open release"): Boolean {
        val player = Minecraft.getInstance().player ?: return false
        val chat = ClientFeedback.chatMessage(message)
        if (page != null) {
            chat.append(" ").append(Component.literal("[$label]").withStyle { style ->
                style.withColor(ChatFormatting.AQUA).withUnderlined(true)
                    .withClickEvent(ClickEvent.OpenUrl(URI.create(page)))
                    .withHoverEvent(HoverEvent.ShowText(Component.literal(page)))
            })
        }
        player.sendSystemMessage(chat)
        return true
    }

    @Serializable
    private data class FabricModMeta(val id: String, val version: String)

    @Serializable
    private data class Update(
        val updateAvailable: Boolean,
        val tag: String? = null,
        val url: String? = null,
        val artifact: Artifact? = null,
    )

    @Serializable
    private data class Artifact(val downloadUrl: String, val sha256: String? = null)

    @Serializable
    private data class GitHubAsset(
        val name: String,
        @SerialName("browser_download_url") val downloadUrl: String,
        val digest: String? = null,
    )

    @Serializable
    private data class Release(
        @SerialName("tag_name") val tag: String,
        @SerialName("html_url") val page: String,
        val draft: Boolean = false,
        val prerelease: Boolean = false,
        val assets: List<GitHubAsset> = emptyList(),
        val artifact: Artifact? = null,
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
