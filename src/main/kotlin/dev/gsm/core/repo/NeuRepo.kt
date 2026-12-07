package dev.gsm.core.repo

object NeuRepo {
    private const val ARCHIVE_URL = "https://codeload.github.com/NotEnoughUpdates/NotEnoughUpdates-REPO/zip/refs/heads/master"
    private const val HYPIXEL_RESOURCES_URL = "https://api.hypixel.net/v2/resources/skyblock"

    val source = NeuRepoSource(ARCHIVE_URL) { repoCacheDir }

    private val hypixelResources = RepoData(HYPIXEL_RESOURCES_URL) { repoCacheDir.resolve("hypixel") }

    val npcSellPrices = hypixelResources.file(
        "items",
        NpcSellPrices::parse,
        CompactCache("npc-sell-prices.json", NpcSellPrices::toCache, NpcSellPrices::fromCache),
    )

    val hypixelItemMeta = hypixelResources.file(
        "items",
        HypixelItemMeta::parse,
        CompactCache("hypixel-item-meta.json", HypixelItemMeta::toCache, HypixelItemMeta::fromCache),
    )

    val index: NeuRepoIndex? get() = source.index

    fun close() {
        source.close()
        hypixelResources.close()
    }
}
