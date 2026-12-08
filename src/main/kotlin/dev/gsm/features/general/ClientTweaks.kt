package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.CategoryVolumeCheck
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WindowFocusEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import net.minecraft.client.CameraType
import net.minecraft.client.Minecraft
import net.minecraft.core.Holder
import net.minecraft.sounds.SoundSource
import net.minecraft.world.clock.WorldClock
import net.minecraft.world.clock.WorldClocks
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@GsmFeature
internal object ClientTweaks : Feature(
    "client_tweaks", "Client Tweaks", "unfocused limits, loading screens, time and camera", Category.GENERAL,
) {
    private const val UNFOCUSED = "Unfocused"
    private const val LOADING_SCREENS = "Loading Screens"
    private const val TIME = "Time"
    private const val CAMERA = "Camera"

    private val unfocused = group(UNFOCUSED) { toggle("unfocused", "Unfocused Tweaks") }
    private val muteAudio = group(UNFOCUSED) { toggle("mute_audio", "Mute When Unfocused", true, unfocused::value) }
    private val unfocusedVolume = group(UNFOCUSED) {
        stepper("unfocused_volume", "Unfocused Volume", 0.0, 0.0..100.0, 5.0,
            visibleWhen = { unfocused.value && muteAudio.value }) { "${it.roundToInt()}%" }
    }
    private val limitFps = group(UNFOCUSED) { toggle("limit_fps", "Limit FPS When Unfocused", true, unfocused::value) }
    private val fpsLimit = group(UNFOCUSED) {
        stepper("fps_limit", "Unfocused FPS Limit", 30.0, 5.0..120.0, 5.0,
            visibleWhen = { unfocused.value && limitFps.value }) { "${it.roundToInt()}" }
    }

    private val skipLoadingScreens = group(LOADING_SCREENS) { toggle("skip_loading_screens", "Skip Loading Screens") }
    private val skipSplashFade = group(LOADING_SCREENS) {
        toggle("skip_splash_fade", "Skip Reload Fade", true, skipLoadingScreens::value)
    }
    private val skipWorldLoading = group(LOADING_SCREENS) {
        toggle("skip_world_loading", "Skip World Loading Screen", true, skipLoadingScreens::value)
    }

    private val timeOverride = group(TIME) { toggle("time_override", "Override Time") }
    private val timePreset = group(TIME) {
        dropdown("preset", "Time Preset", TimePreset.entries.map(TimePreset::label), TimePreset.NOON.label, timeOverride::value)
    }
    private val customTicks = group(TIME) {
        stepper("custom_ticks", "Custom Ticks", 6000.0, 0.0..23999.0, 250.0,
            visibleWhen = { timeOverride.value && timePreset.value == TimePreset.CUSTOM.label }) { "${it.roundToLong()}" }
    }

    private val camera = group(CAMERA) { toggle("camera", "Camera Tweaks") }
    private val thirdPersonDistance = group(CAMERA) {
        slider("third_person_distance", "Third Person Distance", ClientTweaksLogic.VANILLA_CAMERA_DISTANCE, 1.0..20.0, camera::value)
    }
    private val skipFrontCamera = group(CAMERA) { toggle("skip_front_camera", "Skip Front Camera", visibleWhen = camera::value) }

    private var appliedRevision = -1L

    init {
        listen<CategoryVolumeCheck>(GsmMod.events) { check ->
            if (!mutesAudio()) return@listen
            val client: Minecraft? = Minecraft.getInstance()
            if (client != null && !client.isWindowActive) check.multiply(ClientTweaksLogic.volumeScale(unfocusedVolume.value))
        }
        listen<WindowFocusEvent>(GsmMod.events) {
            if (mutesAudio()) refreshAudio()
        }
        listen<ClientTickEvent>(GsmMod.events) {
            val revision = configRevision.value
            if (revision != appliedRevision) {
                appliedRevision = revision
                refreshAudio()
                refreshTime()
            }
        }
    }

    override fun onEnable() {
        refreshAudio()
        refreshTime()
    }

    override fun onDisable() {
        refreshAudio()
        refreshTime()
    }

    @JvmStatic
    fun limitFramerate(currentLimit: Int, windowActive: Boolean): Int {
        if (!enabled || !unfocused.value || !limitFps.value) return currentLimit
        return ClientTweaksLogic.limitFramerate(currentLimit, windowActive, fpsLimit.value.roundToInt())
    }

    @JvmStatic
    fun skipsSplashFade(): Boolean = enabled && skipLoadingScreens.value && skipSplashFade.value

    @JvmStatic
    fun skipsWorldLoading(): Boolean = enabled && skipLoadingScreens.value && skipWorldLoading.value

    @JvmStatic
    fun overrideTicks(clock: Holder<WorldClock>, original: Long): Long {
        if (!enabled || !timeOverride.value || !clock.`is`(WorldClocks.OVERWORLD)) return original
        return ClientTweaksLogic.timeTicks(TimePreset.fromLabel(timePreset.value), customTicks.value)
    }

    @JvmStatic
    fun cameraDistance(vanilla: Float): Float =
        if (enabled && camera.value) ClientTweaksLogic.cameraDistance(vanilla, thirdPersonDistance.value) else vanilla

    @JvmStatic
    fun nextCameraType(next: CameraType): CameraType =
        if (enabled && camera.value && skipFrontCamera.value && next == CameraType.THIRD_PERSON_FRONT) CameraType.FIRST_PERSON else next

    private fun mutesAudio(): Boolean = unfocused.value && muteAudio.value

    private fun refreshAudio() {
        val client: Minecraft? = Minecraft.getInstance()
        client?.soundManager?.refreshCategoryVolume(SoundSource.MASTER)
    }

    private fun refreshTime() {
        val client: Minecraft? = Minecraft.getInstance()
        client?.level?.environmentAttributes()?.invalidateTickCache()
    }
}
