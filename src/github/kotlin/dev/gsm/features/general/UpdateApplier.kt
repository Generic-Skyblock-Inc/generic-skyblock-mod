package dev.gsm.features.general

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.HexFormat

internal fun swapUpdate(oldJar: Path, stagedJar: Path, targetJar: Path, expectedSha256: String): Boolean {
    val sameJar = oldJar == targetJar
    if (!sameJar && Files.exists(targetJar, NOFOLLOW_LINKS)) {
        throw IOException("Update target already exists: $targetJar")
    }
    val temp = Files.createTempFile(targetJar.parent, ".gsm-update-", ".tmp")
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(Files.newInputStream(stagedJar, NOFOLLOW_LINKS), digest).use { input ->
            Files.copy(input, temp, REPLACE_EXISTING)
        }
        if (!MessageDigest.isEqual(HexFormat.of().parseHex(expectedSha256), digest.digest())) {
            throw SecurityException("GSM update SHA-256 mismatch")
        }
        if (sameJar) {
            Files.move(temp, targetJar, ATOMIC_MOVE, REPLACE_EXISTING)
            return true
        }
        Files.move(temp, targetJar, ATOMIC_MOVE)
    } finally {
        Files.deleteIfExists(temp)
    }
    return try {
        Files.delete(oldJar)
        true
    } catch (_: IOException) {
        false
    }
}

internal fun removeReplacedJar(runningJar: Path, marker: Path) {
    if (!Files.isRegularFile(marker, NOFOLLOW_LINKS)) return
    val name = Files.readString(marker).trim()
    val replaced = runningJar.resolveSibling(name).normalize()
    if (replaced == runningJar) return
    if (name.endsWith(".jar") && replaced.parent == runningJar.parent) Files.deleteIfExists(replaced)
    Files.delete(marker)
}
