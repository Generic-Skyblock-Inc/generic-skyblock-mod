package dev.gsm.features.general.configimport

import dev.gsm.core.config.GsmPaths
import dev.gsm.util.JsonFiles.prettyJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import net.fabricmc.loader.api.FabricLoader
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFileAttributeView
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@Serializable
internal data class PendingFileSwitches(
    val path: String,
    val locations: List<List<LocationSegment>>,
)

@Serializable
internal data class PendingSwitchWork(
    val version: Int = PENDING_SWITCH_VERSION,
    val files: List<PendingFileSwitches>,
) {
    fun totalSwitches(): Int = files.sumOf { it.locations.size }
}

internal const val PENDING_SWITCH_VERSION = 1

internal data class LaunchApplyReport(
    val filesUpdated: Int = 0,
    val filesSkipped: Int = 0,
    val switchesApplied: Int = 0,
    val switchesSkipped: Int = 0,
)

internal object OldModSwitchApplier {
    private val logger = LoggerFactory.getLogger(OldModSwitchApplier::class.java)
    private const val MAX_PENDING_FILE_BYTES = 4 * 1024 * 1024
    private val BACKUP_NAME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

    fun encode(work: PendingSwitchWork): String = prettyJson.encodeToString(work)

    fun decode(text: String): PendingSwitchWork? = try {
        val work = prettyJson.decodeFromString<PendingSwitchWork>(text)
        if (work.version == PENDING_SWITCH_VERSION) work else null
    } catch (_: Exception) {
        null
    }

    fun applyPending(
        configDir: Path,
        pendingFile: Path,
        backupDir: Path,
        maxFileBytes: Int = ConfigImportScanner.MAX_FILE_BYTES,
        backupName: String = LocalDateTime.now().format(BACKUP_NAME_FORMAT),
    ): LaunchApplyReport {
        if (Files.notExists(pendingFile, NOFOLLOW_LINKS)) return LaunchApplyReport()
        try {
            val pendingText = readPendingText(pendingFile) ?: return LaunchApplyReport()
            val work = decode(pendingText)
            if (work == null) {
                logger.warn("Skipped invalid pending old mod switch file: {}", pendingFile.fileName)
                return LaunchApplyReport()
            }
            val realConfigDir = try {
                configDir.toAbsolutePath().normalize().toRealPath()
            } catch (error: IOException) {
                logger.warn("Could not resolve config directory for pending old mod switches", error)
                return LaunchApplyReport(filesSkipped = work.files.size, switchesSkipped = work.totalSwitches())
            }
            var filesUpdated = 0
            var filesSkipped = 0
            var switchesApplied = 0
            var switchesSkipped = 0
            for (entry in work.files) {
                val result = applyFile(realConfigDir, backupDir.resolve(backupName), entry, maxFileBytes)
                if (result.updated) filesUpdated++ else filesSkipped++
                switchesApplied += result.applied
                switchesSkipped += result.skipped
            }
            logger.info(
                "Old mod switch update finished: {} files updated, {} skipped, {} switches turned off, {} skipped",
                filesUpdated,
                filesSkipped,
                switchesApplied,
                switchesSkipped,
            )
            return LaunchApplyReport(filesUpdated, filesSkipped, switchesApplied, switchesSkipped)
        } finally {
            try {
                if (!Files.isDirectory(pendingFile, NOFOLLOW_LINKS)) {
                    Files.deleteIfExists(pendingFile)
                }
            } catch (error: Exception) {
                logger.warn("Could not delete pending old mod switch file", error)
            }
        }
    }

    private data class FileApplyResult(val updated: Boolean, val applied: Int, val skipped: Int)

