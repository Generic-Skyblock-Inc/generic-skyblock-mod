package dev.gsm.features.fishing

internal class ShownParts<E>(private val parts: List<E>, private val stop: (E) -> Unit) {
    private var shown = emptySet<E>()

    fun update(shows: (E) -> Boolean) {
        val now = parts.filterTo(LinkedHashSet(), shows)
        shown.filterNot(now::contains).forEach(stop)
        shown = now
    }

    fun stopAll() {
        parts.forEach(stop)
        shown = emptySet()
    }
}
