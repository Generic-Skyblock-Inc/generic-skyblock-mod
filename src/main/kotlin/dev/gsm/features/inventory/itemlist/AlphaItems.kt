package dev.gsm.features.inventory.itemlist

import dev.gsm.core.hypixel.HypixelServer
import dev.gsm.core.repo.NeuItem
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.repo.WikiCategory
import net.minecraft.client.Minecraft
import java.net.URI

internal object AlphaItems {
    private class Match(val index: NeuRepoIndex, val categories: List<WikiCategory?>, val ids: Set<String>)

    private var last: Match? = null

    fun hiddenOnThisServer(index: NeuRepoIndex): Set<String> =
        if (HypixelServer.isAlpha(Minecraft.getInstance().currentServer?.ip)) emptySet() else ids(index)

    private fun ids(index: NeuRepoIndex): Set<String> {
        val categories = NeuRepo.alphaCategories.map { it.value }
        last?.takeIf { it.index === index && it.categories.zip(categories).all { (a, b) -> a === b } }?.let { return it.ids }
        val titles = categories.flatMap { it?.titles.orEmpty() }.toSet()
        return matching(index.items.values, titles).also { last = Match(index, categories, it) }
    }

    fun matching(items: Collection<NeuItem>, wikiTitles: Set<String>): Set<String> {
        if (wikiTitles.isEmpty()) return emptySet()
        return items.filter { item -> item.wikiPage?.let(::pageTitle) in wikiTitles }.mapTo(HashSet()) { it.id }
    }

    fun pageTitle(page: URI): String? = page.path?.substringAfter("/w/", "")?.takeIf(String::isNotEmpty)?.replace('_', ' ')
}
