package dev.gsm.core.event

import dev.gsm.GsmMod
import net.minecraft.world.entity.Entity
import org.slf4j.LoggerFactory

class EntityRenderCheck internal constructor() : GsmEvent {
    lateinit var entity: Entity
        private set
    var hidden = false
        private set

    internal fun reset(entity: Entity) {
        this.entity = entity
        hidden = false
    }

    fun hide() {
        hidden = true
    }
}

class EntityGlowCheck internal constructor(val entity: Entity, val color: Int) : GsmEvent {
    var hidden = false
        private set

    fun hide() {
        hidden = true
    }
}

object EntityRenderHooks {
    private val logger = LoggerFactory.getLogger(EntityRenderHooks::class.java)
    private var reportedFailure = false

    @JvmStatic
    fun hidden(entity: Entity): Boolean {
        if (!GsmMod.events.hasSubscribers<EntityRenderCheck>()) return false
        return hidden(GsmMod.events, entity)
    }

    internal fun hidden(events: EventBus, entity: Entity): Boolean = guarded {
        val check = EntityRenderCheck()
        check.reset(entity)
        events.post(check)
        check.hidden
    }

    @JvmStatic
    fun glowHidden(entity: Entity, color: Int): Boolean {
        if (!GsmMod.events.hasSubscribers<EntityGlowCheck>()) return false
        return glowHidden(GsmMod.events, entity, color)
    }

    internal fun glowHidden(events: EventBus, entity: Entity, color: Int): Boolean = guarded {
        val check = EntityGlowCheck(entity, color)
        events.post(check)
        check.hidden
    }

    private inline fun guarded(check: () -> Boolean): Boolean = try {
        check()
    } catch (failure: Exception) {
        if (reportedFailure) {
            logger.debug("An entity render handler failed", failure)
        } else {
            reportedFailure = true
            logger.warn("An entity render handler failed", failure)
        }
        false
    }
}
