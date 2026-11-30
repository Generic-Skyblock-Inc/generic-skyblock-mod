package dev.gsm.features.farming

import dev.gsm.features.overlay.StorageProfileSelector
import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

@Serializable
internal data class VisitorStats(
    val accepted: Int = 0,
    val denied: Int = 0,
    val copper: Long = 0,
    val farmingXp: Double = 0.0,
    val gardenXp: Long = 0,
    val bits: Long = 0,
    val mithrilPowder: Long = 0,
    val gemstonePowder: Long = 0,
    val rarities: Map<String, Int> = emptyMap(),
    val drops: Map<String, Long> = emptyMap(),
)

@Serializable
internal data class PestProfitStats(
    val kills: Map<String, Long> = emptyMap(),
    val drops: Map<String, Long> = emptyMap(),
    val sprays: Map<String, Long> = emptyMap(),
)

@Serializable
internal data class BlockSpot(val x: Int, val y: Int, val z: Int)

@Serializable
internal data class GardenProfileData(
    val visitors: VisitorStats = VisitorStats(),
    val composterUpgrades: Map<String, Int> = emptyMap(),
    val greenhouseNextStageAt: Long? = null,
    val pestProfit: PestProfitStats = PestProfitStats(),
    val gardenExperience: Long? = null,
    val cropStartLocations: Map<String, BlockSpot> = emptyMap(),
    val cropsPerHour: Map<String, Double> = emptyMap(),
)

internal class GardenProfileFile(private val path: Path) {
    fun load(): Map<String, GardenProfileData> = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString<Map<String, GardenProfileData>>(content)
    }.orEmpty()

    fun save(profiles: Map<String, GardenProfileData>) {
        JsonFiles.writeAtomic(path, "gsm-garden-", JsonFiles.prettyJson.encodeToString(profiles.toSortedMap()))
    }
}

internal object GardenProfileStore {
    private val logger = LoggerFactory.getLogger("GSM Garden Store")
    private val file by lazy { GardenProfileFile(FabricLoader.getInstance().configDir.resolve("gsm/garden.json")) }
    private val selector = StorageProfileSelector()
    private var profile: String? = null
    private var profiles: MutableMap<String, GardenProfileData>? = null

    val profileName: String? get() = profile

    fun observeTab(lines: List<String>) {
        selector.tab(lines)?.let { profile = it }
    }

    fun observeChat(line: String) {
        selector.chat(line)?.let { profile = it }
    }

    fun worldChanged() = selector.worldChanged()

    fun current(): GardenProfileData? {
        val key = key() ?: return null
        return loaded()?.get(key) ?: GardenProfileData()
    }

    fun update(change: (GardenProfileData) -> GardenProfileData) {
        val key = key() ?: return
        val stored = loaded() ?: return
        val next = change(stored[key] ?: GardenProfileData())
        if (stored[key] == next) return
        stored[key] = next
        try {
            file.save(stored)
        } catch (error: IOException) {
            logger.warn("Could not save garden data", error)
        }
    }

    private fun key(): String? {
        val name = profile ?: return null
        val player = Minecraft.getInstance().player ?: return null
        return "${player.uuid}/$name"
    }

    private fun loaded(): MutableMap<String, GardenProfileData>? {
        profiles?.let { return it }
        return try {
            file.load().toMutableMap().also { profiles = it }
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read garden data", error)
            null
        }
    }
}
