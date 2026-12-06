package dev.gsm.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.mojang.brigadier.tree.ArgumentCommandNode
import com.mojang.brigadier.tree.CommandNode
import dev.gsm.util.ClientFeedback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import java.util.Locale
import java.util.concurrent.CompletableFuture

internal object CommandHelp {
    private const val COMMAND_ARGUMENT = "command"
    private const val ROOT_HINT = "click a command to type it, /gsm help <command> shows its subcommands"

    data class Entry(val usage: String, val description: String, val prefill: String)

    val showUsage = Command<FabricClientCommandSource> { context ->
        show(context, context.nodes.map { it.node })
    }

    fun command(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("help", "shows what every gsm command does")
        .executes { context -> show(context, listOf(root(context))) }
        .then(argument(COMMAND_ARGUMENT, StringArgumentType.greedyString())
            .suggests { context, builder -> suggest(root(context), builder) }
            .executes { context ->
                val typed = StringArgumentType.getString(context, COMMAND_ARGUMENT)
                val path = resolve(root(context), words(typed))
                if (path == null) {
                    context.source.sendError(ClientFeedback.chatError("no command /${root(context).name} ${typed.trim()}"))
                    return@executes 0
                }
                show(context, path)
            })

    fun entries(path: List<CommandNode<FabricClientCommandSource>>): List<Entry> {
        val node = path.last()
        val parents = path.dropLast(1)
        val subcommands = node.children.filterIsInstance<DescribedLiteralNode>().sortedBy { it.literal }
        return listOf(entry(parents, node)) + subcommands.map { entry(path, it) }
    }

    fun resolve(
        root: CommandNode<FabricClientCommandSource>,
        words: List<String>,
    ): List<CommandNode<FabricClientCommandSource>>? {
        val path = mutableListOf(root)
        for (word in words) {
            val child = path.last().getChild(word.lowercase(Locale.ROOT)) as? DescribedLiteralNode ?: return null
            path += child
        }
        return path
    }

    fun suggest(root: CommandNode<FabricClientCommandSource>, builder: SuggestionsBuilder): CompletableFuture<Suggestions> {
        val typed = builder.remaining
        val partial = typed.substringAfterLast(' ')
        val parent = resolve(root, words(typed.dropLast(partial.length)))?.last() ?: return Suggestions.empty()
        val offset = builder.createOffset(builder.start + typed.length - partial.length)
        for (child in parent.children) {
            if (child is DescribedLiteralNode && child.literal.startsWith(partial.lowercase(Locale.ROOT))) {
                offset.suggest(child.literal, CommandDescription(child.description))
            }
        }
        return offset.buildFuture()
    }

    private fun show(context: CommandContext<FabricClientCommandSource>, path: List<CommandNode<FabricClientCommandSource>>): Int {
        val entries = entries(path)
        for (entry in entries) {
            context.source.sendFeedback(ClientFeedback.commandHelp(entry.usage, entry.description, entry.prefill))
        }
        if (path.size == 1) context.source.sendFeedback(ClientFeedback.chatMessage(ROOT_HINT))
        return entries.size
    }

    private fun root(context: CommandContext<FabricClientCommandSource>): CommandNode<FabricClientCommandSource> =
        context.nodes.first().node

    private fun words(typed: String): List<String> = typed.split(' ').filter(String::isNotEmpty)

    private fun entry(parents: List<CommandNode<FabricClientCommandSource>>, node: CommandNode<FabricClientCommandSource>): Entry {
        val typedPath = (parents + node).joinToString(" ", "/") { it.name }
        val prefill = if (node.children.isEmpty()) typedPath else "$typedPath "
        return Entry(typedPath + arguments(node), (node as? DescribedLiteralNode)?.description.orEmpty(), prefill)
    }

    private fun arguments(node: CommandNode<FabricClientCommandSource>): String {
        val arguments = node.children.filterIsInstance<ArgumentCommandNode<FabricClientCommandSource, *>>()
        if (arguments.isEmpty()) return ""
        val usage = arguments.joinToString("|") { it.usageText + arguments(it) }
        val choice = if (arguments.size == 1) usage else "($usage)"
        return if (runsAlone(node)) " [$choice]" else " $choice"
    }

    private fun runsAlone(node: CommandNode<FabricClientCommandSource>): Boolean =
        if (node is DescribedLiteralNode) node.runsAlone else node.command != null
}
