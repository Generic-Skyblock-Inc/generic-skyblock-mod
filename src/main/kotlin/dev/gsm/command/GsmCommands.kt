package dev.gsm.command

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.exceptions.CommandSyntaxException
import com.mojang.brigadier.suggestion.Suggestions
import dev.gsm.GeneratedGsmRegistry
import dev.gsm.GsmMod
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.chat.Reparty
import dev.gsm.features.general.CommandAliases
import dev.gsm.features.general.Shortcuts
import dev.gsm.features.render.RouteStep
import dev.gsm.features.render.Waypoints
import dev.gsm.features.render.WaypointFormat
import dev.gsm.features.render.WaypointParser
import dev.gsm.ui.GsmUiBridge
import dev.gsm.util.ClientFeedback
import dev.gsm.util.SkyBlockCalculator
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.core.BlockPos
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer

object GsmCommands {
    private val logger = LoggerFactory.getLogger(GsmCommands::class.java)
    private val playerName = Regex("[A-Za-z0-9_]{1,16}")
    private val priceSeparators = Regex("[^a-z0-9]+")

    fun register(reloadConfig: () -> Exception?) {
        ClientCommandRegistrationCallback.EVENT.register { dispatcher, _ -> registerAll(dispatcher, reloadConfig) }
    }

    internal fun registerAll(dispatcher: CommandDispatcher<FabricClientCommandSource>, reloadConfig: () -> Exception?) {
        dispatcher.register(gsmCommand(reloadConfig))
        for ((name, shortcut) in ShortcutRegistry.builtIns) {
            if (name != shortcut.command && dispatcher.root.getChild(name) == null) {
                dispatcher.register(shortcutCommand(name, shortcut))
            }
        }
        if (dispatcher.root.getChild("rp") == null) {
            dispatcher.register(repartyCommand())
        }
    }

    private fun gsmCommand(reloadConfig: () -> Exception?): LiteralArgumentBuilder<FabricClientCommandSource> {
        val gsm = literal("gsm", "opens the gsm menu")
            .executes { context ->
                context.source.client.schedule(GsmUiBridge::openMain)
                1
            }
            .then(CommandHelp.command())
            .then(literal("hud", "move and resize hud widgets").executes { context ->
                context.source.client.schedule(GsmUiBridge::openHud)
                1
            })
            .then(literal("status", "shows which island gsm thinks youre on").executes { context ->
                val skyBlock = GsmMod.skyBlock
                val status = when {
                    skyBlock.inSkyBlock -> "skyblock, ${skyBlock.island.displayName.lowercase()}"
                    skyBlock.onHypixel -> "hypixel, not in skyblock"
                    else -> "not on hypixel"
                }
                context.source.sendFeedback(ClientFeedback.chatMessage(status))
                1
            })
            .then(literal("hotkey", "edit keys that run commands").executes { context ->
                context.source.client.schedule(GsmUiBridge::openHotkeys)
                1
            })
            .then(literal("coords", "sends your coordinates to party chat").executes { context ->
                if (Shortcuts.sendCoordinates(context.source.client)) 1
                else commandError(context, "no player coordinates available")
            })
            .then(literal("disableall", "turns off every feature").executes { context ->
                val count = GsmMod.features.disableAll()
                context.source.sendFeedback(ClientFeedback.chatMessage("disabled $count features"))
                1
            })
            .then(literal("reload", "reloads gsm, or reloads config if gsm-loader isnt running")
                .executes { context ->
                    @Suppress("UNCHECKED_CAST")
                    val request = FabricLoader.getInstance().objectShare.get("hotreload:request") as? Consumer<String>
                        ?: return@executes runConfigReload(context, reloadConfig)
                    context.source.sendFeedback(ClientFeedback.chatMessage("reloading gsm..."))
                    request.accept("gsm")
                    1
                }
                .then(literal("config", "reloads the config from disk").executes { runConfigReload(it, reloadConfig) }))
        GeneratedGsmRegistry.commands().forEach(gsm::then)
        return gsm
    }

