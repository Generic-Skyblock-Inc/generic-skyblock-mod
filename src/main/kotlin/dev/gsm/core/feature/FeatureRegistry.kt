package dev.gsm.core.feature

import dev.gsm.core.config.ConfigRevision

class FeatureRegistry {
    private val entries = linkedMapOf<String, Feature>()
    private var started = false
    val features: List<Feature>
        @Synchronized get() = entries.values.toList()
    private val revision = ConfigRevision()
    internal val configRevision: Long get() = revision.value

    fun register(feature: Feature) {
        val startNow = synchronized(this) {
            require(entries.putIfAbsent(feature.id, feature) == null) { "Duplicate feature ${feature.id}" }
            feature.configRevision.feed(revision)
            revision.bump()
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

    fun disableAll(): Int {
        val disabled = features.filter { it.toggleable && it.enabled }
        disabled.forEach { it.enabled = false }
        return disabled.size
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
