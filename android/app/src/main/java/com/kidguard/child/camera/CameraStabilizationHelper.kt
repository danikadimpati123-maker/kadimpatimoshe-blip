package com.kidguard.child.camera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.os.Build

/**
 * Applies Android native EIS / DIS (and supported OIS) to a Camera2 CaptureRequest.Builder.
 * Designed to pair with KidGuard's low-bandwidth WebRTC stream (640x480 @ 20-30fps ideal/max)
 * and LiveCameraModal's syncVideoToLiveEdge + Low-Light boost without causing overconstraints.
 */
object CameraStabilizationHelper {

    fun applyStabilization(
        builder: CaptureRequest.Builder,
        characteristics: CameraCharacteristics,
        preferLowLatency: Boolean = true
    ) {
        try {
            val availableVideoStab =
                characteristics.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)

            var appliedVideoStab = false

            // 1. Android 13 (API 33)+ Preview Stabilization (DIS/EIS on preview/stream)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                availableVideoStab != null &&
                availableVideoStab.contains(
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION
                )
            ) {
                builder.set(
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION
                )
                appliedVideoStab = true
            }

            // 2. Standard Video Stabilization (EIS / DIS)
            if (!appliedVideoStab &&
                availableVideoStab != null &&
                availableVideoStab.contains(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
            ) {
                builder.set(
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
                )
                appliedVideoStab = true
            }

            // 3. Optional OIS if hardware supports it (works alongside EIS on capable devices)
            val availableOis =
                characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
            if (availableOis != null &&
                availableOis.contains(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
            ) {
                builder.set(
                    CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                    CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON
                )
            }

            // 4. Keep auto-focus continuous so moving/running subjects stay locked
            val availableAfModes =
                characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
            if (availableAfModes != null) {
                when {
                    availableAfModes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO) -> {
                        builder.set(
                            CaptureRequest.CONTROL_AF_MODE,
                            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                        )
                    }
                    availableAfModes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) -> {
                        builder.set(
                            CaptureRequest.CONTROL_AF_MODE,
                            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                        )
                    }
                }
            }

            // 5. Low-bandwidth / low-jitter balance: keep auto-exposure & auto-white-balance automatic
            builder.set(
                CaptureRequest.CONTROL_AE_MODE,
                CaptureRequest.CONTROL_AE_MODE_ON
            )
            builder.set(
                CaptureRequest.CONTROL_AWB_MODE,
                CaptureRequest.CONTROL_AWB_MODE_AUTO
            )

            if (!preferLowLatency) {
                builder.set(
                    CaptureRequest.CONTROL_MODE,
                    CaptureRequest.CONTROL_MODE_AUTO
                )
            }
        } catch (_: Exception) {
            // Safely ignore on devices/cameras that do not support a specific metadata key
        }
    }
}
