package dev.gsm.command

import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import dev.gsm.GsmMod
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.dungeons.DungeonWaypoints
import dev.gsm.features.dungeons.routes.SecretRoutes
import dev.gsm.features.general.CommandAliases
import dev.gsm.features.general.ConfigTransfer
import dev.gsm.features.general.PreviousServers
import dev.gsm.features.general.Shortcuts
import dev.gsm.features.mining.HotmHelper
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
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.network.chat.Component
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.function.Consumer

object GsmCommands {
    private val logger = LoggerFactory.getLogger(GsmCommands::class.java)
    private val playerName = Regex("[A-Za-z0-9_]{1,16}")
    private val priceSeparators = Regex("[^a-z0-9]+")

    fun register(reloadConfig: () -> Exception?) {
        val reloadConfigCommand = { context: CommandContext<FabricClientCommandSource> ->
            if (reloadConfig() == null) {
                context.source.sendFeedback(ClientFeedback.chatMessage("config reloaded"))
                1
            } else {
                context.source.sendError(Component.literal("couldnt reload gsm config"))
                0
            }
        }
        ClientCommandRegistrationCallback.EVENT.register { dispatcher, _ ->
            dispatcher.register(
                literal("gsm")
                    .executes { context ->
                        context.source.client.schedule(GsmUiBridge::openMain)
                        1
                    }
                    .then(literal("clickgui").executes { context ->
                        context.source.client.schedule(GsmUiBridge::openClickGui)
                        1
                    })
                    .then(literal("hud").executes { context ->
                        context.source.client.schedule(GsmUiBridge::openHud)
                        1
                    })
                    .then(literal("status").executes { context ->
                        val skyBlock = GsmMod.skyBlock
                        val status = when {
                            skyBlock.inSkyBlock -> "skyblock, ${skyBlock.island.displayName.lowercase()}"
                            skyBlock.onHypixel -> "hypixel, not in skyblock"
                            else -> "not on hypixel"
                        }
                        context.source.sendFeedback(ClientFeedback.chatMessage(status))
                        1
                    })
                    .then(waypointCommands())
                    .then(PreviousServers.command())
                    .then(ConfigTransfer.command().executes { context ->
                        context.source.client.schedule { GsmUiBridge.openFeature(ConfigTransfer) }
                        1
                    })
                    .then(DungeonWaypoints.command())
                    .then(SecretRoutes.command())
                    .then(HotmHelper.presetCommand())
                    .then(dev.gsm.features.dungeons.termsim.TerminalSimulator.command())
                    .then(calculatorCommand())
                    .then(priceCommand())
                    .then(aliasCommands())
                    .then(literal("hotkey").executes { context ->
                        context.source.client.schedule(GsmUiBridge::openHotkeys)
                        1
                    })
                    .then(literal("coords").executes { context ->
                        if (Shortcuts.sendCoordinates(context.source.client)) 1
                        else commandError(context, "no player coordinates available")
                    })
                    .then(literal("reload")
                        .executes { context ->
                            @Suppress("UNCHECKED_CAST")
                            val request = FabricLoader.getInstance().objectShare.get("hotreload:request") as? Consumer<String>
                                ?: return@executes reloadConfigCommand(context)
                            context.source.sendFeedback(ClientFeedback.chatMessage("reloading gsm..."))
                            request.accept("gsm")
                            1
                        }
                        .then(literal("config").executes { reloadConfigCommand(it) })),
            )
            if (dispatcher.root.getChild("calc") == null) dispatcher.register(calculatorCommand())
            if (dispatcher.root.getChild("price") == null) dispatcher.register(priceCommand())
            for ((name, shortcut) in ShortcutRegistry.builtIns) {
                if (name != shortcut.command && dispatcher.root.getChild(name) == null) {
                    dispatcher.register(shortcutCommand(name, shortcut))
                }
            }
        }
    }

    private fun calculatorCommand() = literal("calc")
        .then(argument("expr", StringArgumentType.greedyString()).executes { context ->
            SkyBlockCalculator.evaluate(StringArgumentType.getString(context, "expr")).fold(
                onSuccess = {
                    context.source.sendFeedback(Component.literal(SkyBlockCalculator.formatResult(it)))
                    1
                },
                onFailure = { commandError(context, it.message ?: "couldnt calculate expression") },
            )
        })

