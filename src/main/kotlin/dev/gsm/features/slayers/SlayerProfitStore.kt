package dev.gsm.features.slayers

import dev.gsm.features.slayers.SlayerProfitLogic.Tally
import dev.gsm.util.SortedMapStore
import java.nio.file.Path

internal class SlayerProfitStore(path: Path) :
    SortedMapStore<Tally>(path, "gsm-slayer-profit-", Tally.serializer(), Map<String, Tally>::isEmpty)
