package dev.gsm.ui.skija

import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.util.HexFormat
import java.util.Locale
import java.util.zip.ZipFile

internal const val SKIJA_VERSION = "0.143.17"

internal data class NativeFile(val name: String, val sha256: String)

internal enum class SkijaPlatform(val id: String, val jarSha256: String, val natives: List<NativeFile>) {
    LINUX_X64(
        "linux-x64", "8cb4ad7d9952016cc90fca1831711380ac202fae6afb0f40519be4f9b456bc67",
        listOf(NativeFile("libskija.so", "d7a6c14753dd01add422896f86162cab456efbf049306f4db24fc2bc1012cf5a")),
    ),
    LINUX_ARM64(
        "linux-arm64", "937f117a87b974a3734b75dfe8081fa643d566a2daef085f33200095400b5c68",
        listOf(NativeFile("libskija.so", "a0ca096675055148a55d28d440cdd428ffe70ac651e3dddb823130ff2d97f3bd")),
    ),
    WINDOWS_X64(
        "windows-x64", "7178c082ec5ee800353f8740e6a3eee743240cfd9b1ed1494baebe4034b269bd",
        listOf(
            NativeFile("icudtl.dat", "9ae98c06cbb0ea43c5cd6b5725310c008c65e46072421a1118cb88e1de9a8b92"),
            NativeFile("skija.dll", "36cfed116271a1ae58192ce86f5e50d0aaeaa35fafaeb55120ac51b0cce4adbb"),
        ),
    ),
    WINDOWS_ARM64(
        "windows-arm64", "e866e381c01edd22c285ea5ac24755b8ca6f9b6bf54c75073b368df567a622d0",
        listOf(
            NativeFile("icudtl.dat", "9ae98c06cbb0ea43c5cd6b5725310c008c65e46072421a1118cb88e1de9a8b92"),
            NativeFile("skija.dll", "d2f54b3be1c3975c25b6c39d01018b7159d36de816c128a5d9e48568d1291d29"),
        ),
    ),
    MACOS_X64(
        "macos-x64", "54bd501d7da225b15a7aded416bfc7f33d360526a8af5dd20966864ea3805087",
        listOf(NativeFile("libskija.dylib", "16206b306db16f2d167b895c37f419e55e39872026ff4b6c5b6f3042ce6ea1ee")),
    ),
    MACOS_ARM64(
        "macos-arm64", "0010e077bfe8fec4adfa776eb85c47c91f04f07eec1123abc9b6ccb2ba7a1e20",
        listOf(NativeFile("libskija.dylib", "e07d8ff0985e624cd611670fcfdd37631ecebab54fc4f361f9629f16d6711341")),
    ),
    ;

    val jarUri: URI
        get() = URI.create("https://repo1.maven.org/maven2/io/github/humbleui/skija-$id/$SKIJA_VERSION/skija-$id-$SKIJA_VERSION.jar")

    val entryPrefix: String get() = "io/github/humbleui/skija/${id.replace('-', '/')}/"

    companion object {
        fun detect(osName: String, osArch: String): SkijaPlatform? {
            val os = osName.lowercase(Locale.ROOT)
            val system = when {
                os.startsWith("linux") -> "linux"
                os.startsWith("windows") -> "windows"
                os.startsWith("mac") || os.startsWith("darwin") -> "macos"
                else -> return null
            }
            val arch = when (osArch.lowercase(Locale.ROOT)) {
                "amd64", "x86_64" -> "x64"
                "aarch64", "arm64" -> "arm64"
                else -> return null
            }
            return entries.firstOrNull { it.id == "$system-$arch" }
        }
    }
}

internal object Sha256 {
    fun of(path: Path): String = Files.newInputStream(path).use(::of)

    fun of(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        return HexFormat.of().formatHex(digest.digest())
    }

    fun matches(path: Path, expected: String): Boolean =
        Files.isRegularFile(path) && of(path).equals(expected, ignoreCase = true)
}

internal class NativeVerificationException(message: String) : IOException(message)

internal enum class NativeSource(val label: String) { CACHE("cache"), DOWNLOAD("download") }

internal fun isNativeCacheValid(dir: Path, natives: List<NativeFile>): Boolean =
    natives.all { Sha256.matches(dir.resolve(it.name), it.sha256) }

internal class SkijaNativeInstaller(
    private val fetch: (URI, Path) -> Unit,
    private val retryDelaysMs: List<Long> = listOf(2_000L, 5_000L),
) {
    fun install(platform: SkijaPlatform, dir: Path): NativeSource {
        Files.createDirectories(dir)
        FileChannel.open(dir.resolve(LOCK_FILE), CREATE, WRITE).use { channel ->
            channel.lock().use {
                deleteLeftovers(dir)
                if (isNativeCacheValid(dir, platform.natives)) return NativeSource.CACHE
                downloadWithRetries(platform, dir)
                return NativeSource.DOWNLOAD
            }
        }
    }

    private fun deleteLeftovers(dir: Path) {
        Files.list(dir).use { files ->
            files.filter { it.fileName.toString().endsWith(PART_SUFFIX) }.forEach(Files::deleteIfExists)
        }
    }

    private fun downloadWithRetries(platform: SkijaPlatform, dir: Path) {
        var failure: IOException? = null
        for (attempt in 0..retryDelaysMs.size) {
            if (attempt > 0) Thread.sleep(retryDelaysMs[attempt - 1])
            try {
                downloadOnce(platform, dir)
                return
            } catch (error: IOException) {
                failure?.let(error::addSuppressed)
                failure = error
            }
        }
        throw checkNotNull(failure)
    }

    private fun downloadOnce(platform: SkijaPlatform, dir: Path) {
        val jar = Files.createTempFile(dir, "skija-${platform.id}-", PART_SUFFIX)
        try {
            fetch(platform.jarUri, jar)
            verify(jar, platform.jarSha256, "skija-${platform.id}-$SKIJA_VERSION.jar")
            ZipFile(jar.toFile()).use { zip ->
                platform.natives.forEach { extract(zip, platform.entryPrefix + it.name, it, dir) }
            }
        } finally {
            Files.deleteIfExists(jar)
        }
    }

    private fun extract(zip: ZipFile, entryName: String, native: NativeFile, dir: Path) {
        val entry = zip.getEntry(entryName) ?: throw NativeVerificationException("$entryName missing from skija jar")
        val temp = Files.createTempFile(dir, native.name + "-", PART_SUFFIX)
        try {
            zip.getInputStream(entry).use { Files.copy(it, temp, REPLACE_EXISTING) }
            verify(temp, native.sha256, native.name)
            Files.move(temp, dir.resolve(native.name), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun verify(path: Path, expected: String, label: String) {
        val actual = Sha256.of(path)
        if (!actual.equals(expected, ignoreCase = true)) {
            throw NativeVerificationException("sha-256 mismatch for $label: expected $expected, got $actual")
        }
    }

    private companion object {
        const val LOCK_FILE = ".lock"
        const val PART_SUFFIX = ".part"
    }
}
