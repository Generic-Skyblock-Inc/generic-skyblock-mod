package dev.gsm.core.event

import dev.gsm.GsmMod
import org.slf4j.LoggerFactory

class SignSubmitEvent internal constructor(private val messages: Array<String>) : GsmEvent {
    val lines: List<String> get() = messages.toList()

    fun replaceLine(index: Int, text: String) {
        messages[index] = text
    }
}

object SignEditHooks {
    private val logger = LoggerFactory.getLogger(SignEditHooks::class.java)
    private var reportedFailure = false

    @JvmStatic
    fun beforeSubmit(messages: Array<String>) {
        if (!GsmMod.events.hasSubscribers<SignSubmitEvent>()) return
        beforeSubmit(GsmMod.events, messages)
    }

    internal fun beforeSubmit(events: EventBus, messages: Array<String>) {
        try {
            events.post(SignSubmitEvent(messages))
        } catch (failure: Exception) {
            report(failure)
        }
    }

    private fun report(failure: Exception) {
        val message = "A sign submit handler failed"
        if (reportedFailure) {
            logger.debug(message, failure)
        } else {
            reportedFailure = true
            logger.warn(message, failure)
        }
    }
}