    private fun runConfigReload(context: CommandContext<FabricClientCommandSource>, reloadConfig: () -> Exception?): Int =
        if (reloadConfig() == null) {
            context.source.sendFeedback(ClientFeedback.chatMessage("config reloaded"))
            1
        } else {
            context.source.sendError(ClientFeedback.chatError("couldnt reload gsm config"))
            0
        }

    @GsmCommand
    internal fun calculatorCommand() = literal("calc", "calculator, takes numbers like 1.5m and 20k")
        .then(argument("expression", StringArgumentType.greedyString()).executes { context ->
            SkyBlockCalculator.evaluate(StringArgumentType.getString(context, "expression")).fold(
                onSuccess = {
                    context.source.sendFeedback(ClientFeedback.chatMessage(SkyBlockCalculator.formatResult(it)))
                    1
                },
                onFailure = { commandError(context, it.message ?: "couldnt calculate expression") },
            )
        })

    @GsmCommand
    internal fun priceCommand() = literal("price", "bazaar and lowest bin price of an item")
        .then(argument("item", StringArgumentType.greedyString())
            .suggests { _, builder ->
                val snapshot = GsmMod.prices.snapshot
                ArgumentSuggestions.containing((snapshot.bazaar.keys + snapshot.lowestBin.keys).sorted(), builder)
            }
            .executes { context -> showPrice(context, StringArgumentType.getString(context, "item")) })

    private fun showPrice(context: CommandContext<FabricClientCommandSource>, query: String): Int {
        val prices = GsmMod.prices
        val snapshot = prices.snapshot
        val ids = snapshot.bazaar.keys + snapshot.lowestBin.keys
        if (ids.isEmpty()) {
            prices.refreshIfDue()
            return commandError(context, "market prices unavailable")
        }
        val inventory = context.source.player.inventory
        val displayNames = buildMap {
            for (index in 0 until inventory.containerSize) {
                val item = SkyBlockItemUtil.metadata(inventory.getItem(index))
                val id = item.marketId ?: continue
                if (id in ids) putIfAbsent(id, item.displayName)
            }
        }
        val matches = matchingPriceIds(query, ids, displayNames)
        if (matches.isEmpty()) return commandError(context, "no market price found for $query")
        if (matches.size > 1) {
            val choices = matches.take(5).joinToString(", ")
            return commandError(context, "use an item id: $choices")
        }
        val id = matches.single()
        val quotes = buildList {
            snapshot.bazaar[id]?.let {
                add("bazaar buy ${SkyBlockCalculator.formatResult(it.buyPrice)}")
                add("bazaar sell ${SkyBlockCalculator.formatResult(it.sellPrice)}")
            }
            snapshot.lowestBin[id]?.let { add("lowest bin ${SkyBlockCalculator.formatResult(it)}") }
        }
        val itemName = displayNames[id]?.let { "${stripFormatting(it)} ($id)" } ?: id
        ClientFeedback.sendClientMessage("$itemName, ${quotes.joinToString(", ")}")
        return 1
    }

    internal fun matchingPriceIds(query: String, ids: Set<String>, displayNames: Map<String, String>): List<String> {
        val raw = query.trim()
        if (raw in ids) return listOf(raw)
        val uppercase = raw.uppercase()
        if (uppercase in ids) return listOf(uppercase)
        val normalized = normalizePriceName(raw)
        if (normalized.isEmpty()) return emptyList()
        val terms = normalized.split(' ')
        val compact = normalized.replace(" ", "")

        fun score(name: String): Int? {
            val candidate = normalizePriceName(name)
            return when {
                candidate == normalized -> 0
                candidate.replace(" ", "") == compact -> 1
                candidate.startsWith(normalized) -> 2
                normalized in candidate -> 3
                terms.all { term -> candidate.split(' ').any { it.startsWith(term) } } -> 4
                else -> null
            }
        }

        var best = Int.MAX_VALUE
        val matches = mutableListOf<String>()
        for (id in ids) {
            val rank = listOfNotNull(score(id), displayNames[id]?.let(::score)).minOrNull() ?: continue
            if (rank > best) continue
            if (rank < best) {
                best = rank
                matches.clear()
            }
            matches.add(id)
        }
        return matches.sorted()
    }

