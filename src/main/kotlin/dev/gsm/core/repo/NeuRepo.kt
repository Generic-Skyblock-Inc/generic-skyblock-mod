package dev.gsm.core.repo

import net.fabricmc.loader.api.FabricLoader

object NeuRepo {
    private const val ARCHIVE_URL = "https://codeload.github.com/NotEnoughUpdates/NotEnoughUpdates-REPO/zip/refs/heads/master"
    private const val HYPIXEL_RESOURCES_URL = "https://api.hypixel.net/v2/resources/skyblock"

    private val cacheDir get() = FabricLoader.getInstance().configDir.resolve("gsm/repo")

    val source = NeuRepoSource(ARCHIVE_URL) { cacheDir }

    private val hypixelResources = RepoData(HYPIXEL_RESOURCES_URL) { cacheDir.resolve("hypixel") }

    val npcSellPrices = hypixelResources.file("items", NpcSellPrices::parse)

    val index: NeuRepoIndex? get() = source.index

    fun close() {
        source.close()
        hypixelResources.close()
    }
}
