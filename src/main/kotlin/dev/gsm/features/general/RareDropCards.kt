package dev.gsm.features.general

import dev.gsm.core.config.HudBounds
import dev.gsm.features.general.RareDropParser.Drop
import dev.gsm.ui.popup.PopupAnchor
import dev.gsm.ui.popup.PopupHud
import dev.gsm.ui.popup.PopupLayout
import dev.gsm.ui.popup.PopupSlot
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.SkijaNatives
import dev.gsm.ui.skija.SkijaSurface
import dev.gsm.ui.skija.UiAnim
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ColorUtil
import dev.gsm.util.formatCoins
import io.github.humbleui.skija.Canvas
import io.github.humbleui.skija.FilterBlurMode
import io.github.humbleui.skija.MaskFilter
import io.github.humbleui.skija.Paint
import io.github.humbleui.types.RRect
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.round
import kotlin.math.roundToInt

internal class RareDropNotice(
    val id: Long, val drop: Drop, val value: Double?, val icon: ItemStack?, val createdAtMs: Long, val durationMs: Long,
) {
    fun alpha(nowMs: Long): Float {
        val age = nowMs - createdAtMs
        if (age < 0 || age >= durationMs) return 0f
        if (age < FADE_IN_MS) {
            val inverse = 1f - age / FADE_IN_MS.toFloat()
            return 1f - inverse * inverse * inverse
        }
        val remaining = durationMs - age
        if (remaining < FADE_OUT_MS) {
            val t = 1f - remaining / FADE_OUT_MS.toFloat()
            return 1f - t * t
        }
        return 1f
    }

    fun remainingFraction(nowMs: Long): Float = ((durationMs - (nowMs - createdAtMs)).toFloat() / durationMs).coerceIn(0f, 1f)

    fun isExpired(nowMs: Long) = nowMs - createdAtMs >= durationMs

    private companion object {
        const val FADE_IN_MS = 220L
        const val FADE_OUT_MS = 320L
    }
}

internal object RareDropCards {
    private const val MAX_CARDS = 3
    private const val MIN_WIDTH = 220f
    private const val MAX_WIDTH = 360f
    private const val EDGE = 14f
    private const val GAP = 8f
    private const val SLIDE = 12f
    private const val PAD_X = 12f
    private const val PAD_Y = 10f
    private const val ICON = 34f
    private const val ICON_GAP = 11f
    private const val TIER_SIZE = 10.5f
    private const val ITEM_SIZE = 14.5f
    private const val DETAIL_SIZE = 11.5f
    private const val TIER_ROW = 13f
    private const val ITEM_ROW = 19f
    private const val DETAIL_ROW = 15f
    private const val ROW_GAP = 2f
    private const val COUNT_GAP = 5f
    private const val PROGRESS = 2f
    private const val SHADOW_X = 24f
    private const val SHADOW_TOP = 18f
    private const val SHADOW_BOTTOM = 30f
    private const val SEPARATOR = "  ·  "
    private const val COIN_COLOR = 0xFFFFC94D.toInt()
    private const val MAGIC_FIND_COLOR = 0xFF55FFFF.toInt()
    private const val MOTION_RATE = 16f
    private const val PREVIEW_ID = -1L
    private const val PREVIEW_REMAINING = .6f
    private const val PREVIEW_VALUE = 1_400_000.0
    private const val MIN_VISIBLE_ALPHA = 0.004f
    private const val SHADOW_SIGMA = 8f
    private const val SHADOW_OFFSET = 6f
    private const val SHADOW_COLOR = 0x66000000

    val SLOT = PopupSlot(MIN_WIDTH, PAD_Y * 2 + TIER_ROW + ROW_GAP + ITEM_ROW + ROW_GAP + DETAIL_ROW)

    private val logger = LoggerFactory.getLogger(RareDropCards::class.java)
    private val notices = mutableListOf<RareDropNotice>()
    private val surfaces = mutableMapOf<Long, CardSurface>()
    private val shownY = mutableMapOf<Long, Float>()
    private var nextId = 0L
    private var lastFrameNanos = 0L
    private var useSkija = true
    private var shadowPaint: Paint? = null
    private var shadowBlur: MaskFilter? = null