    private fun priceCommand() = literal("price")
        .then(argument("query", StringArgumentType.greedyString()).executes { context ->
            showPrice(context, StringArgumentType.getString(context, "query"))
        })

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

    private fun aliasCommands() = literal("alias")
        .executes { context ->
            context.source.client.schedule(GsmUiBridge::openAliases)
            1
        }
        .then(literal("add").then(argument("name", StringArgumentType.word())
            .then(argument("command", StringArgumentType.greedyString()).executes { context ->
                withAliases(context) {
                    val name = StringArgumentType.getString(context, "name")
                    CommandAliases.aliases.addAlias(name, StringArgumentType.getString(context, "command"))
                    context.source.sendFeedback(Component.literal("saved alias ${ShortcutRegistry.normalizeName(name)}"))
                    1
                }
            })))
        .then(literal("remove").then(argument("name", StringArgumentType.word()).executes { context ->
            withAliases(context) {
                val name = StringArgumentType.getString(context, "name")
                if (!CommandAliases.aliases.removeAlias(name)) return@withAliases commandError(context, "unknown alias $name")
                context.source.sendFeedback(Component.literal("removed alias ${ShortcutRegistry.normalizeName(name)}"))
                1
            }
        }))
        .then(literal("list").executes { context ->
            withAliases(context) {
                val aliases = CommandAliases.aliases.listAliases()
                if (aliases.isEmpty()) context.source.sendFeedback(Component.literal("no aliases"))
                aliases.forEach { (name, command) -> context.source.sendFeedback(Component.literal("$name, /$command")) }
                aliases.size
            }
        })
        .then(literal("run").then(argument("name", StringArgumentType.word()).executes { context ->
            withAliases(context) {
                val name = StringArgumentType.getString(context, "name")
                val command = CommandAliases.aliases.resolveAlias(name)
                    ?: return@withAliases commandError(context, "unknown alias $name")
                sendShortcut(context, command)
            }
        }))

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
        val command = literal(name).requires { GsmMod.skyBlock.onHypixel && Shortcuts.allows(name) }
        if (name != "pt") return command.executes { context -> sendShortcut(context, shortcut.command) }
        return command.then(argument("player", StringArgumentType.word()).executes { context ->
            val player = StringArgumentType.getString(context, "player")
            if (player.matches(playerName)) sendShortcut(context, "${shortcut.command} $player")
            else commandError(context, "enter a valid player name")
        })
    }

    private fun sendShortcut(context: CommandContext<FabricClientCommandSource>, command: String): Int =
        if (ShortcutRegistry.sendServerCommand(command)) 1 else commandError(context, "couldnt run shortcut")

    private fun commandError(context: CommandContext<FabricClientCommandSource>, message: String): Int {
        context.source.sendError(Component.literal(message))
        return 0
    }

    private fun waypointCommands() = literal("wp")
        .then(addWaypointCommand())
        .then(literal("clear").executes { context ->
            Waypoints.clear()
            context.source.sendFeedback(Component.literal("waypoints cleared"))
            1
        })
        .then(literal("list").executes { context ->
            val waypoints = Waypoints.active()
            if (waypoints.isEmpty()) context.source.sendFeedback(Component.literal("no waypoints"))
            waypoints.forEachIndexed { index, waypoint ->
                context.source.sendFeedback(Component.literal("${index + 1}. ${waypoint.name}, ${waypoint.position}"))
            }
            waypoints.size
        })
        .then(literal("here")
            .executes { addWaypointHere(it, null) }
            .then(argument("label", StringArgumentType.greedyString())
                .executes { addWaypointHere(it, StringArgumentType.getString(it, "label")) }))
        .then(literal("remove").then(argument("number", IntegerArgumentType.integer(1)).executes { context ->
            val number = IntegerArgumentType.getInteger(context, "number")
            val waypoint = Waypoints.active().getOrNull(number - 1)
            if (waypoint == null || !Waypoints.remove(waypoint)) return@executes commandError(context, "no waypoint $number")
            context.source.sendFeedback(Component.literal("removed ${waypoint.name}"))
            1
        }))
        .then(waypointGroupCommands())
        .then(waypointRouteCommands())
        .then(waypointExportCommands())
        .then(literal("import").executes { context ->
            waypointAction(context) {
                val imported = Waypoints.importGroups(context.source.client.keyboardHandler.clipboard)
                "imported ${imported.sumOf { it.waypoints.size }} waypoints into ${imported.joinToString { it.name }}"
            }
        })

    private fun waypointGroupCommands(): LiteralArgumentBuilder<FabricClientCommandSource> {
        fun named(action: String, run: (CommandContext<FabricClientCommandSource>, String) -> String) = literal(action)
            .then(argument("group", StringArgumentType.greedyString())
                .suggests { _, builder -> SharedSuggestionProvider.suggest(Waypoints.groupNames(), builder) }
                .executes { context -> waypointAction(context) { run(context, StringArgumentType.getString(context, "group")) } })
        return literal("group")
            .then(literal("list").executes { context ->
                val groups = Waypoints.groupsHere()
                if (groups.isEmpty()) context.source.sendFeedback(Component.literal("no saved groups here"))
                for (group in groups) {
                    val state = if (group.enabled) "on" else "off"
                    val kind = if (group.ordered) ", ordered" else ""
                    context.source.sendFeedback(Component.literal("${group.name}, ${group.waypoints.size} waypoints, $state$kind"))
                }
                groups.size
            })
            .then(named("add") { context, name ->
                val block = context.source.player.blockPosition()
                val group = Waypoints.addToGroup(name, WaypointParser.Position(block.x, block.y, block.z), null)
                "added your position to ${group.name}"
            })
            .then(named("save") { _, name ->
                val group = Waypoints.saveActiveAsGroup(name)
                "saved ${group.waypoints.size} waypoints to ${group.name}"
            })
            .then(named("toggle") { _, name ->
                val group = Waypoints.toggleGroup(name)
                "${group.name} ${if (group.enabled) "shown" else "hidden"}"
            })
            .then(named("ordered") { _, name ->
                val group = Waypoints.toggleOrdered(name)
                "${group.name} ${if (group.ordered) "is now an ordered route" else "is no longer ordered"}"
            })
            .then(named("remove") { _, name -> "removed ${Waypoints.removeGroup(name).name}" })
    }

    private fun waypointRouteCommands(): LiteralArgumentBuilder<FabricClientCommandSource> {
        val command = literal("route")
        for ((name, step) in listOf("next" to RouteStep.NEXT, "prev" to RouteStep.PREVIOUS, "nearest" to RouteStep.NEAREST)) {
            command.then(literal(name).executes { context ->
                val moved = Waypoints.stepRoutes(step)
                if (moved.isEmpty()) return@executes commandError(context, "no ordered route shown here")
                for ((group, stop) in moved) {
                    context.source.sendFeedback(Component.literal("${group.name}, point ${stop.number}/${group.waypoints.size}"))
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
        val command = literal("export").executes { export(it, WaypointFormat.SKYTILS, null) }
        for (format in WaypointFormat.entries) {
            command.then(literal(format.id)
                .executes { export(it, format, null) }
                .then(argument("group", StringArgumentType.greedyString())
                    .suggests { _, builder -> SharedSuggestionProvider.suggest(Waypoints.groupNames(), builder) }
                    .executes { export(it, format, StringArgumentType.getString(it, "group")) }))
        }
        return command
    }

    private inline fun waypointAction(context: CommandContext<FabricClientCommandSource>, action: () -> String): Int = try {
        context.source.sendFeedback(Component.literal(action()))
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
        val x = argument("x", IntegerArgumentType.integer(WaypointParser.MIN_XZ, WaypointParser.MAX_XZ))
        val y = argument("y", IntegerArgumentType.integer(WaypointParser.MIN_Y, WaypointParser.MAX_Y))
        val z = argument("z", IntegerArgumentType.integer(WaypointParser.MIN_XZ, WaypointParser.MAX_XZ))
        val label = argument("label", StringArgumentType.greedyString())
        label.executes { addWaypoint(it, StringArgumentType.getString(it, "label")) }
        z.executes { addWaypoint(it, null) }.then(label)
        return literal("add").then(x.then(y.then(z)))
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
            context.source.sendError(Component.literal("join skyblock to add a waypoint"))
            return 0
        }
        val marker = Waypoints.addManual(position, label)
        val message = if (Waypoints.enabled) "waypoint added" else "waypoint added, enable waypoints to show it"
        context.source.sendFeedback(Component.literal("$message, ${marker.name}, ${marker.position}"))
        return 1
    }
}