    private fun normalizePriceName(name: String): String =
        priceSeparators.replace(stripFormatting(name).lowercase(), " ").trim()

    @GsmCommand
    internal fun aliasCommands() = literal("alias", "opens the alias and default shortcut editor")
        .executes { context ->
            context.source.client.schedule(GsmUiBridge::openAliases)
            1
        }
        .then(literal("add", "saves an alias so /name runs the command").then(argument("name", StringArgumentType.word())
            .then(argument("command", StringArgumentType.greedyString()).executes { context ->
                withAliases(context) {
                    val name = StringArgumentType.getString(context, "name")
                    CommandAliases.aliases.addAlias(name, StringArgumentType.getString(context, "command"))
                    context.source.sendFeedback(ClientFeedback.chatMessage("saved alias ${ShortcutRegistry.normalizeName(name)}"))
                    1
                }
            })))
        .then(literal("remove", "deletes an alias").then(savedAlias().executes { context ->
            withAliases(context) {
                val name = StringArgumentType.getString(context, "name")
                if (!CommandAliases.aliases.removeAlias(name)) return@withAliases commandError(context, "unknown alias $name")
                context.source.sendFeedback(ClientFeedback.chatMessage("removed alias ${ShortcutRegistry.normalizeName(name)}"))
                1
            }
        }))
        .then(literal("toggle", "turns an alias on or off").then(savedAlias().executes { context ->
            withAliases(context) {
                val name = StringArgumentType.getString(context, "name")
                val alias = CommandAliases.aliases.savedAliases()[ShortcutRegistry.normalizeName(name)]
                    ?: return@withAliases commandError(context, "unknown alias $name")
                CommandAliases.aliases.setEnabled(name, !alias.enabled)
                val state = if (alias.enabled) "off" else "on"
                context.source.sendFeedback(ClientFeedback.chatMessage("turned alias ${ShortcutRegistry.normalizeName(name)} $state"))
                1
            }
        }))
        .then(literal("list", "lists your aliases").executes { context ->
            withAliases(context) {
                val aliases = CommandAliases.aliases.savedAliases()
                if (aliases.isEmpty()) context.source.sendFeedback(ClientFeedback.chatMessage("no aliases"))
                aliases.forEach { (name, alias) ->
                    val state = if (alias.enabled) "" else ", off"
                    context.source.sendFeedback(ClientFeedback.chatMessage("$name, /${alias.command}$state"))
                }
                aliases.size
            }
        })
        .then(literal("run", "runs an alias").then(savedAlias().executes { context ->
            withAliases(context) {
                val name = StringArgumentType.getString(context, "name")
                val command = CommandAliases.aliases.resolveAlias(name)
                    ?: return@withAliases commandError(context, "unknown alias $name")
                sendShortcut(context, command)
            }
        }))

    private fun savedAlias() = argument("name", StringArgumentType.word()).suggests { _, builder ->
        try {
            for ((name, alias) in CommandAliases.aliases.savedAliases()) {
                if (name.startsWith(builder.remainingLowerCase)) builder.suggest(name, CommandDescription("/${alias.command}"))
            }
            builder.buildFuture()
        } catch (error: IOException) {
            unreadableAliases(error)
        } catch (error: SecurityException) {
            unreadableAliases(error)
        } catch (error: kotlinx.serialization.SerializationException) {
            unreadableAliases(error)
        } catch (error: IllegalArgumentException) {
            unreadableAliases(error)
        }
    }

    private fun unreadableAliases(error: Exception): CompletableFuture<Suggestions> {
        logger.debug("Could not suggest shortcut aliases", error)
        return Suggestions.empty()
    }

