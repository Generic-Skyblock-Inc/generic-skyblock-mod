package dev.gsm.ui.skija

import com.mojang.blaze3d.platform.NativeImage
import dev.gsm.features.general.ChatTabIcon
import io.github.humbleui.skija.Bitmap
import io.github.humbleui.skija.ColorAlphaType
import io.github.humbleui.skija.ColorType
import io.github.humbleui.skija.ImageInfo
import io.github.humbleui.skija.Paint
import io.github.humbleui.skija.PaintStrokeCap
import io.github.humbleui.skija.PaintStrokeJoin
import io.github.humbleui.skija.Surface
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import java.util.Locale

internal fun ChatTabIcon.toUiIcon(): UiIcon? = when (this) {
    ChatTabIcon.NONE -> null
    ChatTabIcon.CHAT -> UiIcon.CHAT
    ChatTabIcon.USERS -> UiIcon.USERS
    ChatTabIcon.SHIELD -> UiIcon.SHIELD
    ChatTabIcon.HOUSE -> UiIcon.HOUSE
    ChatTabIcon.MAIL -> UiIcon.MAIL
    ChatTabIcon.STAR -> UiIcon.STAR
    ChatTabIcon.SPARKLE -> UiIcon.SPARKLE
    ChatTabIcon.GIFT -> UiIcon.GIFT
    ChatTabIcon.FISH -> UiIcon.FISHING
    ChatTabIcon.SWORD -> UiIcon.SLAYERS
    ChatTabIcon.SKULL -> UiIcon.DUNGEONS
    ChatTabIcon.COINS -> UiIcon.ECONOMY
    ChatTabIcon.BELL -> UiIcon.BELL
    ChatTabIcon.TAG -> UiIcon.TAG
}

internal object HudIcons {
    private data class IconKey(val icon: UiIcon, val pixels: Int)

    private val textures = HashMap<IconKey, Identifier>()

    fun draw(graphics: GuiGraphicsExtractor, icon: UiIcon, x: Int, y: Int, size: Int, color: Int) {
        if (size <= 0 || color ushr 24 == 0 || !SkijaNatives.isReady) return
        val scale = Minecraft.getInstance().window.guiScale.coerceAtLeast(1)
        val pixels = (size * scale).coerceIn(1, UiIcons.MAX_IMAGE_SIZE)
        val texture = texture(icon, pixels)
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.scale(1f / scale, 1f / scale)
            graphics.blit(
                RenderPipelines.GUI_TEXTURED, texture,
                x * scale, y * scale, 0f, 0f, pixels, pixels, pixels, pixels, color,
            )
        } finally {
            pose.popMatrix()
        }
    }

    private fun texture(icon: UiIcon, pixels: Int): Identifier = textures.getOrPut(IconKey(icon, pixels)) {
        val coverage = rasterize(icon, pixels)
        val image = NativeImage(pixels, pixels, false)
        for (py in 0 until pixels) for (px in 0 until pixels) {
            val alpha = coverage[py * pixels + px].toInt() and 0xFF
            image.setPixel(px, py, (alpha shl 24) or 0xFFFFFF)
        }
        val name = icon.name.lowercase(Locale.ROOT)
        val id = Identifier.fromNamespaceAndPath("gsm", "hud_icon/${name}_$pixels")
        Minecraft.getInstance().textureManager.register(id, DynamicTexture({ id.toString() }, image))
        id
    }

    private fun rasterize(icon: UiIcon, pixels: Int): ByteArray {
        val info = ImageInfo(pixels, pixels, ColorType.ALPHA_8, ColorAlphaType.PREMUL)
        return Surface.makeRaster(info).use { surface ->
            val canvas = surface.canvas
            canvas.clear(0)
            canvas.scale(pixels / UiIcons.GRID, pixels / UiIcons.GRID)
            Paint().use { paint ->
                paint.isAntiAlias = true
                paint.mode = icon.paintMode
                paint.strokeWidth = icon.strokeWidth
                paint.strokeCap = PaintStrokeCap.ROUND
                paint.strokeJoin = PaintStrokeJoin.ROUND
                canvas.drawPath(UiIcons.path(icon), paint)
            }
            Bitmap().use { bitmap ->
                check(bitmap.allocPixels(info) && surface.readPixels(bitmap, 0, 0)) { "Cannot read HUD icon pixels" }
                checkNotNull(bitmap.readPixels()) { "Cannot read HUD icon pixels" }
            }
        }
    }
}
