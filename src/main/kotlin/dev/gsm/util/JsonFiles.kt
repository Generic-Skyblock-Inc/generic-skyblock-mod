package dev.gsm.util

import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.HexFormat

object JsonFiles {
    val compactJson = Json { ignoreUnknownKeys = true }

    val prettyJson = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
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
                } catch (backupError: Exception) {
                    if (backupError !is IOException && backupError !is SecurityException) throw backupError
                    backupError.addSuppressed(error)
                    throw backupError
                }
            }
            throw error
        }
        if (corrupt) backupCorrupt(path, bytes)
        return decoded
    }

    fun writeOrDelete(path: Path, tempPrefix: String, content: String?) {
        if (content != null) {
            writeAtomic(path, tempPrefix, content)
            return
        }
        if (Files.isDirectory(path, NOFOLLOW_LINKS)) throw FileSystemException(path.toString(), null, "expected a file")
        Files.deleteIfExists(path)
    }

    fun writeAtomic(path: Path, tempPrefix: String, content: String) {
        val directory = path.toAbsolutePath().parent
        Files.createDirectories(directory)
        val temp = Files.createTempFile(directory, tempPrefix, ".tmp")
        try {
            Files.writeString(temp, content)
            moveReplacing(temp, path)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    fun moveReplacing(source: Path, target: Path) {
        try {
            Files.move(source, target, ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target, REPLACE_EXISTING)
        }
    }

    internal fun publishNewFile(temp: Path, path: Path): Boolean {
        try {
            Files.createLink(path, temp)
        } catch (error: Exception) {
            if (error is FileAlreadyExistsException) return false
            if (error !is IOException && error !is UnsupportedOperationException) throw error
            try {
                Files.move(temp, path)
            } catch (_: FileAlreadyExistsException) {
                return false
            } catch (moveError: IOException) {
                moveError.addSuppressed(error)
                throw moveError
            }
        }
        return true
    }

    @Synchronized
    private fun backupCorrupt(path: Path, bytes: ByteArray) {
        val backup = path.resolveSibling("${path.fileName}.corrupt.bak")
        if (writeNewBackup(backup, bytes)) return
        val digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
        val additionalBackup = path.resolveSibling("${path.fileName}.corrupt-$digest.bak")
        if (!writeNewBackup(additionalBackup, bytes)) throw IOException("Recovery backup differs from $path")
    }

    private fun writeNewBackup(path: Path, bytes: ByteArray): Boolean {
        if (Files.exists(path, NOFOLLOW_LINKS)) return matchesBackup(path, bytes)
        val temp = Files.createTempFile(path.toAbsolutePath().parent, "gsm-corrupt-", ".tmp")
        try {
            Files.write(temp, bytes)
            return publishNewFile(temp, path) || matchesBackup(path, bytes)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun matchesBackup(path: Path, bytes: ByteArray): Boolean {
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) {
            throw FileSystemException(path.toString(), null, "recovery backup must be a regular file")
        }
        return Files.readAllBytes(path).contentEquals(bytes)
    }
}
