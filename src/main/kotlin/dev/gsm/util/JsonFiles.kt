package dev.gsm.util

import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.util.HexFormat

object JsonFiles {
    val prettyJson = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    fun readTextOrNull(path: Path): String? = try {
        Files.readString(path)
    } catch (_: NoSuchFileException) {
        null
    }

    fun <T> readRecoverable(path: Path, decode: (String, markCorrupt: () -> Unit) -> T): T? {
        val bytes = try {
            Files.readAllBytes(path)
        } catch (_: NoSuchFileException) {
            return null
        }
        var corrupt = false
        val decoded = try {
            val content = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            decode(content) { corrupt = true }
        } catch (error: Exception) {
            if (error is CharacterCodingException || error is IllegalArgumentException) {
                try {
                    backupCorrupt(path, bytes)
                } catch (backupError: IOException) {
                    backupError.addSuppressed(error)
                    throw backupError
                }
            }
            throw error
        }
        if (corrupt) backupCorrupt(path, bytes)
        return decoded
    }

    fun writeAtomic(path: Path, tempPrefix: String, content: String) {
        val directory = path.toAbsolutePath().parent
        Files.createDirectories(directory)
        val temp = Files.createTempFile(directory, tempPrefix, ".tmp")
        try {
            Files.writeString(temp, content)
            try {
                Files.move(temp, path, ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, path, REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun backupCorrupt(path: Path, bytes: ByteArray) {
        val backup = path.resolveSibling("${path.fileName}.corrupt.bak")
        if (writeNewBackup(backup, bytes)) return
        val digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
        val additionalBackup = path.resolveSibling("${path.fileName}.corrupt-$digest.bak")
        if (!writeNewBackup(additionalBackup, bytes)) throw IOException("Recovery backup differs from $path")
    }

    private fun writeNewBackup(path: Path, bytes: ByteArray): Boolean {
        val stream = try {
            Files.newOutputStream(path, CREATE_NEW, WRITE)
        } catch (_: FileAlreadyExistsException) {
            return Files.readAllBytes(path).contentEquals(bytes)
        }
        try {
            stream.use { it.write(bytes) }
        } catch (error: IOException) {
            try {
                Files.deleteIfExists(path)
            } catch (cleanupError: IOException) {
                error.addSuppressed(cleanupError)
            }
            throw error
        }
        return true
    }
}
