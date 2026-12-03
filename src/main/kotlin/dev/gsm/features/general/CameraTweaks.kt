package dev.gsm.features.general

import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import net.minecraft.client.CameraType

@GsmFeature
internal object CameraTweaks : Feature("camera_tweaks", "Camera Tweaks", "third person distance and f5 order", Category.RENDER) {
    private val distance = slider("third_person_distance", "Third Person Distance", VANILLA_DISTANCE, 1.0..20.0)
    private val skipFront = toggle("skip_front_camera", "Skip Front Camera")

    @JvmStatic
    fun cameraDistance(vanilla: Float): Float = if (enabled) (vanilla * distance.value / VANILLA_DISTANCE).toFloat() else vanilla

    @JvmStatic
    fun nextCameraType(next: CameraType): CameraType =
        if (enabled && skipFront.value && next == CameraType.THIRD_PERSON_FRONT) CameraType.FIRST_PERSON else next

    private const val VANILLA_DISTANCE = 4.0
}
