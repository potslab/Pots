package com.pusios.pots.camera

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/** No live-camera implementation on desktop: the camera button is hidden, the tool absent. */
@Composable
actual fun rememberCameraGateway(): CameraGateway = remember { UnsupportedCameraGateway }
