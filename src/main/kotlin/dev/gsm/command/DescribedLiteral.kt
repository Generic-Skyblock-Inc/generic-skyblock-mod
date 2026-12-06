package dev.gsm.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.Message
import com.mojang.brigadier.RedirectModifier
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.mojang.brigadier.tree.CommandNode
import com.mojang.brigadier.tree.LiteralCommandNode
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.function.Predicate

internal class CommandDescription(val text: String) : Message {
    override fun getString(): String = text
}

internal fun literal(name: String, description: String): LiteralArgumentBuilder<FabricClientCommandSource> =
    DescribedLiteralBuilder(name, description)

internal class DescribedLiteralBuilder(
    name: String,
    private val description: String,
) : LiteralArgumentBuilder<FabricClientCommandSource>(name) {
    override fun build(): LiteralCommandNode<FabricClientCommandSource> {
        val ownCommand = command
        val runsAlone = ownCommand != null
        val fallback = CommandHelp.showUsage.takeIf { arguments.isNotEmpty() }
        val node = DescribedLiteralNode(
            literal, description, runsAlone, ownCommand ?: fallback, requirement, redirect, redirectModifier, isFork,
        )
        arguments.forEach(node::addChild)
        return node
    }
}

internal class DescribedLiteralNode(
    literal: String,
    val description: String,
    val runsAlone: Boolean,
    command: Command<FabricClientCommandSource>?,
    requirement: Predicate<FabricClientCommandSource>,
    redirect: CommandNode<FabricClientCommandSource>?,
    modifier: RedirectModifier<FabricClientCommandSource>?,
    forks: Boolean,
) : LiteralCommandNode<FabricClientCommandSource>(literal, command, requirement, redirect, modifier, forks) {
    override fun listSuggestions(
        context: CommandContext<FabricClientCommandSource>,
        builder: SuggestionsBuilder,
    ): CompletableFuture<Suggestions> =
        if (literal.lowercase(Locale.ROOT).startsWith(builder.remainingLowerCase)) {
            builder.suggest(literal, CommandDescription(description)).buildFuture()
        } else {
            Suggestions.empty()
        }

    override fun createBuilder(): LiteralArgumentBuilder<FabricClientCommandSource> {
        val builder = DescribedLiteralBuilder(literal, description)
        builder.requires(requirement)
        builder.forward(redirect, redirectModifier, isFork)
        if (runsAlone) builder.executes(command)
        return builder
    }
}
