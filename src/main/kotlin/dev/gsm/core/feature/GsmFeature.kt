package dev.gsm.core.feature

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
annotation class GsmFeature(val order: Int = 0)
