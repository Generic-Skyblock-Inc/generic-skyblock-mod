package dev.gsm.core.event

import dev.gsm.GsmMod
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.core.particles.ParticleOptions
import net.minecraft.sounds.SoundSource
import org.slf4j.LoggerFactory

class SoundPlayCheck internal constructor(val sound: SoundInstance) : GsmEvent {
    var cancelled = false
        private set

    fun cancel() {
        cancelled = true
    }
}

class SoundVolumeCheck internal constructor(val sound: SoundInstance) : GsmEvent {
    var scale = 1f
        private set

    fun multiply(factor: Float) {
        scale *= factor.coerceAtLeast(0f)
    }
}

class CategoryVolumeCheck internal constructor(val source: SoundSource) : GsmEvent {
    var scale = 1f
        private set

    fun multiply(factor: Float) {
        scale *= factor.coerceAtLeast(0f)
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
    private var reportedFailure = false

    @JvmStatic
    fun cancelSound(sound: SoundInstance): Boolean {
        if (!GsmMod.events.hasSubscribers<SoundPlayCheck>()) return false
        return cancelSound(GsmMod.events, sound)
    }

    @JvmStatic
    fun scaleSoundVolume(sound: SoundInstance, volume: Float): Float {
        if (volume <= 0f || !GsmMod.events.hasSubscribers<SoundVolumeCheck>()) return volume
        return scaleSoundVolume(GsmMod.events, sound, volume)
    }

    @JvmStatic
    fun scaleCategoryVolume(source: SoundSource, volume: Float): Float {
        if (volume <= 0f || !GsmMod.events.hasSubscribers<CategoryVolumeCheck>()) return volume
        return scaleCategoryVolume(GsmMod.events, source, volume)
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

    internal fun scaleSoundVolume(events: EventBus, sound: SoundInstance, volume: Float): Float = try {
        val check = SoundVolumeCheck(sound)
        events.post(check)
        (volume * check.scale).coerceAtLeast(0f)
    } catch (failure: Exception) {
        report("A sound volume handler failed", failure)
        volume
    }

    internal fun scaleCategoryVolume(events: EventBus, source: SoundSource, volume: Float): Float = try {
        val check = CategoryVolumeCheck(source)
        events.post(check)
        (volume * check.scale).coerceAtLeast(0f)
    } catch (failure: Exception) {
        report("A category volume handler failed", failure)
        volume
    }

    internal fun cancelParticle(events: EventBus, particle: ParticleOptions, x: Double, y: Double, z: Double): Boolean = try {
        val particleCheck = ParticleSpawnCheck()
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
