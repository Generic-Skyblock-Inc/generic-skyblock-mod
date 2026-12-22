package dev.gsm.ui.skija

import io.github.humbleui.skija.impl.Library

internal object SkijaNativeLoader {
    fun load(): String {
        Library.load()
        return "mod jar"
    }
}
