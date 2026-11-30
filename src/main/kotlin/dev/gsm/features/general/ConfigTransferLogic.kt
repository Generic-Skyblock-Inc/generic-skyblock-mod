package dev.gsm.features.general

import dev.gsm.util.JsonFiles
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.nameWithoutExtension

internal class ConfigPresetStore(private val directory: Path) {
    fun names(): List<String> {
        if (!Files.isDirectory(directory)) return emptyList()
        return directory.listDirectoryEntries().filter { it.extension == "json" }.map { it.nameWithoutExtension }
            .filter(::isValidName).sorted()
    }

    fun save(name: String, text: String) {
        JsonFiles.writeAtomic(path(name), "gsm-preset-", text)
    }

    fun read(name: String): String = try {
        Files.readString(path(name))
    } catch (_: NoSuchFileException) {
        throw IllegalArgumentException("no preset ${normalize(name)}")
    }

    fun delete(name: String): Boolean = Files.deleteIfExists(path(name))

    private fun path(name: String): Path = directory.resolve("${normalize(name)}.json")

    companion object {
        const val MAX_TEXT_CHARS = 4_000_000
        private val validName = Regex("[a-z0-9_-]{1,32}")

        fun normalize(name: String): String {
            val clean = name.trim().lowercase().replace(' ', '_')
            require(isValidName(clean)) { "preset names use a-z 0-9 _ - and up to 32 chars" }
            return clean
        }

        private fun isValidName(name: String): Boolean = validName.matches(name)
    }
}
