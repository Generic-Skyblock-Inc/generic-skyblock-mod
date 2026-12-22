package dev.gsm.features.settings

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.fabricmc.loader.api.FabricLoader
import java.io.InputStream
import java.net.URI

private const val RELEASE_PAGE_PREFIX = "https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod/"
internal const val MAX_METADATA_BYTES = 512 * 1024

internal val updatesManagedByLoader: Boolean
    get() = (FabricLoader.getInstance().objectShare.get("hotreload:updates") as? Collection<*>)?.contains("gsm") == true

internal fun isReleaseUrl(url: String) = url.startsWith(RELEASE_PAGE_PREFIX) && runCatching { URI.create(url) }.isSuccess

internal fun readMetadata(input: InputStream): String {
    val bytes = input.readNBytes(MAX_METADATA_BYTES + 1)
    check(bytes.size <= MAX_METADATA_BYTES) { "Update metadata exceeds size limit" }
    return bytes.toString(Charsets.UTF_8)
}

internal data class UpdateNotice(val message: String, val page: String? = null, val label: String = "open release")

@Serializable
internal data class ReleaseArtifact(val downloadUrl: String, val sha256: String? = null)

@Serializable
internal data class GitHubAsset(
    val name: String,
    @SerialName("browser_download_url") val downloadUrl: String,
    val digest: String? = null,
) {
    fun isJarFor(mc: String) = name.startsWith("gsm-$mc-") && name.endsWith(".jar") && isReleaseUrl(downloadUrl)
}

@Serializable
internal data class Release(
    @SerialName("tag_name") val tag: String,
    @SerialName("html_url") val page: String,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAsset> = emptyList(),
    val artifact: ReleaseArtifact? = null,
)
