package dev.gsm.features.settings

import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.features.general.removeReplacedJar
import dev.gsm.features.general.swapUpdate
import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import net.fabricmc.loader.api.FabricLoader
import net.fabricmc.loader.api.metadata.ModOrigin
import org.slf4j.LoggerFactory
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URI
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
import java.util.concurrent.CompletableFuture
import java.util.zip.ZipFile
import kotlin.concurrent.thread

internal abstract class AutoUpdatingFeature(
    id: String,
    name: String,
    description: String,
    category: Category,
    defaultEnabled: Boolean,
) : Feature(id, name, description, category, defaultEnabled = defaultEnabled) {
    private val logger = LoggerFactory.getLogger(AutoUpdatingFeature::class.java)
    private val assetName = Regex("""^gsm-[0-9]+(?:\.[0-9]+)*-[0-9]+\.[0-9]+\.[0-9]+\.jar$""")
    private val stagedPrefix = Regex("^gsm-[0-9]+-(?=gsm-)")
    private val sha256 = Regex("[0-9a-fA-F]{64}")
    private val sumsLine = Regex("""([0-9a-fA-F]{64}) [ *](.+)""")
    private val downloadHosts = setOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com", "raw.githubusercontent.com")
    private val loader get() = FabricLoader.getInstance()
    private val updatesDir get() = loader.gameDir.resolve("gsm/updates")
    private val replacedJarMarker get() = updatesDir.resolve("replaced-jar.txt")
    private var installHook: Thread? = null
    private var cleanupThread: Thread? = null

    @Volatile
    private var staged: StagedUpdate? = null
    private val autoUpdate = toggle("auto_update", "Auto Update", default = false)
        .describedAs("download verified updates automatically and install on exit")
    protected val autoUpdateOn: Boolean get() = autoUpdate.value

    private val cleanup = CompletableFuture<Unit>().also { done ->
        if (updatesManagedByLoader) {
            done.complete(Unit)
            return@also
        }
        cleanupThread = thread(name = "gsm-update-cleanup", isDaemon = true) {
            try {
                runningJar()?.let { removeReplacedJar(it, replacedJarMarker) }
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

    protected fun tryInstall(release: Release, mc: String): (() -> UpdateNotice?)? {
        val tag = "v" + release.tag.removePrefix("v")
        val update = try {
            staged ?: stage(release, mc) ?: return null
        } catch (failure: Exception) {
            logger.warn("Could not stage GSM update {}", release.tag, failure)
            return { if (autoUpdateOn) UpdateNotice("auto update to $tag failed,", release.page) else null }
        }
        return {
            if (staged == null) arm(update)
            if (autoUpdateOn) {
                UpdateNotice("downloaded v${update.tag.removePrefix("v")}, it will apply when you close the game", update.page, "changelog")
            } else null
        }
    }

    protected fun cancelInstall() {
        cleanupThread?.interrupt()
        installHook?.let(Runtime.getRuntime()::removeShutdownHook)
        installHook = null
        staged = null
    }

    private fun runningJar(): Path? {
        val origin = loader.getModContainer("gsm").orElse(null)?.origin ?: return null
        if (origin.kind != ModOrigin.Kind.PATH) return null
        return origin.paths.singleOrNull {
            it.fileName.toString().endsWith(".jar") && Files.isRegularFile(it, NOFOLLOW_LINKS)
        }?.toAbsolutePath()?.normalize()
    }

    private fun stage(release: Release, mc: String): StagedUpdate? {
        val oldJar = runningJar() ?: return null
        val asset = release.assets.singleOrNull { it.isJarFor(mc) }
        val url = release.artifact?.downloadUrl ?: asset?.downloadUrl ?: return null
        val name = URI.create(url).path.substringAfterLast('/')
        require(assetName.matches(name) && name.startsWith("gsm-$mc-") && (asset == null || asset.name == name))
        val targetJar = oldJar.resolveSibling(name)
        if (targetJar != oldJar && Files.exists(targetJar, NOFOLLOW_LINKS)) return null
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
            }
            Files.move(part, stagedJar, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(part)
        }
        return StagedUpdate(release.tag, release.page, oldJar, stagedJar, targetJar, expected)
    }

    private fun readChecksum(release: Release, name: String): String? {
        val sums = release.assets.singleOrNull { it.name == "SHA256SUMS.txt" && isReleaseUrl(it.downloadUrl) } ?: return null
        val body = java.io.ByteArrayOutputStream()
        download(sums.downloadUrl, 64L * 1024) { buffer, count -> body.write(buffer, 0, count) }
        return body.toString(Charsets.UTF_8).lineSequence().mapNotNull { sumsLine.matchEntire(it) }
            .filter { it.groupValues[2] == name }.map { it.groupValues[1] }.singleOrNull()
    }

    private fun download(url: String, limit: Long, write: (ByteArray, Int) -> Unit) {
        require(isReleaseUrl(url))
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

    private fun install(update: StagedUpdate) {
        val oldJarRemoved = swapUpdate(update.oldJar, update.stagedJar, update.targetJar, update.expectedSha256)
        if (!oldJarRemoved) Files.writeString(replacedJarMarker, update.oldJar.fileName.toString())
        Files.deleteIfExists(update.stagedJar)
    }

    private data class StagedUpdate(
        val tag: String,
        val page: String,
        val oldJar: Path,
        val stagedJar: Path,
        val targetJar: Path,
        val expectedSha256: String,
    )

    private companion object {
        const val MAX_JAR_BYTES = 25L * 1024 * 1024
    }
}

@Serializable
private data class FabricModMeta(val id: String, val version: String)
