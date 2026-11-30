package dev.gsm.features.slayers

import dev.gsm.util.SortedMapStore
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.nio.file.Path

internal class SlayerTimesStore(path: Path) {
    private val data = SortedMapStore(
        path, "gsm-slayer-times-", MapSerializer(String.serializer(), Long.serializer()), Map<String, Map<String, Long>>::isEmpty,
    )

    fun load(): Map<String, Map<String, Long>> = data.load().mapValues { (_, times) -> times.filterValues { it > 0 } }

    fun save(bests: Map<String, Map<String, Long>>) = data.save(bests.mapValues { (_, times) -> times.toSortedMap() })
}