    private data class Segment(val text: String, val color: Int)

    private data class Signature(
        val width: Float, val height: Float, val pixelsPerUnit: Float, val fontGeneration: Long, val alphaStep: Int, val progressPixels: Int,
    )

    private class CardSurface(val surface: SkijaSurface) {
        var signature: Signature? = null
    }

    internal class Placed(val notice: RareDropNotice, val box: UiRect, val alpha: Float, val remaining: Float)

    fun show(drop: Drop, value: Double?, icon: ItemStack?, durationMs: Long) {
        require(durationMs > 0)
        Minecraft.getInstance().execute {
            notices += RareDropNotice(nextId++, drop, value, icon, nowMs(), durationMs)
            while (notices.size > MAX_CARDS) notices.removeAt(0)
            closeUnused()
        }
    }

    fun clear() {
        notices.clear()
        shownY.clear()
        closeUnused()
        lastFrameNanos = 0L
    }

    fun render(graphics: GuiGraphicsExtractor, bounds: HudBounds) {
        val nowNanos = System.nanoTime()
        val now = TimeUnit.NANOSECONDS.toMillis(nowNanos)
        if (notices.removeAll { it.isExpired(now) }) closeUnused()
        if (notices.isEmpty()) {
            lastFrameNanos = 0L
            return
        }
        val client = Minecraft.getInstance()
        val window = client.window
        val guiScale = window.guiScale
        if (window.width <= 0 || window.height <= 0 || guiScale <= 0) return
        val dt = UiAnim.seconds(lastFrameNanos, nowNanos).coerceAtMost(0.1f)
        lastFrameNanos = nowNanos
        val pixelsPerUnit = PopupHud.guiPerUnit(window) * guiScale * bounds.scale
        val anchor = PopupHud.anchor(bounds, SLOT, window)
        val skija = useSkija && SkijaNatives.isReady
        val placed = layout(notices, anchor, now, dt, measurer(skija))
        draw(graphics, placed, pixelsPerUnit, skija)
    }

    fun drawPreview(graphics: GuiGraphicsExtractor, rect: UiRect, alpha: Float) {
        val guiScale = Minecraft.getInstance().window.guiScale
        if (guiScale <= 0 || rect.w <= 0f) return
        val guiPerUnit = rect.w / SLOT.width
        val drop = Drop(RareDropParser.Tier.RARE, "Drop Cards")
        val notice = RareDropNotice(PREVIEW_ID, drop, PREVIEW_VALUE, null, 0L, 1L)
        val card = Placed(notice, rect.scaled(1f / guiPerUnit), alpha, PREVIEW_REMAINING)
        draw(graphics, listOf(card), guiPerUnit * guiScale, useSkija && SkijaNatives.isReady)
    }

    private fun measurer(skija: Boolean): (String, Float, Boolean) -> Float = if (skija) {
        { text, size, strong -> SkijaFonts.measureWidth(text, size, strong = strong) }
    } else {
        val font = Minecraft.getInstance().font
        { text, size, _ -> font.width(text) * size / 9f }
    }

    private fun draw(graphics: GuiGraphicsExtractor, placed: List<Placed>, pixelsPerUnit: Float, skija: Boolean) {
        val guiScale = Minecraft.getInstance().window.guiScale
        if (skija) {
            try {
                for (card in placed) {
                    val (surface, leftPx, topPx) = raster(card, pixelsPerUnit)
                    surface.blit(graphics, leftPx / guiScale, topPx / guiScale, guiScale)
                }
                drawIcons(graphics, placed, pixelsPerUnit / guiScale)
                return
            } catch (failure: RuntimeException) {
                disableSkija(failure)
            } catch (failure: LinkageError) {
                disableSkija(failure)
            }
        }
        drawFallback(graphics, placed, pixelsPerUnit / guiScale)
    }

