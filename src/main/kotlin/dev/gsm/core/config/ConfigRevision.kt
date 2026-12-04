package dev.gsm.core.config

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

class ConfigRevision {
    private val counter = AtomicLong()
    private val followers = CopyOnWriteArrayList<ConfigRevision>()

    val value: Long get() = counter.get()

    fun bump() {
        counter.incrementAndGet()
        followers.forEach(ConfigRevision::bump)
    }

    fun feed(follower: ConfigRevision) {
        followers.addIfAbsent(follower)
    }
}
