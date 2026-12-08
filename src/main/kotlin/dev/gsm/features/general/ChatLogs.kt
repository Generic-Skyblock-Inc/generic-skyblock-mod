package dev.gsm.features.general

import com.google.gson.JsonElement
import com.mojang.serialization.JsonOps
import dev.gsm.CoreShutdown
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.FolderOpener
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.minecraft.client.Minecraft
import net.minecraft.core.HolderLookup
import net.minecraft.core.RegistryAccess
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.ComponentSerialization
import net.minecraft.resources.RegistryOps
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Files
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.util.concurrent.Executors

@GsmFeature
internal object ChatLogs : Feature("chat_logs", "Chat Logs", "saves chat to disk", Category.CHAT) {
    val restoreOnLaunch = toggle("restore_on_launch", "Restore Chat on Launch", true)
    val keepDays = stepper("keep_days", "Delete Logs After Days", 14.0, 1.0..90.0, 1.0)
    private val logger = LoggerFactory.getLogger(ChatLogs::class.java)
    val store: ChatLogStore by lazy {
        val directory = GsmPaths.default.chatLogsDir
        ChatLogStore(directory, directory.resolve(ChatLogFormat.sessionFileName(LocalDateTime.now())))
    }
    private val builtInOps: RegistryOps<JsonElement> by lazy {
        RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY).createSerializationContext(JsonOps.INSTANCE)
    }
    private val worker = Executors.newSingleThreadExecutor { task -> Thread(task, "GSM Chat Logs").apply { isDaemon = true } }

    init {
        action("open_folder", "Open Logs Folder") { FolderOpener.open(Files.createDirectories(GsmPaths.default.chatLogsDir).toAbsolutePath()) }
        ClientLifecycleEvents.CLIENT_STARTED.register { client ->
            if (enabled && restoreOnLaunch.value) restoreLatest(client)
        }
        CoreShutdown.onStop {
            worker.execute(::closeStore)
            worker.close()
        }
    }

    override fun onEnable() {
        val keep = Duration.ofDays(keepDays.value.toLong())
        worker.execute { deleteExpired(keep) }
    }

    override fun onDisable() {
        worker.execute(::closeStore)
    }

    fun record(message: Component) {
        if (!enabled) return
        val line = ChatLogFormat.encode(Instant.now(), message.string, encode(message))
        worker.execute { append(line) }
    }

    fun restoreLatest(client: Minecraft) {
        val limit = ChatTools.historyLength(ChatTools.VANILLA_HISTORY)
        worker.execute {
            val entries = readLatest(limit)
            if (entries.isNotEmpty()) client.execute { ChatTools.restore(entries) }
        }
    }

    fun encode(message: Component): JsonElement? {
        val ops = Minecraft.getInstance().connection?.registryAccess()
            ?.let { (it as HolderLookup.Provider).createSerializationContext(JsonOps.INSTANCE) }
            ?: builtInOps
        return ComponentSerialization.CODEC.encodeStart(ops, message)
            .resultOrPartial { error -> logger.warn("Could not encode chat message for the log: {}", error) }
            .orElse(null)
    }

    fun decode(stored: ChatLogFormat.StoredLine): ChatLogEntry {
        val message = stored.component?.let { json -> ComponentSerialization.CODEC.parse(builtInOps, json).result().orElse(null) }
        return ChatLogEntry(stored.time, stored.text, message ?: Component.literal(stored.text))
    }

    private fun append(line: String) {
        try {
            store.append(line)
        } catch (error: IOException) {
            logger.warn("Could not write chat log {}", store.sessionFile, error)
        }
    }

    private fun closeStore() {
        try {
            store.close()
        } catch (error: IOException) {
            logger.warn("Could not close chat log {}", store.sessionFile, error)
        }
    }

    private fun deleteExpired(keep: Duration) {
        try {
            store.deleteExpired(keep, Instant.now())
        } catch (error: IOException) {
            logger.warn("Could not delete old chat logs", error)
        }
    }

    private fun readLatest(limit: Int): List<ChatLogEntry> = try {
        store.readLatest(limit).map(::decode)
    } catch (error: IOException) {
        logger.warn("Could not read chat logs", error)
        emptyList()
    }
}

internal data class ChatLogEntry(val time: Instant, val plain: String, val message: Component)
