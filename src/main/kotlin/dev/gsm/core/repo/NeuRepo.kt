package dev.gsm.core.repo

import dev.gsm.core.net.GsmBackendUrl

object NeuRepo {
    private const val ARCHIVE_URL = "https://codeload.github.com/NotEnoughUpdates/NotEnoughUpdates-REPO/zip/refs/heads/master"
    private const val HYPIXEL_RESOURCES_URL = "https://api.hypixel.net/v2/resources/skyblock"
    private const val SKYHELPER_PRICES_URL = "https://raw.githubusercontent.com/SkyHelperBot/Prices/main"
    private const val NETWORTH_PRICE_AGE_MILLIS = 15 * 60_000L
    private const val AVERAGE_LISTING_AGE_MILLIS = 60 * 60_000L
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

    val hypixelItemUpgrades = hypixelResources.file(
        "items",
        HypixelItemUpgrades::parse,
        CompactCache("hypixel-item-upgrades.json", HypixelItemUpgrades::toCache, HypixelItemUpgrades::parse),
    )

    val hypixelSkills = hypixelResources.file(
        "skills",
        HypixelSkills::parse,
        CompactCache("hypixel-skills.json", HypixelSkills::toCache, HypixelSkills::parse),
    )

    private val skyHelper = RepoData(SKYHELPER_PRICES_URL) { repoSourceDir { skyHelperRepoDir } }

    val networthPrices = skyHelper.file(
        "pricesV2.json",
        NetworthPrices::parse,
        CompactCache("networth-prices.json", NetworthPrices::toCache, NetworthPrices::parse),
        maxAgeMillis = NETWORTH_PRICE_AGE_MILLIS,
    )

    private val gsmPrices = RepoData("${GsmBackendUrl.resolve()}/api/prices") { repoSourceDir { gsmPriceDir } }

    val averageListings = gsmPrices.file(
        "averagebin",
        NetworthPrices::parse,
        CompactCache("average-listings.json", NetworthPrices::toCache, NetworthPrices::parse),
        maxAgeMillis = AVERAGE_LISTING_AGE_MILLIS,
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
        skyHelper.close()
        gsmPrices.close()
        wiki.close()
    }
}
