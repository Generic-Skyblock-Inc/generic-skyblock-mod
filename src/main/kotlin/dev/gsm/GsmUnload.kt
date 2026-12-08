package dev.gsm

import org.slf4j.LoggerFactory

class GsmUnload : Runnable {
    override fun run() {
        try {
            GsmMod.features.stop()
        } catch (failure: Exception) {
            LoggerFactory.getLogger(GsmUnload::class.java).warn("Could not stop features", failure)
        }
        CoreShutdown.unload()
    }
}
