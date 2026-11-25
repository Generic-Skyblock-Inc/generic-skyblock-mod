package dev.gsm.core.event

import dev.gsm.GsmMod
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.core.particles.ParticleOptions
import org.slf4j.LoggerFactory

class SoundPlayCheck internal constructor(val sound: SoundInstance) : GsmEvent {
    var cancelled = false
        private set

    fun cancel() {
        cancelled = true
    }
}

class ParticleSpawnCheck internal constructor() : GsmEvent {
    lateinit var particle: ParticleOptions
        private set
    var x = 0.0
        private set
    var y = 0.0
        private set
    var z = 0.0
        private set
    var cancelled = false
        private set

    internal fun reset(particle: ParticleOptions, x: Double, y: Double, z: Double) {
        this.particle = particle
        this.x = x
        this.y = y
        this.z = z
        cancelled = false
    }

    fun cancel() {
        cancelled = true
    }
}

object EffectHooks {
    private val logger = LoggerFactory.getLogger(EffectHooks::class.java)
    private val particleCheck = ParticleSpawnCheck()
    private var reportedFailure = false

    @JvmStatic
    fun cancelSound(sound: SoundInstance): Boolean {
        if (!GsmMod.events.hasSubscribers<SoundPlayCheck>()) return false
        return cancelSound(GsmMod.events, sound)
    }

    @JvmStatic
    fun cancelParticle(particle: ParticleOptions, x: Double, y: Double, z: Double): Boolean {
        if (!GsmMod.events.hasSubscribers<ParticleSpawnCheck>()) return false
        return cancelParticle(GsmMod.events, particle, x, y, z)
    }

    internal fun cancelSound(events: EventBus, sound: SoundInstance): Boolean = try {
        val check = SoundPlayCheck(sound)
        events.post(check)
        check.cancelled
    } catch (failure: Exception) {
        report("A sound handler failed", failure)
        false
    }

    internal fun cancelParticle(events: EventBus, particle: ParticleOptions, x: Double, y: Double, z: Double): Boolean = try {
        particleCheck.reset(particle, x, y, z)
        events.post(particleCheck)
        particleCheck.cancelled
    } catch (failure: Exception) {
        report("A particle handler failed", failure)
        false
    }

    private fun report(message: String, failure: Exception) {
        if (reportedFailure) {
            logger.debug(message, failure)
        } else {
            reportedFailure = true
            logger.warn(message, failure)
        }
    }
}
