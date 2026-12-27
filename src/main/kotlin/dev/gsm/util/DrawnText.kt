package dev.gsm.util

import java.util.function.BooleanSupplier

object DrawnText {
    @Volatile
    private var positionLookup: Thread? = null

    @JvmStatic
    fun canReplace(offset: Int): Boolean = offset == 0 && positionLookup !== Thread.currentThread()

    @JvmStatic
    fun withoutReplacing(lookup: BooleanSupplier): Boolean {
        val outer = positionLookup
        positionLookup = Thread.currentThread()
        return try {
            lookup.asBoolean
        } finally {
            positionLookup = outer
        }
    }
}
