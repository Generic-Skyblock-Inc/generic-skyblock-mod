package dev.gsm.features.render

internal enum class NoRenderParticle(val label: String, val ids: Set<String>) {
    EXPLOSIONS("Explosions", setOf("explosion", "explosion_emitter", "gust", "gust_emitter_large")),
    FLAME_AND_SMOKE("Flame and Smoke", setOf("flame", "small_flame", "soul_fire_flame", "smoke", "large_smoke")),
    PORTAL("Portal", setOf("portal", "reverse_portal")),
}

internal data class HiddenParticles(val groups: Set<String>, val picked: Set<String>) {
    val ids: Set<String> = NoRenderParticle.entries.filter { it.label in groups }.flatMapTo(picked.toMutableSet()) { it.ids }

    fun hide(changed: Set<String>): HiddenParticles = copy(picked = picked + (changed - ids))

    fun show(changed: Set<String>): HiddenParticles {
        val split = NoRenderParticle.entries.filter { it.label in groups && it.ids.any(changed::contains) }
        return HiddenParticles(groups - split.map { it.label }.toSet(), picked + split.flatMap { it.ids } - changed)
    }

    companion object {
        val NONE = HiddenParticles(emptySet(), emptySet())
    }
}

internal data class ParticleRow(val id: String, val label: String)

internal object NoRenderParticles {
    const val BLOCK_ID = "block"
    private val separators = Regex("""[\s,]+""")

    fun parse(stored: String): Set<String> = stored.split(separators).filterTo(sortedSetOf(), String::isNotEmpty)

    fun format(ids: Set<String>): String = ids.sorted().joinToString(",")

    fun rows(ids: Collection<String>): List<ParticleRow> = ids.map { ParticleRow(it, label(it)) }.sortedBy(ParticleRow::label)

    fun search(rows: List<ParticleRow>, query: String): List<ParticleRow> {
        val words = query.lowercase().split(separators).filter(String::isNotEmpty)
        return if (words.isEmpty()) rows else rows.filter { row -> words.all { it in row.id || it in row.label.lowercase() } }
    }

    fun label(id: String): String = id.split('_', '/', ':').joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }
}