    internal fun layout(
        notices: List<RareDropNotice>, anchor: PopupAnchor, now: Long, dt: Float, measure: (String, Float, Boolean) -> Float,
    ): List<Placed> {
        val result = mutableListOf<Placed>()
        if (notices.isEmpty()) return result
        val width = notices.maxOf { cardWidth(it, measure) }.coerceAtMost(anchor.viewportW - EDGE * 2)
        val x = anchor.x(width)
        val side = anchor.entrySide
        var edge = anchor.firstEdge
        for (notice in notices.asReversed()) {
            val height = cardHeight(notice)
            val targetY = anchor.top(edge, height)
            if (width <= ICON || !anchor.fits(targetY, height)) break
            val previous = shownY[notice.id]
            val settled = if (previous == null || dt <= 0f) targetY else UiAnim.approach(previous, targetY, dt, MOTION_RATE)
            shownY[notice.id] = settled
            val alpha = notice.alpha(now)
            val slide = SLIDE * (1f - alpha)
            if (alpha > MIN_VISIBLE_ALPHA) {
                result += Placed(notice, UiRect(x + side.dx * slide, settled + side.dy * slide, width, height), alpha, notice.remainingFraction(now))
            }
            edge = anchor.nextEdge(targetY, height, GAP)
        }
        shownY.keys.retainAll(notices.mapTo(mutableSetOf(), RareDropNotice::id))
        return result
    }

    private fun details(notice: RareDropNotice): List<Segment> = buildList {
        notice.value?.let { add(Segment("${formatCoins(it)} coins", COIN_COLOR)) }
        notice.drop.magicFind?.let {
            if (isNotEmpty()) add(Segment(SEPARATOR, UiTheme.muted))
            add(Segment("+$it magic find", MAGIC_FIND_COLOR))
        }
    }

    private fun countText(drop: Drop) = if (drop.amount > 1) "x${drop.amount}" else ""

    private fun cardHeight(notice: RareDropNotice): Float {
        val text = TIER_ROW + ROW_GAP + ITEM_ROW + if (details(notice).isEmpty()) 0f else ROW_GAP + DETAIL_ROW
        return PAD_Y * 2 + maxOf(text, ICON)
    }

    private fun cardWidth(notice: RareDropNotice, measure: (String, Float, Boolean) -> Float): Float {
        val drop = notice.drop
        val count = countText(drop)
        val item = measure(drop.item, ITEM_SIZE, true) + if (count.isEmpty()) 0f else COUNT_GAP + measure(count, DETAIL_SIZE, false)
        val tier = measure(drop.tier.label, TIER_SIZE, true)
        val detail = details(notice).sumOf { measure(it.text, DETAIL_SIZE, false).toDouble() }.toFloat()
        val content = maxOf(item, tier, detail)
        return (PAD_X * 2 + ICON + ICON_GAP + content + 2f).coerceIn(MIN_WIDTH, MAX_WIDTH)
    }

    private fun raster(card: Placed, pixelsPerUnit: Float): Triple<SkijaSurface, Float, Float> {
        val box = card.box
        val padX = ceil(SHADOW_X * pixelsPerUnit).toInt()
        val padTop = ceil(SHADOW_TOP * pixelsPerUnit).toInt()
        val padBottom = ceil(SHADOW_BOTTOM * pixelsPerUnit).toInt()
        val cached = surfaces.getOrPut(card.notice.id) { CardSurface(SkijaSurface("rare_drop/${card.notice.id}")) }
        val signature = Signature(
            box.w, box.h, pixelsPerUnit, SkijaFonts.generation, (card.alpha * 255f).roundToInt(),
            (card.remaining * box.w * pixelsPerUnit).roundToInt(),
        )
        if (signature != cached.signature) {
            val width = ceil(box.w * pixelsPerUnit).toInt() + padX * 2
            val height = ceil(box.h * pixelsPerUnit).toInt() + padTop + padBottom
            cached.surface.update(width, height) { canvas ->
                canvas.translate(padX.toFloat(), padTop.toFloat())
                canvas.scale(pixelsPerUnit, pixelsPerUnit)
                drawCard(UiDraw(canvas, 0f, 0f, pixelsPerUnit = pixelsPerUnit), card)
            }
            cached.signature = signature
        }
        return Triple(cached.surface, round(box.x * pixelsPerUnit) - padX, round(box.y * pixelsPerUnit) - padTop)
    }

