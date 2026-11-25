package dev.gsm.core.event

import dev.gsm.GsmMod
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.Entity
import org.slf4j.LoggerFactory

class NameTagRenderEvent internal constructor() : GsmEvent {
    lateinit var entity: Entity
        private set
    lateinit var name: Component
        private set

    internal fun reset(entity: Entity, name: Component) {
        this.entity = entity
        this.name = name
    }

    fun replace(name: Component) {
        this.name = name
    }
}

object NameTagHooks {
    private val logger = LoggerFactory.getLogger(NameTagHooks::class.java)
    private val event = NameTagRenderEvent()
    private var reportedFailure = false

    @JvmStatic
    fun rewrite(entity: Entity, name: Component): Component {
        if (!GsmMod.events.hasSubscribers<NameTagRenderEvent>()) return name
        return rewrite(GsmMod.events, entity, name)
    }

    internal fun rewrite(events: EventBus, entity: Entity, name: Component): Component = try {
        event.reset(entity, name)
        events.post(event)
        event.name
    } catch (failure: Exception) {
        report(failure)
        name
    }

    private fun report(failure: Exception) {
        val message = "A name tag handler failed"
        if (reportedFailure) {
            logger.debug(message, failure)
        } else {
            reportedFailure = true
            logger.warn(message, failure)
        }
    }
}
