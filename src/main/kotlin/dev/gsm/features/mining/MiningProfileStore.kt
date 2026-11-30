package dev.gsm.features.mining

import dev.gsm.features.overlay.StorageProfileSelector
import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

@Serializable
internal data class MiningProfileData(
    val hotmPresets: Map<String, List<String>> = emptyMap(),
    val activeHotmPreset: String? = null,
    val kingsVisited: List<String> = emptyList(),
)

internal class MiningProfileFile(private val path: Path) {
    fun load(): Map<String, MiningProfileData> = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString<Map<String, MiningProfileData>>(content)
    }.orEmpty()

    fun save(profiles: Map<String, MiningProfileData>) {
        JsonFiles.writeAtomic(path, "gsm-mining-profiles-", JsonFiles.prettyJson.encodeToString<Map<String, MiningProfileData>>(profiles.toSortedMap()))
    }
}

internal object MiningProfileStore {
    private val logger = LoggerFactory.getLogger("GSM Mining Profiles")
    private val file by lazy { MiningProfileFile(FabricLoader.getInstance().configDir.resolve("gsm/mining-profiles.json")) }
    private val selector = StorageProfileSelector()
    private var profile: String? = null
    private var profiles: MutableMap<String, MiningProfileData>? = null
    private var unreadable = false

    val profileName: String? get() = profile

    fun observeTab(lines: List<String>) {
        selector.tab(lines)?.let { profile = it }
    }

    fun observeChat(line: String) {
        selector.chat(line)?.let { profile = it }
    }

    fun worldChanged() = selector.worldChanged()

    fun disconnected() {
        selector.worldChanged()
        profile = null
    }

    fun current(): MiningProfileData? {
        val key = key() ?: return null
        return loaded()?.let { it[key] ?: MiningProfileData() }
    }

    fun update(change: (MiningProfileData) -> MiningProfileData): Boolean {
        val key = key() ?: return false
        val stored = loaded() ?: return false
        val next = change(stored[key] ?: MiningProfileData())
        if (stored[key] == next) return true
        stored[key] = next
        try {
            file.save(stored)
        } catch (error: IOException) {
            logger.warn("Could not save mining profile data", error)
        }
        return true
    }

    private fun key(): String? {
        val name = profile ?: return null
        val player = Minecraft.getInstance().player ?: return null
        return "${player.uuid}/$name"
    }

    private fun loaded(): MutableMap<String, MiningProfileData>? {
        profiles?.let { return it }
        if (unreadable) return null
        return try {
            file.load().toMutableMap().also { profiles = it }
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read mining profile data, not saving it this session", error)
            unreadable = true
            null
        }
    }
}
