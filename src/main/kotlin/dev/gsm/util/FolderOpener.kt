package dev.gsm.util

import com.mojang.blaze3d.Blaze3D
import net.minecraft.util.Util
import org.slf4j.LoggerFactory
import java.awt.GraphicsEnvironment
import java.nio.file.Path

object FolderOpener {
    private val logger = LoggerFactory.getLogger(FolderOpener::class.java)

    fun open(folder: Path) {
        if (GraphicsEnvironment.isHeadless()) return
        try {
            val legacy = try {
                Util.OS::class.java.getMethod("openPath", Path::class.java)
            } catch (_: NoSuchMethodException) {
                null
            }
            if (legacy != null) legacy.invoke(Util.getPlatform(), folder)
            else Blaze3D::class.java.getMethod("openPath", Path::class.java).invoke(null, folder)
        } catch (error: ReflectiveOperationException) {
            logger.warn("Could not open folder {}", folder, error)
        }
    }
}
