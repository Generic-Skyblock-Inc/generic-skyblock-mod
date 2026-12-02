package dev.gsm.features.general

import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import dev.gsm.GsmMod
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.features.general.profileviewer.ProfileNames
import kotlinx.serialization.Serializable
import net.minecraft.client.Minecraft
import java.util.concurrent.CompletableFuture

@GsmFeature
internal object CommandCompletions : Feature(
    "command_completions", "Command Completions", "tab completes /warp, /pv, /visit and /gfs", Category.CHAT, defaultEnabled = true,
) {
    private val warpRepo by lazy { SkyHanniRepo.constant("Warps", CommandCompletionsLogic::parseWarps) }
    private var itemIdsFrom: NeuRepoIndex? = null
    private var itemIds: List<String> = emptyList()

    @JvmStatic
    fun withExtras(server: CompletableFuture<Suggestions>, input: String, cursor: Int): CompletableFuture<Suggestions> {
        if (!enabled || !GsmMod.skyBlock.onHypixel || cursor !in 0..input.length) return server
        val typed = input.substring(0, cursor)
        val request = CommandCompletionsLogic.request(typed) ?: return server
        val candidates = CommandCompletionsLogic.matching(candidates(request.source), request.partial)
        if (candidates.isEmpty()) return server
        val builder = SuggestionsBuilder(typed, request.start)
        candidates.forEach(builder::suggest)
        val extras = builder.build()
        return server.thenApply { Suggestions.merge(input, listOf(it, extras)) }
    }

    private fun candidates(source: CompletionSource): List<String> = when (source) {
        CompletionSource.WARPS -> warpRepo.value ?: CommandCompletionsLogic.fallbackWarps
        CompletionSource.PLAYERS -> Minecraft.getInstance().connection?.onlinePlayers
            ?.map { it.profile.name() }?.filter(ProfileNames::valid)?.sorted().orEmpty()
        CompletionSource.ITEM_IDS -> itemIds()
    }

    private fun itemIds(): List<String> {
        val index = NeuRepo.index ?: return emptyList()
        if (index !== itemIdsFrom) {
            itemIds = CommandCompletionsLogic.itemIds(index.items.keys)
            itemIdsFrom = index
        }
        return itemIds
    }
}

internal enum class CompletionSource { WARPS, PLAYERS, ITEM_IDS }

internal object CommandCompletionsLogic {
    data class Request(val source: CompletionSource, val start: Int, val partial: String)

    private data class Rule(val path: List<String>, val source: CompletionSource)

    @Serializable
    private data class WarpsFile(val warpCommands: List<String> = emptyList())

    private val rules = listOf(
        Rule(listOf("warp"), CompletionSource.WARPS),
        Rule(listOf("pv"), CompletionSource.PLAYERS),
        Rule(listOf("visit"), CompletionSource.PLAYERS),
        Rule(listOf("p", "invite"), CompletionSource.PLAYERS),
        Rule(listOf("party", "invite"), CompletionSource.PLAYERS),
        Rule(listOf("gfs"), CompletionSource.ITEM_IDS),
        Rule(listOf("viewrecipe"), CompletionSource.ITEM_IDS),
    )
    private val plainItemId = Regex("[A-Z0-9_:]+")

    val fallbackWarps = listOf(
        "arachne", "barn", "base", "camp", "carnival", "castle", "crimson", "crypt", "crystals", "da", "deep", "desert",
        "dhub", "dragon", "dungeon_hub", "dwarves", "elizabeth", "end", "forge", "galatea", "garden", "gold", "home",
        "howl", "hub", "island", "isle", "jungle", "kuudra", "mines", "museum", "nest", "nether", "park", "rift",
        "smold", "spider", "taylor", "tomb", "trapper", "trees", "void", "wiz", "wizard",
    )

    const val MAX_SUGGESTIONS = 100

    fun request(typed: String): Request? {
        if (!typed.startsWith("/")) return null
        val body = typed.substring(1)
        val words = body.split(' ')
        if (words.size < 2) return null
        val partial = words.last()
        val path = words.dropLast(1).map(String::lowercase)
        val rule = rules.firstOrNull { it.path == path } ?: return null
        return Request(rule.source, typed.length - partial.length, partial)
    }

    fun matching(candidates: List<String>, partial: String): List<String> =
        candidates.asSequence().filter { it.startsWith(partial, ignoreCase = true) }.distinct().take(MAX_SUGGESTIONS).toList()

    fun itemIds(ids: Collection<String>): List<String> = ids.filter(plainItemId::matches).sorted()

    fun parseWarps(json: String): List<String> =
        SkyHanniRepo.json.decodeFromString(WarpsFile.serializer(), json).warpCommands.filter(String::isNotBlank).distinct().sorted()
}
