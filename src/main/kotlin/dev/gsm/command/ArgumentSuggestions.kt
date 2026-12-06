package dev.gsm.command

import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import dev.gsm.features.general.profileviewer.ProfileNames
import net.minecraft.client.Minecraft
import java.util.concurrent.CompletableFuture

internal object ArgumentSuggestions {
    const val MAX_SUGGESTIONS = 100

    fun onlinePlayers(): List<String> = Minecraft.getInstance().connection?.onlinePlayers
        ?.map { it.profile.name() }?.filter(ProfileNames::valid)?.sorted().orEmpty()

    fun containing(candidates: Iterable<String>, builder: SuggestionsBuilder): CompletableFuture<Suggestions> {
        val typed = builder.remainingLowerCase
        candidates.asSequence().filter { typed in it.lowercase() }.take(MAX_SUGGESTIONS).forEach(builder::suggest)
        return builder.buildFuture()
    }
}
