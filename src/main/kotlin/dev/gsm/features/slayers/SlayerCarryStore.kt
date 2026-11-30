package dev.gsm.features.slayers

import dev.gsm.util.JsonStore
import kotlinx.serialization.builtins.ListSerializer
import java.nio.file.Path

internal class SlayerCarryStore(path: Path) {
    private val data = JsonStore<List<CarryClient>>(
        path, "gsm-slayer-carries-", ListSerializer(CarryClient.serializer()), emptyList(), List<CarryClient>::isEmpty,
    )

    fun load(): List<CarryClient> = data.load().filter { it.name.isNotBlank() && it.requested > 0 }

    fun save(clients: List<CarryClient>) = data.save(clients)
}