    private fun drawCard(draw: UiDraw, card: Placed) {
        val notice = card.notice
        val drop = notice.drop
        val box = UiRect(0f, 0f, card.box.w, card.box.h)
        val radius = UiTheme.cardRadius
        val tierColor = PopupLayout.readable(drop.tierArgb)
        drawShadow(draw.canvas, box, radius, card.alpha)
        draw.faded(box, card.alpha) {
            draw.fill(box, UiTheme.panel, radius)
            draw.clipped(box, radius) {
                draw.gradient(UiRect(0f, 0f, box.w * 0.55f, box.h), intArrayOf(ColorUtil.withAlpha(tierColor, 0x1C), 0), radius = 0f)
                val fill = box.w * card.remaining
                if (fill > 0.5f) draw.fill(UiRect(0f, box.h - PROGRESS, fill, PROGRESS), tierColor)
            }
            draw.border(box, UiTheme.outline, radius)

            val icon = iconBox(box)
            draw.fill(icon, ColorUtil.withAlpha(tierColor, 0x24), UiTheme.controlRadius)
            draw.border(icon, ColorUtil.withAlpha(tierColor, 0x66), UiTheme.controlRadius)
            if (notice.icon == null) drawGem(draw, icon, tierColor)

            val textX = PAD_X + ICON + ICON_GAP
            val textW = box.w - textX - PAD_X
            var top = textTop(box, notice)
            draw.text(drop.tier.label, textX, top + TIER_ROW / 2f, tierColor, TIER_SIZE, maxWidth = textW, strong = true)
            top += TIER_ROW + ROW_GAP
            val count = countText(drop)
            val countW = if (count.isEmpty()) 0f else SkijaFonts.measureWidth(count, DETAIL_SIZE) + COUNT_GAP
            val itemW = SkijaFonts.measureWidth(drop.item, ITEM_SIZE, strong = true).coerceAtMost(textW - countW)
            draw.text(drop.item, textX, top + ITEM_ROW / 2f, PopupLayout.readable(drop.itemArgb), ITEM_SIZE, maxWidth = textW - countW, strong = true)
            if (count.isNotEmpty()) draw.text(count, textX + itemW + COUNT_GAP, top + ITEM_ROW / 2f + 1f, UiTheme.secondary, DETAIL_SIZE)
            top += ITEM_ROW + ROW_GAP
            var x = textX
            for (segment in details(notice)) {
                draw.text(segment.text, x, top + DETAIL_ROW / 2f, segment.color, DETAIL_SIZE, maxWidth = textX + textW - x)
                x += SkijaFonts.measureWidth(segment.text, DETAIL_SIZE)
            }
        }
    }

    private fun drawShadow(canvas: Canvas, box: UiRect, radius: Float, alpha: Float) {
        val paint = shadowPaint ?: Paint().setAntiAlias(true).also { shadowPaint = it }
        val blur = shadowBlur ?: MaskFilter.makeBlur(FilterBlurMode.NORMAL, SHADOW_SIGMA).also { shadowBlur = it }
        paint.color = ColorUtil.scaleAlpha(SHADOW_COLOR, alpha)
        paint.maskFilter = blur
        canvas.drawRRect(RRect.makeXYWH(box.x, box.y + SHADOW_OFFSET, box.w, box.h, radius), paint)
    }

    private fun drawGem(draw: UiDraw, icon: UiRect, color: Int) {
        val half = icon.w * 0.16f
        val canvas = draw.canvas
        val saved = canvas.save()
        try {
            canvas.translate(icon.cx, icon.cy)
            canvas.rotate(45f)
            draw.fill(UiRect(-half, -half, half * 2, half * 2), color, 2f)
        } finally {
            canvas.restoreToCount(saved)
        }
    }

