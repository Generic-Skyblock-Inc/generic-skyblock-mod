package dev.gsm.features.dungeons.tracker

import dev.gsm.features.dungeons.DungeonFloor
import dev.gsm.util.JsonStore
import kotlinx.serialization.Serializable
import java.nio.file.Path

@Serializable
internal data class TrackedLoot(val name: String, val id: String? = null, val count: Int = 1, val coins: Double? = null)

@Serializable
internal data class TrackedChest(
    val type: String,
    val openedAt: Long,
    val cost: Double,
    val loot: List<TrackedLoot>,
    val costEstimated: Boolean = false,
)

@Serializable
internal data class MeterSelection(val item: String, val itemId: String, val required: Int)

@Serializable
internal data class MeterShare(val item: String, val itemId: String, val score: Int, val required: Int) {
    val fraction: Double get() = score.toDouble() / required
}

@Serializable
internal data class TrackedRun(
    val floor: DungeonFloor,
    val startedAt: Long,
    val endedAt: Long,
    val score: Int,
    val grade: String,
    val completed: Boolean,
    val chests: List<TrackedChest> = emptyList(),
    val meter: MeterShare? = null,
) {
    val durationMs: Long get() = endedAt - startedAt
}

@Serializable
internal data class RunTrackerData(
    val runs: List<TrackedRun> = emptyList(),
    val meters: Map<DungeonFloor, MeterSelection> = emptyMap(),
)

internal class RunTrackerStore(path: Path) : JsonStore<RunTrackerData>(
    path, "gsm-dungeon-runs-", RunTrackerData.serializer(), RunTrackerData(), { it.runs.isEmpty() && it.meters.isEmpty() },
)