    private inline fun withAliases(context: CommandContext<FabricClientCommandSource>, execute: () -> Int): Int = try {
        execute()
    } catch (error: IOException) {
        logger.warn("Could not access shortcut aliases", error)
        commandError(context, "couldnt read or save shortcut aliases")
    } catch (error: SecurityException) {
        logger.warn("Could not access shortcut aliases", error)
        commandError(context, "couldnt access shortcut aliases")
    } catch (error: kotlinx.serialization.SerializationException) {
        logger.warn("Could not read shortcut aliases", error)
        commandError(context, "shortcut aliases file contains invalid json")
    } catch (error: IllegalArgumentException) {
        commandError(context, error.message ?: "invalid shortcut alias")
    }

    private fun shortcutCommand(name: String, shortcut: ShortcutRegistry.Shortcut): LiteralArgumentBuilder<FabricClientCommandSource> {
        val command = literal(name, "runs /${shortcut.command}").requires { GsmMod.skyBlock.onHypixel && Shortcuts.allows(name) }
        if (name != "pt") return command
            .executes { context -> sendShortcut(context, shortcut.command) }
            .then(argument("args", StringArgumentType.greedyString()).executes { passToServer() })
        return command.then(argument("player", StringArgumentType.word())
            .suggests { _, builder -> SharedSuggestionProvider.suggest(ArgumentSuggestions.onlinePlayers(), builder) }
            .executes { context ->
                val player = StringArgumentType.getString(context, "player")
                if (player.matches(playerName)) sendShortcut(context, "${shortcut.command} $player")
                else commandError(context, "enter a valid player name")
            })
    }

    private fun repartyCommand(): LiteralArgumentBuilder<FabricClientCommandSource> =
        literal("rp", "disbands and reinvites your party")
            .requires { GsmMod.skyBlock.inSkyBlock && Reparty.enabled }
            .executes { Reparty.run() }
            .then(argument("args", StringArgumentType.greedyString()).executes { passToServer() })

    private fun passToServer(): Nothing =
        throw CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownCommand().create()

    private fun sendShortcut(context: CommandContext<FabricClientCommandSource>, command: String): Int =
        if (ShortcutRegistry.sendServerCommand(command)) 1 else commandError(context, "couldnt run shortcut")

    private fun commandError(context: CommandContext<FabricClientCommandSource>, message: String): Int {
        context.source.sendError(ClientFeedback.chatError(message))
        return 0
    }

    @GsmCommand
    internal fun waypointCommands() = literal("wp", "waypoints, groups and routes")
        .then(literal("edit", "opens the waypoint editor").executes { context ->
            context.source.client.schedule(GsmUiBridge::openWaypoints)
            1
        })
        .then(addWaypointCommand())
        .then(literal("clear", "removes every waypoint").executes { context ->
            Waypoints.clear()
            context.source.sendFeedback(ClientFeedback.chatMessage("waypoints cleared"))
            1
        })
        .then(literal("list", "lists your waypoints with their numbers").executes { context ->
            val waypoints = Waypoints.active()
            if (waypoints.isEmpty()) context.source.sendFeedback(ClientFeedback.chatMessage("no waypoints"))
            waypoints.forEachIndexed { index, waypoint ->
                context.source.sendFeedback(ClientFeedback.chatMessage("${index + 1}. ${waypoint.name}, ${waypoint.position}"))
            }
            waypoints.size
        })
        .then(literal("here", "adds a waypoint where you stand")
            .executes { addWaypointHere(it, null) }
            .then(argument("label", StringArgumentType.greedyString())
                .executes { addWaypointHere(it, StringArgumentType.getString(it, "label")) }))
        .then(literal("remove", "removes a waypoint by its list number").then(argument("number", IntegerArgumentType.integer(1))
            .suggests { _, builder ->
                Waypoints.active().forEachIndexed { index, waypoint ->
                    builder.suggest(index + 1, CommandDescription("${waypoint.name}, ${waypoint.position}"))
                }
                builder.buildFuture()
            }
            .executes { context ->
                val number = IntegerArgumentType.getInteger(context, "number")
                val waypoint = Waypoints.active().getOrNull(number - 1)
                if (waypoint == null || !Waypoints.remove(waypoint)) return@executes commandError(context, "no waypoint $number")
                context.source.sendFeedback(ClientFeedback.chatMessage("removed ${waypoint.name}"))
                1
            }))
        .then(waypointGroupCommands())
        .then(waypointRouteCommands())
        .then(waypointExportCommands())
        .then(literal("import", "imports waypoints from your clipboard").executes { context ->
            waypointAction(context) {
                Waypoints.importFromClipboard()
            }
        })

