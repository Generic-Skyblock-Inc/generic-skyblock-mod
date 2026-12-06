package dev.gsm.features.dungeons.termsim

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.core.config.GsmPaths
import dev.gsm.features.dungeons.TerminalType
import dev.gsm.util.ClientFeedback
import dev.gsm.util.JsonStore
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import net.minecraft.commands.SharedSuggestionProvider
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

internal class TermSimRecordStore(path: Path) {
    private val data = JsonStore<Map<String, Long>>(
        path, "gsm-termsim-", MapSerializer(String.serializer(), Long.serializer()), emptyMap(), Map<String, Long>::isEmpty,
    )

    fun load(): Map<TerminalType, Long> {
        val stored = data.load()
        return stored.mapNotNull { (name, millis) -> TerminalType.entries.firstOrNull { it.name == name }?.let { it to millis } }.toMap()
    }

    fun save(records: Map<TerminalType, Long>) {
        data.save(records.mapKeys { it.key.name })
    }
}

internal object TerminalSimulator {
    private val logger = LoggerFactory.getLogger(TerminalSimulator::class.java)
    private val store by lazy { TermSimRecordStore(with(GsmPaths.default) { resolveFile(termSimPbsFile) }) }
    private var saveBlocked = false
    val records by lazy { TermSimRecords(loadRecords()) }

    @GsmCommand
    fun command(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("termsim", "opens terminal practice, name a terminal to start it")
        .executes { context ->
            context.source.client.schedule { open(null) }
            1
        }
        .then(argument("terminal", StringArgumentType.word())
            .suggests { _, builder -> SharedSuggestionProvider.suggest(TermSimMode.commandNames + "ss", builder) }
            .executes { context ->
                val name = StringArgumentType.getString(context, "terminal")
                if (name.equals("ss", ignoreCase = true)) {
                    context.source.client.schedule { Minecraft.getInstance().gui.setScreen(PracticeSimonSaysScreen()) }
                    return@executes 1
                }
                val mode = TermSimMode.parse(name)
                if (mode == null) {
                    context.source.sendError(ClientFeedback.chatError("unknown terminal $name"))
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
