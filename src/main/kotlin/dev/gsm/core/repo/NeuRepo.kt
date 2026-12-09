package dev.gsm.core.repo

object NeuRepo {
    private const val ARCHIVE_URL = "https://codeload.github.com/NotEnoughUpdates/NotEnoughUpdates-REPO/zip/refs/heads/master"
    private const val HYPIXEL_RESOURCES_URL = "https://api.hypixel.net/v2/resources/skyblock"
    private const val WIKI_URL = "https://hypixelskyblock.minecraft.wiki"

    val source = NeuRepoSource(ARCHIVE_URL) { repoSourceDir { neuRepoDir } }

    private val hypixelResources = RepoData(HYPIXEL_RESOURCES_URL) { repoSourceDir { hypixelRepoDir } }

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

    private val wiki = RepoData(WIKI_URL) { repoSourceDir { wikiRepoDir } }

    val alphaCategories = listOf(
        wikiCategory("Alpha Hypixel Network Exclusive Content", "alpha-exclusive.json"),
        wikiCategory("Alpha Hypixel Network", "alpha-current.json"),
    )

    val index: NeuRepoIndex? get() = source.index

    private fun wikiCategory(name: String, cacheFile: String) = wiki.file(
        "api.php",
        WikiCategory::parse,
        CompactCache(cacheFile, WikiCategory::toCache, WikiCategory::fromCache),
        mapOf(
            "action" to "query", "list" to "categorymembers", "cmtitle" to "Category:$name",
            "cmnamespace" to "0", "cmlimit" to "max", "format" to "json",
        ),
    )

    fun close() {
        source.close()
        hypixelResources.close()
        wiki.close()
    }
}