    private fun readPendingText(pendingFile: Path): String? {
        val attrs = try {
            Files.readAttributes(pendingFile, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        } catch (_: IOException) {
            return null
        }
        if (!attrs.isRegularFile) {
            logger.warn("Refused non-regular pending old mod switch file")
            return null
        }
        val bytes = try {
            Files.newInputStream(pendingFile, NOFOLLOW_LINKS).use { it.readNBytes(MAX_PENDING_FILE_BYTES + 1) }
        } catch (error: IOException) {
            logger.warn("Could not read pending old mod switch file", error)
            return null
        }
        if (bytes.size > MAX_PENDING_FILE_BYTES) {
            logger.warn("Refused oversized pending old mod switch file")
            return null
        }
        return decodeUtf8Strict(bytes)
    }

    private fun applyFile(
        realConfigDir: Path,
        backupDir: Path,
        entry: PendingFileSwitches,
        maxFileBytes: Int,
    ): FileApplyResult {
        val total = entry.locations.size
        val target = resolveConfigTarget(realConfigDir, entry.path)
        if (target == null) {
            logger.warn("Skipped old mod switch target outside config folder or symlink: {}", entry.path)
            return FileApplyResult(false, 0, total)
        }
        val bytes = try {
            Files.newInputStream(target.realPath, NOFOLLOW_LINKS).use { it.readNBytes(maxFileBytes + 1) }
        } catch (error: IOException) {
            logger.warn("Could not read old mod config {}: {}", entry.path, error.message)
            return FileApplyResult(false, 0, total)
        }
        if (bytes.size > maxFileBytes) {
            logger.warn("Skipped oversized old mod config {}", entry.path)
            return FileApplyResult(false, 0, total)
        }
        val text = decodeUtf8Strict(bytes)
        if (text == null) {
            logger.warn("Skipped non-UTF8 old mod config {}", entry.path)
            return FileApplyResult(false, 0, total)
        }
        val parsed = JsonPositionParser.parse(text)
        if (parsed == null) {
            logger.warn("Skipped unparseable old mod config {}", entry.path)
            return FileApplyResult(false, 0, total)
        }
        val offsets = LinkedHashSet<Int>()
        var skipped = 0
        for (location in entry.locations) {
            val offset = JsonPositionParser.resolve(parsed, location)
            if (offset != null && offset >= 0 && offset + 4 <= text.length && text.regionMatches(offset, "true", 0, 4)) {
                if (!offsets.add(offset)) skipped++
            } else {
                skipped++
            }
        }
        if (offsets.isEmpty()) {
            logger.info("Skipped old mod config {}: {} switches no longer true", entry.path, skipped)
            return FileApplyResult(false, 0, skipped)
        }
        val edited = JsonPositionParser.replaceTrueLiterals(text, offsets)
        if (JsonPositionParser.parse(edited) == null) {
            logger.warn("Aborted old mod config {} edit because result failed to parse", entry.path)
            return FileApplyResult(false, 0, total)
        }
        val backupRoot = backupDir.toAbsolutePath().normalize()
        val backupPath = backupRoot.resolve(target.relativePath).normalize()
        if (!backupPath.startsWith(backupRoot) || backupPath == backupRoot) {
            logger.warn("Refused unsafe backup path for {}", entry.path)
            return FileApplyResult(false, 0, total)
        }
        try {
            writeAtomicBytes(backupPath, "gsm-oldmod-bak-", bytes)
            writeAtomicBytes(target.realPath, "gsm-oldmod-edit-", edited.toByteArray(StandardCharsets.UTF_8))
        } catch (error: IOException) {
            logger.warn("Failed to update old mod config {}: {}", entry.path, error.message)
            return FileApplyResult(false, 0, total)
        }
        logger.info("Updated old mod config {}: turned off {} switches, skipped {}", entry.path, offsets.size, skipped)
        return FileApplyResult(true, offsets.size, skipped)
    }

    private data class ResolvedTarget(val realPath: Path, val relativePath: Path)

    private fun resolveConfigTarget(realConfigDir: Path, rawRelative: String): ResolvedTarget? {
        val clean = rawRelative.replace('\\', '/').trim()
        if (clean.isEmpty() || '\u0000' in clean || clean.startsWith("/")) return null
        val relPath = try {
            Path.of(clean)
        } catch (_: InvalidPathException) {
            return null
        }
        if (relPath.isAbsolute) return null
        val candidate = realConfigDir.resolve(relPath).normalize()
        if (candidate == realConfigDir || !candidate.startsWith(realConfigDir)) return null
        val relNormalized = realConfigDir.relativize(candidate)
        if (relNormalized.nameCount == 0) return null
        if (relNormalized.getName(0).toString().equals("gsm", ignoreCase = true)) return null
        var walk = realConfigDir
        for (part in relNormalized) {
            walk = walk.resolve(part)
            if (Files.isSymbolicLink(walk)) return null
        }
        val attrs = try {
            Files.readAttributes(candidate, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        } catch (_: IOException) {
            return null
        }
        if (!attrs.isRegularFile) return null
        val realCandidate = try {
            candidate.toRealPath()
        } catch (_: IOException) {
            return null
        }
        if (realCandidate == realConfigDir || !realCandidate.startsWith(realConfigDir)) return null
        if (realConfigDir.relativize(realCandidate).getName(0).toString().trimEnd('.', ' ').equals("gsm", ignoreCase = true)) return null
        return ResolvedTarget(realCandidate, realConfigDir.relativize(realCandidate))
    }

    private fun decodeUtf8Strict(bytes: ByteArray): String? = try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private fun copyPermissions(from: Path, to: Path) {
        val view = Files.getFileAttributeView(from, PosixFileAttributeView::class.java, NOFOLLOW_LINKS) ?: return
        Files.setPosixFilePermissions(to, view.readAttributes().permissions())
    }

    private fun writeAtomicBytes(target: Path, tempPrefix: String, bytes: ByteArray) {
        val directory = target.toAbsolutePath().parent
        Files.createDirectories(directory)
        val temp = Files.createTempFile(directory, tempPrefix, ".tmp")
        try {
            Files.write(temp, bytes)
            if (Files.exists(target, NOFOLLOW_LINKS)) copyPermissions(target, temp)
            try {
                Files.move(temp, target, ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, target, REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}

class ConfigImportPreLaunch : PreLaunchEntrypoint {
    private val logger = LoggerFactory.getLogger(ConfigImportPreLaunch::class.java)

    override fun onPreLaunch() {
        try {
            val configDir = FabricLoader.getInstance().configDir
            val paths = GsmPaths(configDir.resolve("gsm"))
            OldModSwitchApplier.applyPending(configDir, paths.pendingOldModDisableFile, paths.oldModBackupDir)
        } catch (error: Throwable) {
            logger.warn("Old mod switch preLaunch update failed", error)
        }
    }
}
