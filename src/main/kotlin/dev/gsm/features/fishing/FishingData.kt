package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.features.inventory.StorageProfileSelector
import dev.gsm.util.SortedMapStore
import kotlinx.serialization.Serializable
import net.minecraft.client.Minecraft
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

@Serializable
internal class CatchCounter(
    var since: Int = 0,
    var lastAt: Long? = null,
    val history: MutableList<Int> = mutableListOf(),
) {
    val average: Int? get() = history.takeIf { it.isNotEmpty() }?.average()?.toInt()

    fun miss() {
        since++
    }

    fun caught(at: Long): Int {
        val took = since + 1
        history.add(0, took)
        while (history.size > HISTORY_SIZE) history.removeAt(history.lastIndex)
        since = 0
        lastAt = at
        return took
    }

    private companion object {
        const val HISTORY_SIZE = 100
    }
}

@Serializable
internal class DropCounter(var count: Int = 0, var since: Int = 0, var lastAt: Long? = null) {
    fun sourceCaught(quantity: Int) {
        since += quantity
    }

    fun dropped(at: Long): Int {
        val took = since
        count++
        since = 0
        lastAt = at
        return took
    }

    fun reset() {
        count = 0
        since = 0
        lastAt = null
    }
}

@Serializable
internal class AreaCounts(
    val creatures: MutableMap<String, CatchCounter> = mutableMapOf(),
    val drops: MutableMap<String, DropCounter> = mutableMapOf(),
)

@Serializable
internal class TreasureCounts(var good: Int = 0, var great: Int = 0, var outstanding: Int = 0, var musical: Int = 0) {
    val total: Int get() = good + great + outstanding + musical
    val rngMeterPercent: Double get() = (outstanding / 10_000.0 + great / 100_000.0 + good / 1_000_000.0) * 100

    fun record(tier: TreasureTier) {
        when (tier) {
            TreasureTier.GOOD -> good++
            TreasureTier.GREAT -> great++
            TreasureTier.OUTSTANDING -> outstanding++
            TreasureTier.MUSICAL -> musical++
        }
    }

    fun reset() {
        good = 0
        great = 0
        outstanding = 0
        musical = 0
    }
}

@Serializable
internal class MagmaCoreCounts(var creatures: Int = 0, var cores: Int = 0, var elapsedMs: Long = 0) {
    fun reset() {
        creatures = 0
        cores = 0
        elapsedMs = 0
    }
}

@Serializable
internal class DiceCounts(
    var rolls: Int = 0,
    var sixes: Int = 0,
    var sevens: Int = 0,
    var profit: Double = 0.0,
) {
    fun reset() {
        rolls = 0
        sixes = 0
        sevens = 0
        profit = 0.0
    }
}

@Serializable
internal class DiceTotals(val archfiend: DiceCounts = DiceCounts(), val highClass: DiceCounts = DiceCounts())

@Serializable
internal class PersonalBest(var amount: Int = 0, var at: Long? = null)

@Serializable
internal class FishingProfileData(
    val areas: MutableMap<String, AreaCounts> = mutableMapOf(),
    val treasure: TreasureCounts = TreasureCounts(),
    val treasureDye: DropCounter = DropCounter(),
    val magmaCore: MagmaCoreCounts = MagmaCoreCounts(),
    val dice: DiceTotals = DiceTotals(),
    val records: MutableMap<String, PersonalBest> = mutableMapOf(),
    var baitSackEnabled: Boolean? = null,
)

internal class FishingDataStore(path: Path) :
    SortedMapStore<FishingProfileData>(path, "gsm-fishing-data-", FishingProfileData.serializer(), Map<*, *>::isEmpty) {
    override fun save(value: Map<String, FishingProfileData>) =
        super.save(value.filterValues { !it.isEmpty() })

    private fun FishingProfileData.isEmpty(): Boolean =
        baitSackEnabled == null && records.isEmpty() && areas.values.all { it.creatures.isEmpty() && it.drops.isEmpty() } &&
            treasure.run { good == 0 && great == 0 && outstanding == 0 && musical == 0 } &&
            treasureDye.run { count == 0 && since == 0 && lastAt == null } &&
            magmaCore.run { creatures == 0 && cores == 0 && elapsedMs == 0L } &&
            dice.archfiend.isEmpty() && dice.highClass.isEmpty()

    private fun DiceCounts.isEmpty(): Boolean = rolls == 0 && sixes == 0 && sevens == 0 && profit == 0.0
}

internal object FishingProfiles {
    private val logger = LoggerFactory.getLogger("GSM Fishing Data")
    private val store by lazy { FishingDataStore(GsmPaths.default.run { resolveFile(fishingDataFile) }) }
    private val selector = StorageProfileSelector()
    private var profile: String? = null
    private var stored: MutableMap<String, FishingProfileData>? = null
    private var loadFailed = false

    init {
        GsmMod.events.subscribe<ChatMessageEvent> { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) selector.chat(event.plain)?.let { profile = it }
        }
        GsmMod.events.subscribe<TabListUpdateEvent> { event -> selector.tab(event.lines)?.let { profile = it } }
        GsmMod.events.subscribe<WorldChangeEvent> { selector.worldChanged() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            selector.worldChanged()
            profile = null
            loadFailed = false
        }
    }

    fun current(): FishingProfileData? {
        val name = profile ?: selector.tab(GsmMod.skyBlock.tabLines)?.also { profile = it } ?: return null
        val player = Minecraft.getInstance().player ?: return null
        val profiles = loadStored() ?: return null
        return profiles.getOrPut("${player.uuid}/$name") { FishingProfileData() }
    }

    fun save() {
        saveLoaded()
    }

    fun saveLoaded(): Boolean {
        val profiles = stored ?: return false
        return try {
            store.save(profiles)
            true
        } catch (error: IOException) {
            logger.warn("Could not save fishing data", error)
            false
        }
    }

    private fun loadStored(): MutableMap<String, FishingProfileData>? {
        stored?.let { return it }
        if (loadFailed) return null
        return try {
            store.load().toMutableMap().also { stored = it }
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            loadFailed = true
            logger.warn("Could not read fishing data", error)
            null
        }
    }
}
