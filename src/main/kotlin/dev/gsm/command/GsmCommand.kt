package dev.gsm.command

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
annotation class GsmCommand(val root: Boolean = false)