    private fun waypointGroupCommands(): LiteralArgumentBuilder<FabricClientCommandSource> {
        fun named(
            action: String,
            description: String,
            run: (CommandContext<FabricClientCommandSource>, String) -> String,
        ) = literal(action, description)
            .then(argument("group", StringArgumentType.greedyString())
                .suggests { _, builder -> SharedSuggestionProvider.suggest(Waypoints.groupNames(), builder) }
                .executes { context -> waypointAction(context) { run(context, StringArgumentType.getString(context, "group")) } })
        return literal("group", "saved waypoint groups")
            .then(literal("list", "lists the saved groups on this island").executes { context ->
                val groups = Waypoints.groupsHere()
                if (groups.isEmpty()) context.source.sendFeedback(ClientFeedback.chatMessage("no saved groups here"))
                for (group in groups) {
                    val state = if (group.enabled) "on" else "off"
                    val kind = if (group.ordered) ", ordered" else ""
                    context.source.sendFeedback(ClientFeedback.chatMessage("${group.name}, ${group.waypoints.size} waypoints, $state$kind"))
                }
                groups.size
            })
            .then(named("add", "adds your position to a group") { context, name ->
                val block = context.source.player.blockPosition()
                val group = Waypoints.addToGroup(name, WaypointParser.Position(block.x, block.y, block.z), null)
                "added your position to ${group.name}"
            })
            .then(named("save", "saves the current waypoints as a group") { _, name ->
                val group = Waypoints.saveActiveAsGroup(name)
                "saved ${group.waypoints.size} waypoints to ${group.name}"
            })
            .then(named("toggle", "shows or hides a group") { _, name ->
                val group = Waypoints.toggleGroup(name)
                "${group.name} ${if (group.enabled) "shown" else "hidden"}"
            })
            .then(named("ordered", "switches a group between loose waypoints and an ordered route") { _, name ->
                val group = Waypoints.toggleOrdered(name)
                "${group.name} ${if (group.ordered) "is now an ordered route" else "is no longer ordered"}"
            })
            .then(named("remove", "deletes a group") { _, name -> "removed ${Waypoints.removeGroup(name).name}" })
    }

    private fun waypointRouteCommands(): LiteralArgumentBuilder<FabricClientCommandSource> {
        val command = literal("route", "moves along the ordered routes shown here")
        val steps = listOf(
            Triple("next", "goes to the next point", RouteStep.NEXT),
            Triple("prev", "goes back one point", RouteStep.PREVIOUS),
            Triple("nearest", "jumps to the point nearest to you", RouteStep.NEAREST),
        )
        for ((name, description, step) in steps) {
            command.then(literal(name, description).executes { context ->
                val moved = Waypoints.stepRoutes(step)
                if (moved.isEmpty()) return@executes commandError(context, "no ordered route shown here")
                for ((group, stop) in moved) {
                    context.source.sendFeedback(ClientFeedback.chatMessage("${group.name}, point ${stop.number}/${group.waypoints.size}"))
                }
                moved.size
            })
        }
        return command
    }

