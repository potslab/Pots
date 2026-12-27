package com.pusios.pots.camera

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/** No live-camera implementation on iOS in this build: the camera button is hidden. */
@Composable
actual fun rememberCameraGateway(): CameraGateway = remember { UnsupportedCameraGateway }
