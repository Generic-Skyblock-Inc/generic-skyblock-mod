package dev.gsm.ui.popup

enum class PopupStyle { TOAST, BANNER }

enum class ToastCorner { TOP_RIGHT, TOP_LEFT, BOTTOM_RIGHT, BOTTOM_LEFT }

data class PopupEntry(
    val id: Long,
    val style: PopupStyle,
    val title: String,
    val subtitle: String,
    val accentColor: Int,
    val createdAtMs: Long,
    val durationMs: Long,
    val tag: String?,
) {
    init {
        require(durationMs > 0) { "Popup duration must be positive" }
    }

    private val fadeScale = (durationMs / (FADE_IN_MS + FADE_OUT_MS)).coerceAtMost(1.0)

    fun alpha(nowMs: Long): Float {
        val age = nowMs - createdAtMs
        val entering = age / (FADE_IN_MS * fadeScale)
        val exiting = (durationMs.toDouble() - age) / (FADE_OUT_MS * fadeScale)
        val progress = minOf(entering, exiting).coerceIn(0.0, 1.0).toFloat()
        return progress * progress * (3f - 2f * progress)
    }

    fun slideOffset(nowMs: Long): Float = 1f - alpha(nowMs)

    internal fun isExpired(nowMs: Long): Boolean = nowMs - createdAtMs >= durationMs

    private companion object {
        const val FADE_IN_MS = 180.0
        const val FADE_OUT_MS = 280.0
    }
}

internal class PopupState(maxToasts: Int = DEFAULT_MAX_TOASTS, private val maxBanners: Int = 2) {
    private val entries = mutableListOf<PopupEntry>()
    private var nextId = 0L

    private var maxToasts = maxToasts

    init {
        require(maxToasts > 0 && maxBanners > 0)
    }

    fun setToastLimit(limit: Int, nowMs: Long) {
        require(limit > 0)
        if (limit == maxToasts) return
        prune(nowMs)
        maxToasts = limit
        trim(PopupStyle.TOAST, maxToasts)
    }

    fun enqueue(
        style: PopupStyle,
        title: String,
        subtitle: String,
        accentColor: Int,
        nowMs: Long,
        durationMs: Long,
        tag: String?,
    ): PopupEntry {
        val entry = PopupEntry(nextId, style, title, subtitle, accentColor, nowMs, durationMs, tag)
        nextId++
        prune(nowMs)
        if (tag != null) entries.removeAll { it.tag == tag }
        entries.add(entry)
        trim(style, if (style == PopupStyle.TOAST) maxToasts else maxBanners)
        return entry
    }

    fun active(nowMs: Long): List<PopupEntry> {
        prune(nowMs)
        return entries.toList()
    }

    fun clear() = entries.clear()

    private fun prune(nowMs: Long) {
        entries.removeAll { it.isExpired(nowMs) }
    }

    private fun trim(style: PopupStyle, limit: Int) {
        var excess = entries.count { it.style == style } - limit
        val iterator = entries.iterator()
        while (excess > 0 && iterator.hasNext()) {
            if (iterator.next().style == style) {
                iterator.remove()
                excess--
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_TOASTS = 5
    }
}
