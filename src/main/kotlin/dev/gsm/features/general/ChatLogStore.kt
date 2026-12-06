package dev.gsm.features.general

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import java.io.BufferedWriter
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlin.io.path.extension
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

internal class ChatLogStore(private val directory: Path, val sessionFile: Path) : AutoCloseable {
    private var writer: BufferedWriter? = null

    fun append(line: String) {
        val out = writer ?: Files.createDirectories(directory).let {
            Files.newBufferedWriter(sessionFile, CREATE, APPEND).also { opened -> writer = opened }
        }
        try {
            out.write(line)
            out.newLine()
            out.flush()
        } catch (error: IOException) {
            close()
            throw error
        }
    }

    override fun close() {
        val open = writer ?: return
        writer = null
        open.close()
    }

    fun deleteExpired(keep: Duration, now: Instant): List<Path> {
        val cutoff = now.minus(keep)
        val expired = pastSessions().filter { it.getLastModifiedTime().toInstant().isBefore(cutoff) }
        return expired.filter(Files::deleteIfExists)
    }

    fun readLatest(limit: Int): List<ChatLogFormat.StoredLine> {
        val newestFirst = pastSessions().sortedByDescending { it.name }
        return ChatLogFormat.newestLines(newestFirst, limit, Files::readAllLines).mapNotNull(ChatLogFormat::decode)
    }

    private fun pastSessions(): List<Path> {
        if (!Files.isDirectory(directory)) return emptyList()
        return directory.listDirectoryEntries().filter { it.extension == ChatLogFormat.EXTENSION && it != sessionFile }
    }
}

internal object ChatLogFormat {
    const val EXTENSION = "jsonl"
    private val sessionNames = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")

    data class StoredLine(val time: Instant, val text: String, val component: JsonElement?)

    fun sessionFileName(start: LocalDateTime): String = "${sessionNames.format(start)}.$EXTENSION"

    fun encode(time: Instant, text: String, component: JsonElement?): String {
        val line = JsonObject()
        line.addProperty("time", time.toString())
        line.addProperty("text", text)
        if (component != null) line.add("component", component)
        return line.toString()
    }

    fun decode(line: String): StoredLine? {
        val json = try {
            JsonParser.parseString(line)
        } catch (_: JsonParseException) {
            return null
        }
        if (!json.isJsonObject) return null
        val fields = json.asJsonObject
        val time = fields.string("time")?.let(::parseInstant) ?: return null
        val text = fields.string("text") ?: return null
        return StoredLine(time, text, fields.get("component"))
    }

    fun <F> newestLines(newestFirst: List<F>, limit: Int, read: (F) -> List<String>): List<String> {
        val chunks = ArrayList<List<String>>()
        var collected = 0
        for (file in newestFirst) {
            if (collected >= limit) break
            val taken = read(file).filter(String::isNotBlank).takeLast(limit - collected)
            chunks += taken
            collected += taken.size
        }
        return chunks.asReversed().flatten()
    }

    private fun JsonObject.string(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun parseInstant(raw: String): Instant? = try {
        Instant.parse(raw)
    } catch (_: DateTimeParseException) {
        null
    }
}
