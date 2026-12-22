package dev.gsm.features.general.configimport

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale
import java.util.zip.ZipInputStream

internal data class ScannedFile(
    val path: String,
    val text: String,
    val fromDrop: Boolean = false,
    val relativePath: String? = null,
) {
    fun configRelativePath(): String? {
        if (fromDrop) return null
        if (relativePath != null) return relativePath.takeIf(String::isNotEmpty)
        val clean = path.replace('\\', '/').trimStart('/')
        val stripped = if (clean.startsWith("config/", ignoreCase = true)) clean.substring("config/".length) else clean
        return stripped.trimStart('/').takeIf(String::isNotEmpty)
    }
}

internal data class ScanOutcome(
    val files: List<ScannedFile>,
    val skippedLarge: Int = 0,
    val skippedLimit: Boolean = false,
    val errors: List<String> = emptyList(),
)

internal object ConfigImportScanner {
    const val MAX_FILE_BYTES = 8 * 1024 * 1024
    const val MAX_ZIP_BYTES = 10 * 1024 * 1024
    const val MAX_ZIP_ENTRIES = 800
    const val MAX_ZIP_TOTAL_BYTES = 32 * 1024 * 1024
    const val MAX_SCAN_TOTAL_BYTES = 64 * 1024 * 1024
    const val MAX_SCANNED_FILES = 1500
    const val MAX_SCAN_DEPTH = 6

    private val SKIPPED_FOLDERS = setOf(
        "backup", "backups", "old", "history", ".trash", "repo", "repos", "cache", "caches", "logs", "gsm", "room-snapshots",
        "skyblockapi",
    )

    private val SKIPPED_FOLDER_SUFFIXES = listOf(
        "_backup", "-backup", "_backups", "-backups",
        "_repo", "-repo", "_repos", "-repos",
        "_cache", "-cache", "_caches", "-caches",
    )

    private val CONFIG_EXTENSIONS = setOf(".json", ".jsonc", ".json5")

    private class ScanBudget(
        val maxFileBytes: Int,
        val maxScannedFiles: Int,
        val maxTotalBytes: Int,
    ) {
        val collected = mutableListOf<ScannedFile>()
        val errors = mutableListOf<String>()
        var skippedLarge = 0
        var skippedLimit = false
        var totalBytes = 0
    }

    fun scanConfigDirectory(
        configDir: Path,
        maxFileBytes: Int = MAX_FILE_BYTES,
        maxScannedFiles: Int = MAX_SCANNED_FILES,
        maxTotalBytes: Int = MAX_SCAN_TOTAL_BYTES,
    ): ScanOutcome {
        val root = configDir.toAbsolutePath().normalize()
        if (!Files.exists(root) || !Files.isDirectory(root)) {
            return ScanOutcome(emptyList())
        }
        val realRoot = try {
            root.toRealPath()
        } catch (_: IOException) {
            return ScanOutcome(emptyList())
        }
        val budget = ScanBudget(maxFileBytes, maxScannedFiles, maxTotalBytes)
        walkBounded(
            dir = realRoot,
            realRoot = realRoot,
            prefix = "config",
            fromDrop = false,
            skipGsm = true,
            depth = 0,
            budget = budget,
        )
        return ScanOutcome(budget.collected.sortedBy { it.path }, budget.skippedLarge, budget.skippedLimit, budget.errors)
    }

    fun scanDroppedPaths(
        paths: List<Path>,
        maxFileBytes: Int = MAX_FILE_BYTES,
        maxScannedFiles: Int = MAX_SCANNED_FILES,
        maxTotalBytes: Int = MAX_SCAN_TOTAL_BYTES,
    ): ScanOutcome {
        val budget = ScanBudget(maxFileBytes, maxScannedFiles, maxTotalBytes)

        for (rawPath in paths) {
            if (budget.skippedLimit) break
            val normalized = rawPath.toAbsolutePath().normalize()
            if (!Files.exists(normalized, NOFOLLOW_LINKS)) continue
            if (Files.isSymbolicLink(normalized)) continue

            if (Files.isDirectory(normalized, NOFOLLOW_LINKS)) {
                val realRoot = try {
                    normalized.toRealPath()
                } catch (_: IOException) {
                    continue
                }
                val folderName = normalized.fileName?.toString().orEmpty()
                walkBounded(
                    dir = realRoot,
                    realRoot = realRoot,
                    prefix = folderName,
                    fromDrop = true,
                    skipGsm = false,
                    depth = 0,
                    budget = budget,
                )
                continue
            }

            if (!Files.isRegularFile(normalized, NOFOLLOW_LINKS)) continue
            val name = normalized.fileName?.toString().orEmpty()
            val lower = name.lowercase(Locale.ROOT)
            if (lower.endsWith(".zip")) {
                readZip(normalized, budget)
            } else if (isConfigFileName(lower)) {
                val size = try {
                    Files.size(normalized)
                } catch (_: IOException) {
                    continue
                }
                if (size > budget.maxFileBytes) {
                    budget.skippedLarge++
                    continue
                }
                val display = relativeDisplayForFile(normalized)
                readSingleFile(normalized, display, fromDrop = true, relativePath = null, budget = budget)
            }
        }

        return ScanOutcome(budget.collected.sortedBy { it.path }, budget.skippedLarge, budget.skippedLimit, budget.errors)
    }

    private fun relativeDisplayForFile(file: Path): String {
        val parentName = file.parent?.fileName?.toString()
        val fileName = file.fileName?.toString() ?: file.toString()
        return if (parentName.isNullOrEmpty()) fileName else "$parentName/$fileName"
    }

