package dev.gsm.core.event

import dev.gsm.GsmMod
import net.minecraft.util.ARGB
import net.minecraft.world.entity.Entity
import org.slf4j.LoggerFactory

class EntityGlowCheck internal constructor() : GsmEvent {
    lateinit var entity: Entity
        private set
    var outlineColor = 0
        private set

    internal fun reset(entity: Entity, outlineColor: Int) {
        this.entity = entity
        this.outlineColor = outlineColor
    }

    fun glow(color: Int) {
        outlineColor = ARGB.opaque(color)
    }
}

object EntityGlowHooks {
    private val logger = LoggerFactory.getLogger(EntityGlowHooks::class.java)
    private val check = EntityGlowCheck()
    private var reportedFailure = false

    @JvmStatic
    fun outlineColor(entity: Entity, vanillaColor: Int): Int {
        if (!GsmMod.events.hasSubscribers<EntityGlowCheck>()) return vanillaColor
        return outlineColor(GsmMod.events, entity, vanillaColor)
    }

    internal fun outlineColor(events: EventBus, entity: Entity, vanillaColor: Int): Int = try {
        check.reset(entity, vanillaColor)
        events.post(check)
        check.outlineColor
    } catch (failure: Exception) {
        report(failure)
        vanillaColor
    }

    private fun report(failure: Exception) {
        val message = "An entity glow handler failed"
        if (reportedFailure) {
            logger.debug(message, failure)
        } else {
            reportedFailure = true
            logger.warn(message, failure)
        }
    }
}
