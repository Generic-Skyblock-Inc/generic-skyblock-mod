package dev.gsm.features.general

import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.HexFormat
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.concurrent.TimeUnit

fun main(args: Array<String>?) {
    if (args == null || args.size != 5) return
    val helperDir = System.getProperty("gsm.applierDir")
    if (helperDir != null) {
        val root = Path.of(helperDir)
        var path = root.resolve("dev/gsm/features/general/UpdateApplierKt.class")
        try {
            while (path != null) {
                Files.deleteIfExists(path)
                if (root.equals(path)) break
                path = path.parent
            }
        } catch (_: IOException) {
        }
    }
    val parent = ProcessHandle.of(java.lang.Long.parseLong(args[0]))
    if (parent.isPresent) parent.get().onExit().get(60, TimeUnit.SECONDS)

    val oldJar = Path.of(args[1])
    val stagedJar = Path.of(args[2])
    val targetJar = Path.of(args[3])
    var attempts = 20
    while (true) {
        try {
            swapUpdate(oldJar, stagedJar, targetJar, args[4])
            break
        } catch (failure: IOException) {
            if (--attempts == 0) throw failure
            Thread.sleep(250)
        }
    }

    try {
        Files.deleteIfExists(stagedJar)
    } catch (_: IOException) {
    }
}

internal fun swapUpdate(oldJar: Path?, stagedJar: Path?, targetJar: Path?, expectedSha256: String?) {
    if (oldJar == null || stagedJar == null || targetJar == null || expectedSha256 == null) throw IOException("Missing update path or SHA-256")
    val sameJar = oldJar.equals(targetJar)
    if (!sameJar && Files.exists(targetJar, NOFOLLOW_LINKS)) {
        throw IOException("Update target already exists: " + targetJar)
    }
    val temp = Files.createTempFile(targetJar.parent, ".gsm-update-", ".tmp")
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        val input = DigestInputStream(Files.newInputStream(stagedJar, NOFOLLOW_LINKS), digest)
        try {
            Files.copy(input, temp, REPLACE_EXISTING)
        } finally {
            input.close()
        }
        if (!MessageDigest.isEqual(HexFormat.of().parseHex(expectedSha256), digest.digest())) {
            throw SecurityException("GSM update SHA-256 mismatch")
        }
        if (sameJar) {
            Files.move(temp, targetJar, ATOMIC_MOVE, REPLACE_EXISTING)
        } else {
            Files.move(temp, targetJar, ATOMIC_MOVE)
            try {
                Files.delete(oldJar)
            } catch (failure: IOException) {
                Files.deleteIfExists(targetJar)
                throw failure
            }
        }
    } finally {
        Files.deleteIfExists(temp)
    }
}