    private fun walkBounded(
        dir: Path,
        realRoot: Path,
        prefix: String,
        fromDrop: Boolean,
        skipGsm: Boolean,
        depth: Int,
        budget: ScanBudget,
    ) {
        if (budget.skippedLimit) return
        val children = try {
            Files.list(dir).use { stream ->
                stream.sorted(Comparator.comparing { it.fileName?.toString().orEmpty() }).toList()
            }
        } catch (_: IOException) {
            return
        }
        for (entry in children) {
            if (budget.skippedLimit) return
            val attrs = try {
                Files.readAttributes(entry, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            } catch (_: IOException) {
                continue
            }
            if (attrs.isSymbolicLink) continue
            val name = entry.fileName?.toString()?.lowercase(Locale.ROOT) ?: continue
            if (attrs.isDirectory) {
                val childDepth = depth + 1
                if (childDepth >= MAX_SCAN_DEPTH) continue
                if (isSkippedFolder(name, skipGsm)) continue
                if (!isInside(entry, realRoot)) continue
                walkBounded(entry, realRoot, prefix, fromDrop, skipGsm, childDepth, budget)
            } else if (attrs.isRegularFile) {
                if (!isConfigFileName(name)) continue
                if (!isInside(entry, realRoot)) continue
                if (attrs.size() > budget.maxFileBytes) {
                    budget.skippedLarge++
                    continue
                }
                val rel = realRoot.relativize(entry).toString().replace('\\', '/')
                val display = if (prefix.isEmpty()) rel else "$prefix/$rel"
                readSingleFile(entry, display, fromDrop, if (fromDrop) null else rel, budget)
            }
        }
    }

    private fun readSingleFile(
        path: Path,
        displayPath: String,
        fromDrop: Boolean,
        relativePath: String?,
        budget: ScanBudget,
    ) {
        if (budget.collected.size >= budget.maxScannedFiles) {
            budget.skippedLimit = true
            return
        }
        val remaining = budget.maxTotalBytes - budget.totalBytes
        if (remaining <= 0) {
            budget.skippedLimit = true
            return
        }
        val readCap = minOf(budget.maxFileBytes, remaining)
        val bytes = try {
            Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(readCap + 1) }
        } catch (_: IOException) {
            return
        }
        if (bytes.size > budget.maxFileBytes) {
            budget.skippedLarge++
            return
        }
        if (budget.totalBytes + bytes.size > budget.maxTotalBytes) {
            budget.skippedLimit = true
            return
        }
        budget.totalBytes += bytes.size
        budget.collected += ScannedFile(displayPath, String(bytes, StandardCharsets.UTF_8), fromDrop, relativePath)
    }

    private fun readZip(
        zipPath: Path,
        budget: ScanBudget,
    ) {
        val zipBytes = try {
            Files.newInputStream(zipPath, NOFOLLOW_LINKS).use { it.readNBytes(MAX_ZIP_BYTES + 1) }
        } catch (_: IOException) {
            budget.errors += "couldnt read ${zipPath.fileName}"
            return
        }
        if (zipBytes.size > MAX_ZIP_BYTES) {
            budget.skippedLarge++
            budget.errors += "${zipPath.fileName} is over 10 MB"
            return
        }
        var entriesRead = 0
        var zipTotalBytes = 0
        try {
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
                val buffer = ByteArray(8192)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val cleanPath = entry.name.replace('\\', '/').trimStart('/')
                    if (cleanPath.contains("..") || !isConfigFileName(cleanPath.lowercase(Locale.ROOT))) continue
                    val segments = cleanPath.split('/')
                    if (segments.dropLast(1).any { isSkippedFolder(it.lowercase(Locale.ROOT), skipGsm = false) }) continue
                    if (entriesRead >= MAX_ZIP_ENTRIES || budget.collected.size >= budget.maxScannedFiles) {
                        budget.skippedLimit = true
                        break
                    }
                    val baos = ByteArrayOutputStream()
                    var entryBytes = 0
                    var oversized = false
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        entryBytes += read
                        if (entryBytes > budget.maxFileBytes) {
                            oversized = true
                            break
                        }
                        if (zipTotalBytes + entryBytes > MAX_ZIP_TOTAL_BYTES || budget.totalBytes + entryBytes > budget.maxTotalBytes) {
                            budget.skippedLimit = true
                            return
                        }
                        baos.write(buffer, 0, read)
                    }
                    if (oversized) {
                        budget.skippedLarge++
                        continue
                    }
                    entriesRead++
                    zipTotalBytes += entryBytes
                    budget.totalBytes += entryBytes
                    budget.collected += ScannedFile(cleanPath, baos.toString(StandardCharsets.UTF_8), fromDrop = true)
                }
            }
        } catch (_: Exception) {
            budget.errors += "couldnt unpack ${zipPath.fileName}"
        }
    }

    internal fun isSkippedFolder(lowerName: String, skipGsm: Boolean): Boolean {
        if (lowerName == "gsm") return skipGsm
        if (lowerName in SKIPPED_FOLDERS) return true
        return SKIPPED_FOLDER_SUFFIXES.any { lowerName.endsWith(it) }
    }

    internal fun isConfigFileName(lowerName: String): Boolean =
        CONFIG_EXTENSIONS.any { lowerName.endsWith(it) }

    private fun isInside(candidate: Path, realRoot: Path): Boolean = try {
        candidate.toRealPath().startsWith(realRoot)
    } catch (_: IOException) {
        false
    }
}
