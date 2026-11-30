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

object EntityRenderHooks {
    private val logger = LoggerFactory.getLogger(EntityRenderHooks::class.java)
    private val check = EntityRenderCheck()
    private var reportedFailure = false

    @JvmStatic
    fun hidden(entity: Entity): Boolean {
        if (!GsmMod.events.hasSubscribers<EntityRenderCheck>()) return false
        return hidden(GsmMod.events, entity)
    }

    internal fun hidden(events: EventBus, entity: Entity): Boolean = try {
        check.reset(entity)
        events.post(check)
        check.hidden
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
