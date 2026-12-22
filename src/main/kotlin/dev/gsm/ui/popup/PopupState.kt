package dev.gsm.ui.popup

enum class PopupStyle { TOAST, BANNER }

data class PopupEntry(
    val id: Long,
    val style: PopupStyle,
    val title: String,
    val subtitle: String,
    val accentColor: Int,
    val createdAtMs: Long,
    val durationMs: Long,
    val tag: String?,
    val skipEntrance: Boolean = false,
    val urgent: Boolean = false,
) {
    init {
        require(durationMs > 0) { "Popup duration must be positive" }
    }

    private val fadeInMs = if (skipEntrance) 0.0 else FADE_IN_MS
    private val fadeScale = (durationMs / (fadeInMs + FADE_OUT_MS)).coerceAtMost(1.0)

    internal val slotKey: Any get() = if (tag != null) style to tag else id

    fun alpha(nowMs: Long): Float {
        val age = (nowMs - createdAtMs).toDouble()
        if (age < 0.0) return if (skipEntrance) 1f else 0f
        if (age >= durationMs) return 0f
        val enterWindow = fadeInMs * fadeScale
        val exitWindow = FADE_OUT_MS * fadeScale
        if (enterWindow > 0.0 && age < enterWindow) {
            val t = (age / enterWindow).coerceIn(0.0, 1.0).toFloat()
            val inv = 1f - t
            return 1f - inv * inv * inv
        }
        val remaining = durationMs - age
        if (exitWindow > 0.0 && remaining < exitWindow) {
            val t = ((exitWindow - remaining) / exitWindow).coerceIn(0.0, 1.0).toFloat()
            return 1f - t * t
        }
        return 1f
    }

    fun slideOffset(nowMs: Long): Float = 1f - alpha(nowMs)

    internal fun isExpired(nowMs: Long): Boolean = nowMs - createdAtMs >= durationMs

    private companion object {
        const val FADE_IN_MS = 200.0
        const val FADE_OUT_MS = 240.0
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
        trimToasts()
    }

    fun enqueue(
        style: PopupStyle,
        title: String,
        subtitle: String,
        accentColor: Int,
        nowMs: Long,
        durationMs: Long,
        tag: String?,
        urgent: Boolean = false,
        onNew: () -> Unit = {},
    ): PopupEntry {
        prune(nowMs)
        val existing = if (tag != null) entries.lastOrNull { it.tag == tag } else null
        val seamless = existing != null && existing.style == style && existing.alpha(nowMs) >= SEAMLESS_THRESHOLD
        val entry = PopupEntry(nextId, style, title, subtitle, accentColor, nowMs, durationMs, tag, skipEntrance = seamless, urgent = urgent)
        nextId++
        if (tag != null) entries.removeAll { it.tag == tag }
        entries.add(entry)
        if (style == PopupStyle.TOAST) trimToasts() else trimBanners()
        if (existing == null) onNew()
        return entry
    }

    fun active(nowMs: Long): List<PopupEntry> {
        prune(nowMs)
        return entries.toList()
    }

    fun discardInactive(nowMs: Long, enabled: (PopupStyle) -> Boolean) {
        entries.removeAll { it.isExpired(nowMs) || !enabled(it.style) }
    }

    fun clear() = entries.clear()

    private fun prune(nowMs: Long) {
        entries.removeAll { it.isExpired(nowMs) }
    }

    private fun trimToasts() = keepNewest(maxToasts) { it.style == PopupStyle.TOAST }

    private fun trimBanners() {
        keepNewest(maxBanners) { it.style == PopupStyle.BANNER && it.urgent }
        val urgentCount = entries.count { it.style == PopupStyle.BANNER && it.urgent }
        keepNewest((maxBanners - urgentCount).coerceAtLeast(1)) { it.style == PopupStyle.BANNER && !it.urgent }
    }

    private fun keepNewest(limit: Int, matches: (PopupEntry) -> Boolean) {
        entries.removeAll(entries.filter(matches).dropLast(limit).toSet())
    }

    companion object {
        const val DEFAULT_MAX_TOASTS = 5
        private const val SEAMLESS_THRESHOLD = 0.5f
    }
}
