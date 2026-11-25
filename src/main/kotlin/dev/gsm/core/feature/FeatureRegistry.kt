package dev.gsm.core.feature

class FeatureRegistry {
    private val entries = linkedMapOf<String, Feature>()
    private var started = false
    val features: List<Feature> get() = entries.values.toList()

    fun register(feature: Feature) {
        require(entries.putIfAbsent(feature.id, feature) == null) { "Duplicate feature ${feature.id}" }
        if (started) feature.start()
    }

    operator fun get(id: String): Feature? = entries[id]

    fun start() {
        if (started) return
        started = true
        entries.values.forEach(Feature::start)
    }
}