    private fun iconBox(box: UiRect) = UiRect(PAD_X, (box.h - PROGRESS - ICON) / 2f, ICON, ICON)

    private fun textTop(box: UiRect, notice: RareDropNotice): Float {
        val text = TIER_ROW + ROW_GAP + ITEM_ROW + if (details(notice).isEmpty()) 0f else ROW_GAP + DETAIL_ROW
        return (box.h - PROGRESS - text) / 2f
    }

    private fun drawIcons(graphics: GuiGraphicsExtractor, placed: List<Placed>, guiPerUnit: Float) {
        for (card in placed) {
            val stack = card.notice.icon ?: continue
            if (card.alpha < 0.5f) continue
            val icon = iconBox(card.box.copy(x = 0f, y = 0f))
            val itemScale = (ICON - 10f) / 16f * guiPerUnit
            val pose = graphics.pose()
            pose.pushMatrix()
            try {
                pose.translate((card.box.x + icon.cx) * guiPerUnit, (card.box.y + icon.cy) * guiPerUnit)
                pose.scale(itemScale, itemScale)
                graphics.item(stack, -8, -8)
            } finally {
                pose.popMatrix()
            }
        }
    }

    private fun drawFallback(graphics: GuiGraphicsExtractor, placed: List<Placed>, guiPerUnit: Float) {
        val font = Minecraft.getInstance().font
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.scale(guiPerUnit, guiPerUnit)
            for (card in placed) {
                val box = card.box
                val alpha = card.alpha
                val drop = card.notice.drop
                val x0 = box.x.roundToInt()
                val y0 = box.y.roundToInt()
                graphics.fill(x0, y0, ceil(box.right).toInt(), ceil(box.bottom).toInt(), ColorUtil.scaleAlpha(UiTheme.panel, alpha))
                val fill = x0 + (box.w * card.remaining).roundToInt()
                graphics.fill(x0, ceil(box.bottom).toInt() - 2, fill, ceil(box.bottom).toInt(), ColorUtil.scaleAlpha(PopupLayout.readable(drop.tierArgb), alpha))
                val textX = x0 + (PAD_X + ICON + ICON_GAP).roundToInt()
                var y = y0 + textTop(box, card.notice).roundToInt() + 2
                graphics.text(font, drop.tier.label, textX, y, ColorUtil.scaleAlpha(PopupLayout.readable(drop.tierArgb), alpha), false)
                y += (TIER_ROW + ROW_GAP).roundToInt()
                val item = listOf(drop.item, countText(drop)).filter(String::isNotEmpty).joinToString(" ")
                graphics.text(font, item, textX, y + 4, ColorUtil.scaleAlpha(PopupLayout.readable(drop.itemArgb), alpha), false)
                y += (ITEM_ROW + ROW_GAP).roundToInt()
                val detail = details(card.notice).joinToString("") { it.text }
                if (detail.isNotEmpty()) graphics.text(font, detail, textX, y + 3, ColorUtil.scaleAlpha(UiTheme.secondary, alpha), false)
            }
        } finally {
            pose.popMatrix()
        }
        drawIcons(graphics, placed, guiPerUnit)
    }

    private fun closeUnused() = closeSurfaces(notices.mapTo(mutableSetOf(), RareDropNotice::id))

    private fun closeSurfaces(keep: Set<Long>) {
        val iterator = surfaces.iterator()
        while (iterator.hasNext()) {
            val (id, cached) = iterator.next()
            if (id in keep) continue
            iterator.remove()
            cached.surface.close()
        }
    }

    private fun disableSkija(failure: Throwable) {
        useSkija = false
        closeSurfaces(emptySet())
        shadowPaint?.close()
        shadowPaint = null
        shadowBlur?.close()
        shadowBlur = null
        logger.warn("Could not render GSM rare drop cards with Skija. Using Minecraft's HUD renderer.", failure)
    }

    private fun nowMs() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())
}
