package dev.gsm.core.feature

class FeatureRegistry {
    private val entries = linkedMapOf<String, Feature>()
    private var started = false
    val features: List<Feature>
        @Synchronized get() = entries.values.toList()
    internal val configRevision: Long
        @Synchronized get() = entries.size + entries.values.sumOf(Feature::configRevision)

    fun register(feature: Feature) {
        val startNow = synchronized(this) {
            require(entries.putIfAbsent(feature.id, feature) == null) { "Duplicate feature ${feature.id}" }
            started
        }
        if (startNow) feature.start()
    }

    @Synchronized
    operator fun get(id: String): Feature? = entries[id]

    fun start() {
        val toStart = synchronized(this) {
            if (started) return
            started = true
            entries.values.toList()
        }
        toStart.forEach(Feature::start)
    }

    fun stop() {
        val toStop = synchronized(this) {
            if (!started) return
            started = false
            entries.values.toList()
        }
        toStop.forEach { feature ->
            try {
                feature.stop()
            } catch (failure: Exception) {
                org.slf4j.LoggerFactory.getLogger(FeatureRegistry::class.java).warn("Could not stop {}", feature.id, failure)
            }
        }
    }
}