    private fun waypointExportCommands(): LiteralArgumentBuilder<FabricClientCommandSource> {
        fun export(context: CommandContext<FabricClientCommandSource>, format: WaypointFormat, group: String?) = waypointAction(context) {
            val (text, count) = Waypoints.exportGroups(format, group)
            context.source.client.keyboardHandler.clipboard = text
            "copied $count waypoints as ${format.id}"
        }
        val command = literal("export", "copies waypoints to your clipboard, skytils format unless you pick one")
            .executes { export(it, WaypointFormat.SKYTILS, null) }
        for (format in WaypointFormat.entries) {
            command.then(literal(format.id, "copies every group or one group as ${format.id}")
                .executes { export(it, format, null) }
                .then(argument("group", StringArgumentType.greedyString())
                    .suggests { _, builder -> SharedSuggestionProvider.suggest(Waypoints.groupNames(), builder) }
                    .executes { export(it, format, StringArgumentType.getString(it, "group")) }))
        }
        return command
    }

    private inline fun waypointAction(context: CommandContext<FabricClientCommandSource>, action: () -> String): Int = try {
        context.source.sendFeedback(ClientFeedback.chatMessage(action()))
        1
    } catch (error: IllegalArgumentException) {
        commandError(context, error.message ?: "invalid waypoints")
    } catch (error: IllegalStateException) {
        commandError(context, error.message ?: "couldnt edit waypoints")
    } catch (error: IOException) {
        logger.warn("Could not access waypoints", error)
        commandError(context, "couldnt read or save waypoints")
    } catch (error: SecurityException) {
        logger.warn("Could not access waypoints", error)
        commandError(context, "couldnt access waypoints")
    }

    private fun addWaypointCommand(): LiteralArgumentBuilder<FabricClientCommandSource> {
        fun coordinate(name: String, min: Int, max: Int, own: (BlockPos) -> Int) =
            argument(name, IntegerArgumentType.integer(min, max)).suggests { context, builder ->
                builder.suggest(own(context.source.player.blockPosition())).buildFuture()
            }
        val x = coordinate("x", WaypointParser.MIN_XZ, WaypointParser.MAX_XZ, BlockPos::getX)
        val y = coordinate("y", WaypointParser.MIN_Y, WaypointParser.MAX_Y, BlockPos::getY)
        val z = coordinate("z", WaypointParser.MIN_XZ, WaypointParser.MAX_XZ, BlockPos::getZ)
        val label = argument("label", StringArgumentType.greedyString())
        label.executes { addWaypoint(it, StringArgumentType.getString(it, "label")) }
        z.executes { addWaypoint(it, null) }.then(label)
        return literal("add", "adds a waypoint at coordinates").then(x.then(y.then(z)))
    }

    private fun addWaypoint(context: CommandContext<FabricClientCommandSource>, label: String?): Int {
        val position = WaypointParser.Position(
            IntegerArgumentType.getInteger(context, "x"),
            IntegerArgumentType.getInteger(context, "y"),
            IntegerArgumentType.getInteger(context, "z"),
        )
        return placeWaypoint(context, position, label)
    }

    private fun addWaypointHere(context: CommandContext<FabricClientCommandSource>, label: String?): Int {
        val block = context.source.player.blockPosition()
        val position = WaypointParser.Position(block.x, block.y, block.z)
        if (!position.valid) return commandError(context, "cant place a waypoint here")
        return placeWaypoint(context, position, label)
    }

    private fun placeWaypoint(context: CommandContext<FabricClientCommandSource>, position: WaypointParser.Position, label: String?): Int {
        if (!GsmMod.skyBlock.inSkyBlock) {
            context.source.sendError(ClientFeedback.chatError("join skyblock to add a waypoint"))
            return 0
        }
        val marker = Waypoints.addManual(position, label)
        val message = if (Waypoints.enabled) "waypoint added" else "waypoint added, enable waypoints to show it"
        context.source.sendFeedback(ClientFeedback.chatMessage("$message, ${marker.name}, ${marker.position}"))
        return 1
    }
}
