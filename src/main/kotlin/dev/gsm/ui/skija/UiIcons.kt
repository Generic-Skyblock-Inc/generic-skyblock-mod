package dev.gsm.ui.skija

import dev.gsm.core.feature.Category
import io.github.humbleui.skija.ColorAlphaType
import io.github.humbleui.skija.ColorType
import io.github.humbleui.skija.Image
import io.github.humbleui.skija.ImageInfo
import io.github.humbleui.skija.Paint
import io.github.humbleui.skija.PaintMode
import io.github.humbleui.skija.PaintStrokeCap
import io.github.humbleui.skija.PaintStrokeJoin
import io.github.humbleui.skija.Path
import io.github.humbleui.skija.Surface

internal enum class UiIcon(
    val pathData: String, val paintMode: PaintMode = PaintMode.STROKE, val strokeWidth: Float = UiIcons.STROKE_WIDTH,
) {
    CLOSE("M4 4L20 20 M20 4L4 20", strokeWidth = 2.8f),
    CHECK("M5 12.4L9.8 17.2 M9.8 17.2L19.2 6.8", strokeWidth = 3.2f),
    ARROW_RIGHT("M4 12H19 M13.6 6.4L19.6 12 M13.6 17.6L19.6 12", strokeWidth = 2.6f),
    GENERAL(
        "M12 6a2 2 0 1 0 4 0a2 2 0 1 0 -4 0 " +
        "M4 6l8 0 " +
        "M16 6l4 0 " +
        "M6 12a2 2 0 1 0 4 0a2 2 0 1 0 -4 0 " +
        "M4 12l2 0 " +
        "M10 12l10 0 " +
        "M15 18a2 2 0 1 0 4 0a2 2 0 1 0 -4 0 " +
        "M4 18l11 0 " +
        "M19 18l1 0",
    ),
    DUNGEONS(
        "M5 14.5V7a3 3 0 0 1 3-3h8a3 3 0 0 1 3 3v7.5l-3 1.5v3a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1v-3z M9 10h.75 M14.25 10H15 M12 16.75h.05",
    ),
    FISHING(
        "M16.69 7.44a6.973 6.973 0 0 0 -1.69 4.56c0 1.747 .64 3.345 1.699 4.571 " +
        "M2 9.504c7.715 8.647 14.75 10.265 20 2.498c-5.25 -7.761 -12.285 -6.142 -20 2.504 " +
        "M18 11v.01 " +
        "M11.5 10.5c-.667 1 -.667 2 0 3",
    ),
    MINING(
        "M3 6.75C7.25 2.75 12.25 3 16 5.5c3 2 4.75 5.25 4 9.5l-2.5-2.5c-.45-1.5-1.4-2.75-2.85-3.7 " +
        "l-7.4 11.4a1.5 1.5 0 0 1-2.5-1.65L12.1 7.25c-2-1-4.25-1.1-6.35-.9z",
        PaintMode.FILL,
    ),
    FARMING(
        "M12 2.25c3.4 2.15 3.1 4.75 0 6.65-3.1-1.9-3.4-4.5 0-6.65z " +
        "M10.9 8.5h2.2v12a1.1 1.1 0 0 1-2.2 0z " +
        "M5.4 7.25c3.35.25 5.65 2.1 6.6 5.4-3.9 0-6.6-2.15-6.6-5.4z " +
        "M18.6 7.25c0 3.25-2.7 5.4-6.6 5.4.95-3.3 3.25-5.15 6.6-5.4z " +
        "M5.4 12.75c3.35.25 5.65 2.1 6.6 5.4-3.9 0-6.6-2.15-6.6-5.4z " +
        "M18.6 12.75c0 3.25-2.7 5.4-6.6 5.4.95-3.3 3.25-5.15 6.6-5.4z",
        PaintMode.FILL,
    ),
    FORAGING("M12 21v-5 M6 17h12l-4-5h3l-5-8-5 8h3z"),
    RIFT("M12 4a8 8 0 1 0 8 8 M12 8a4 4 0 1 1 -4 4 M12 12h.01"),
    COMBAT(
        "M4.5 17.25 9 7.5 M9 19.75 14.5 4.5 M15.25 17.25 19.5 7.75",
    ),
    ECONOMY(
        "M9 14c0 1.657 2.686 3 6 3s6 -1.343 6 -3s-2.686 -3 -6 -3s-6 1.343 -6 3 " +
        "M9 14v4c0 1.656 2.686 3 6 3s6 -1.344 6 -3v-4 " +
        "M3 6c0 1.072 1.144 2.062 3 2.598s4.144 .536 6 0c1.856 -.536 3 -1.526 3 -2.598c0 -1.072 -1.144 -2.062 -3 -2.598s-4.144 -.536 -6 0c-1.856 .536 -3 1.526 -3 2.598 " +
        "M3 6v10c0 .888 .772 1.45 2 2 " +
        "M3 11c0 .888 .772 1.45 2 2",
    ),
    RENDER(
        "M12 3.375 21 8.625 12 13.875 3 8.625z M3 12l9 5.25L21 12v2.625l-9 5.25-9-5.25z",
        PaintMode.FILL,
    ),
    CHAT(
        "M8 9h8 " +
        "M8 13h6 " +
        "M18 4a3 3 0 0 1 3 3v8a3 3 0 0 1 -3 3h-5l-5 3v-3h-2a3 3 0 0 1 -3 -3v-8a3 3 0 0 1 3 -3h12",
    ),
    CRIMSON(
        "M12 10.941c2.333 -3.308 .167 -7.823 -1 -8.941c0 3.395 -2.235 5.299 -3.667 6.706c-1.43 1.408 -2.333 3.294 -2.333 5.588c0 3.704 3.134 6.706 7 6.706c3.866 0 7 -3.002 7 -6.706c0 -1.712 -1.232 -4.403 -2.333 -5.588c-2.084 3.353 -3.257 3.353 -4.667 2.235",
    ),
    EVENTS(
        "M4 7a2 2 0 0 1 2 -2h12a2 2 0 0 1 2 2v12a2 2 0 0 1 -2 2h-12a2 2 0 0 1 -2 -2l0 -12 " +
        "M16 3l0 4 " +
        "M8 3l0 4 " +
        "M4 11l16 0 " +
        "M8 15h2v2h-2l0 -2",
    ),
    HUD("M3.5 16.5a8.5 8.5 0 0 1 17 0z M12 16.5l3.75 -5.5"),
    INVENTORY("M4 10a4 4 0 0 1 4 -4h8a4 4 0 0 1 4 4v8a1 1 0 0 1 -1 1h-14a1 1 0 0 1 -1 -1z M4 12.5h16 M12 11v3"),
    HUD_EDITOR(
        "M4 6a2 2 0 0 1 2 -2h12a2 2 0 0 1 2 2v12a2 2 0 0 1 -2 2h-12a2 2 0 0 1 -2 -2l0 -12 " +
        "M4 9h8 " +
        "M12 15h8 " +
        "M12 4v16",
    ),
    GRID("M4 7a3 3 0 0 1 3-3h10a3 3 0 0 1 3 3v10a3 3 0 0 1-3 3H7a3 3 0 0 1-3-3z M4 12h16 M12 4v16"),
    UNDO("M9 5l-5 5 5 5 M4 10h10a5 5 0 0 1 0 10h-2"),
    RESET("M4 6v5h5 M4.8 10a8 8 0 1 1 .4 6"),
    SETTINGS(
        "M10.325 4.317c.426 -1.756 2.924 -1.756 3.35 0a1.724 1.724 0 0 0 2.573 1.066c1.543 -.94 3.31 .826 2.37 2.37a1.724 " +
        "1.724 0 0 0 1.065 2.572c1.756 .426 1.756 2.924 0 3.35a1.724 1.724 0 0 0 -1.066 2.573c.94 1.543 -.826 3.31 -2.37 " +
        "2.37a1.724 1.724 0 0 0 -2.572 1.065c-.426 1.756 -2.924 1.756 -3.35 0a1.724 1.724 0 0 0 -2.573 -1.066c-1.543 .94 " +
        "-3.31 -.826 -2.37 -2.37a1.724 1.724 0 0 0 -1.065 -2.572c-1.756 -.426 -1.756 -2.924 0 -3.35a1.724 1.724 0 0 0 1.066 " +
        "-2.573c-.94 -1.543 .826 -3.31 2.37 -2.37c1 .608 2.296 .07 2.572 -1.065 " +
        "M9 12a3 3 0 1 0 6 0a3 3 0 0 0 -6 0",
    ),
    USERS(
        "M16 21v-2a4 4 0 0 0 -4 -4H6a4 4 0 0 0 -4 4v2 " +
        "M9 7a4 4 0 1 0 0 8a4 4 0 1 0 0 -8 " +
        "M22 21v-2a4 4 0 0 0 -3 -3.87 " +
        "M16 3.13a4 4 0 0 1 0 7.75",
    ),
    SHIELD("M12 3l8 4v5c0 5 -3.5 7.5 -8 9c-4.5 -1.5 -8 -4 -8 -9v-5l8 -4z"),
    HOUSE("M3 10.5l9 -7.5l9 7.5 M5 9.5v10.5h14v-10.5 M9 20v-6h6v6"),
    MAIL("M3 6a2 2 0 0 1 2 -2h14a2 2 0 0 1 2 2v12a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2z M3 7l9 6l9 -6"),
    STAR("M12 3l2.9 5.9l6.5 .9l-4.7 4.6l1.1 6.5l-5.8 -3.1l-5.8 3.1l1.1 -6.5l-4.7 -4.6l6.5 -.9z"),
    SPARKLE("M12 3l2.2 6.8l6.8 2.2l-6.8 2.2l-2.2 6.8l-2.2 -6.8l-6.8 -2.2l6.8 -2.2z"),
    GIFT(
        "M3 8h18v4h-18z M5 12v8a1 1 0 0 0 1 1h12a1 1 0 0 0 1 -1v-8 M12 8v13 " +
        "M12 8h-3.5a2.5 2.5 0 0 1 0 -5c2.2 0 3.5 2.2 3.5 5 " +
        "M12 8h3.5a2.5 2.5 0 0 0 0 -5c-2.2 0 -3.5 2.2 -3.5 5",
    ),
    BELL("M6 10a6 6 0 1 1 12 0c0 5 2 6.5 2 6.5h-16s2 -1.5 2 -6.5 M10 20a2 2 0 0 0 4 0"),
    TAG(
        "M3 7v5.5a2 2 0 0 0 .6 1.4l6.5 6.5a2 2 0 0 0 2.8 0l5.5 -5.5a2 2 0 0 0 0 -2.8l-6.5 -6.5a2 2 0 0 0 -1.4 -.6h-5.5a2 2 0 0 0 -2 2z M8 8h.01",
    ),
    PLUS("M12 5v14 M5 12h14", strokeWidth = 2.6f),
    EYE("M2 12s3.5 -6 10 -6s10 6 10 6s-3.5 6 -10 6s-10 -6 -10 -6z M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0 -6"),
    EYE_OFF(
        "M3 3l18 18 M10.6 10.6a2 2 0 0 0 2.8 2.8 " +
        "M9.4 5.3a11 11 0 0 1 2.6 -.3c6.5 0 10 7 10 7a18 18 0 0 1 -3.4 4.2 " +
        "M6.6 6.6a18 18 0 0 0 -4.6 5.4s3.5 7 10 7a10.5 10.5 0 0 0 4.4 -.9",
    );
}

