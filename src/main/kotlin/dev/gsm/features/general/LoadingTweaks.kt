package dev.gsm.features.general

import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature

@GsmFeature
internal object LoadingTweaks : Feature(
    "loading_tweaks", "No Loading Screen", "skips splash fade and world loading screens", Category.RENDER,
) {
    private val skipSplashFade = toggle("skip_splash_fade", "Skip Reload Fade", true)
    private val skipWorldLoading = toggle("skip_world_loading", "Skip World Loading Screen", true)

    @JvmStatic
    fun skipsSplashFade(): Boolean = enabled && skipSplashFade.value

    @JvmStatic
    fun skipsWorldLoading(): Boolean = enabled && skipWorldLoading.value
}
