package dev.gsm.features.dungeons.termsim

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.features.dungeons.TerminalType
import dev.gsm.util.JsonFiles
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.network.chat.Component
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

internal class TermSimRecordStore(private val path: Path) {
    fun load(): Map<TerminalType, Long> {
        val stored = JsonFiles.readRecoverable(path) { content, _ ->
            JsonFiles.prettyJson.decodeFromString<Map<String, Long>>(content)
        } ?: return emptyMap()
        return stored.mapNotNull { (name, millis) -> TerminalType.entries.firstOrNull { it.name == name }?.let { it to millis } }.toMap()
    }

    fun save(records: Map<TerminalType, Long>) {
        JsonFiles.writeAtomic(path, "gsm-termsim-", JsonFiles.prettyJson.encodeToString(records.mapKeys { it.key.name }))
    }
}

internal object TerminalSimulator {
    private val logger = LoggerFactory.getLogger(TerminalSimulator::class.java)
    private val store by lazy { TermSimRecordStore(FabricLoader.getInstance().configDir.resolve("gsm/termsim-pbs.json")) }
    private var saveBlocked = false
    val records by lazy { TermSimRecords(loadRecords()) }

    fun command(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("termsim")
        .executes { context ->
            context.source.client.schedule { open(null) }
            1
        }
        .then(argument("terminal", StringArgumentType.word())
            .suggests { _, builder -> SharedSuggestionProvider.suggest(TermSimMode.commandNames, builder) }
            .executes { context ->
                val name = StringArgumentType.getString(context, "terminal")
                val mode = TermSimMode.parse(name)
                if (mode == null) {
                    context.source.sendError(Component.literal("unknown terminal $name"))
                    0
                } else {
                    context.source.client.schedule { open(mode) }
                    1
                }
            })

    fun open(mode: TermSimMode?) {
        val client = Minecraft.getInstance()
        client.gui.setScreen(TermSimScreen(mode))
    }

    fun saveRecords() {
        if (saveBlocked) return
        try {
            store.save(records.snapshot())
        } catch (error: IOException) {
            logger.warn("Could not save terminal simulator pbs", error)
        }
    }

    private fun loadRecords(): Map<TerminalType, Long> = try {
        store.load()
    } catch (error: IOException) {
        logger.warn("Could not read terminal simulator pbs, not saving them this session", error)
        saveBlocked = true
        emptyMap()
    } catch (error: IllegalArgumentException) {
        logger.warn("Terminal simulator pbs were corrupt, starting fresh", error)
        emptyMap()
    }
}