internal val Category.icon
    get() = when (this) {
        Category.GENERAL -> UiIcon.GENERAL
        Category.HUD -> UiIcon.HUD
        Category.INVENTORY -> UiIcon.INVENTORY
        Category.CHAT -> UiIcon.CHAT
        Category.RENDER -> UiIcon.RENDER
        Category.ECONOMY -> UiIcon.ECONOMY
        Category.DUNGEONS -> UiIcon.DUNGEONS
        Category.COMBAT -> UiIcon.COMBAT
        Category.MINING -> UiIcon.MINING
        Category.FARMING -> UiIcon.FARMING
        Category.FISHING -> UiIcon.FISHING
        Category.FORAGING -> UiIcon.FORAGING
        Category.CRIMSON -> UiIcon.CRIMSON
        Category.RIFT -> UiIcon.RIFT
        Category.EVENTS -> UiIcon.EVENTS
        Category.SETTINGS -> UiIcon.SETTINGS
    }

internal object UiIcons {
    const val SIZE = 16f
    const val GRID = 24f
    const val STROKE_WIDTH = 2.25f
    const val MAX_IMAGE_SIZE = 128

    private data class ImageKey(val icon: UiIcon, val width: Int, val height: Int)

    private val paths = mutableMapOf<UiIcon, Path>()
    private val images = object : LinkedHashMap<ImageKey, Image>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ImageKey, Image>): Boolean {
            if (size <= 64) return false
            eldest.value.close()
            return true
        }
    }

    fun path(icon: UiIcon): Path = paths.getOrPut(icon) {
        checkNotNull(Path.makeFromSVGString(icon.pathData)) { "Invalid path for $icon" }
    }

    fun image(icon: UiIcon, width: Int, height: Int): Image = images.getOrPut(ImageKey(icon, width, height)) {
        val info = ImageInfo(width, height, ColorType.ALPHA_8, ColorAlphaType.PREMUL)
        Surface.makeRaster(info).use { surface ->
            val canvas = surface.canvas
            canvas.clear(0)
            canvas.scale(width / GRID, height / GRID)
            Paint().use { paint ->
                paint.isAntiAlias = true
                paint.mode = icon.paintMode
                paint.strokeWidth = icon.strokeWidth
                paint.strokeCap = PaintStrokeCap.ROUND
                paint.strokeJoin = PaintStrokeJoin.ROUND
                canvas.drawPath(path(icon), paint)
            }
            surface.makeImageSnapshot()
        }
    }

    fun close() {
        images.values.forEach(Image::close)
        images.clear()
        paths.values.forEach(Path::close)
        paths.clear()
    }
}
