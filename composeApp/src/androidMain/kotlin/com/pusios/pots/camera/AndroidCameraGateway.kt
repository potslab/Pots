package com.pusios.pots.camera

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.view.ViewGroup
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pusios.pots.permissionQualifier
import com.pusios.pots.tools.AppPermission
import com.pusios.pots.tools.PermissionController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.koin.java.KoinJavaComponent
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Composable
actual fun rememberCameraGateway(): CameraGateway {
    val context = LocalContext.current.applicationContext
    val lifecycleOwner = LocalLifecycleOwner.current
    return remember(context, lifecycleOwner) { AndroidCameraGateway(context, lifecycleOwner) }
}

/**
 * CameraX implementation of [CameraGateway] (Camera2 pipe underneath).
 *
 * Only one camera is bound at a time, and only while the user switched the live camera on
 * inside the chat screen: `bindToLifecycle` makes CameraX close the device itself
 * when the screen pauses, and [stop] unbinds everything the moment the mode ends.
 * Captured frames are re-encoded from a Bitmap, so EXIF/GPS metadata of the original file
 * is dropped; orientation is applied from [ImageProxy]'s rotation and the front camera is
 * mirrored like its preview.
 */
class AndroidCameraGateway(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
) : CameraGateway {

    override val isSupported: Boolean
        get() = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    @Volatile
    private var imageCapture: ImageCapture? = null

    @Volatile
    private var cameraProvider: ProcessCameraProvider? = null

    private val mainExecutor = ContextCompat.getMainExecutor(context)

    /**
     * One view for the whole gateway: CameraX binds a single surface provider to it, and
     * Compose only shows it while the viewfinder popup exists.
     */
    private val previewView: PreviewView by lazy {
        PreviewView(context).apply {
            // TextureView-backed: sits inside Compose without the SurfaceView z-order games;
            // FILL_CENTER crops the 4:3 sensor frame into the narrow portrait viewfinder.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    override suspend fun requestPermission(): Boolean {
        val controller: PermissionController =
            KoinJavaComponent.get(PermissionController::class.java, permissionQualifier(AppPermission.CAMERA))
        return controller.requestPermission()
    }

    private suspend fun provider(): ProcessCameraProvider = suspendCancellableCoroutine { continuation ->
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                try {
                    continuation.resume(future.get())
                } catch (e: Exception) {
                    continuation.resumeWithException(e)
                }
            },
            mainExecutor,
        )
    }

    override suspend fun availableLenses(): List<CameraLens> = withContext(Dispatchers.Main.immediate) {
        if (!isSupported) return@withContext emptyList()
        val provider = provider()
        buildList {
            if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) add(CameraLens.Back)
            if (provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) add(CameraLens.Front)
        }
    }

    private fun selectorFor(lens: CameraLens): CameraSelector = when (lens) {
        CameraLens.Back -> CameraSelector.DEFAULT_BACK_CAMERA
        CameraLens.Front -> CameraSelector.DEFAULT_FRONT_CAMERA
    }

    override suspend fun start(lens: CameraLens) {
        withContext(Dispatchers.Main.immediate) {
            val provider = provider()
            runCatching { provider.unbindAll() }
            val capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .build()
            // Default mirror mode is MIRROR_MODE_ON_FRONT_ONLY: the front lens reads as a mirror
            // in the viewfinder without a line of our own.
            val livePreview = Preview.Builder().build().apply {
                setSurfaceProvider(previewView.surfaceProvider)
            }
            provider.bindToLifecycle(lifecycleOwner, selectorFor(lens), livePreview, capture)
            cameraProvider = provider
            imageCapture = capture
        }
    }

    /** Live viewfinder of the bound camera; draws nothing before [start] and after [stop]. */
    @Composable
    override fun CameraPreview(modifier: Modifier) {
        AndroidView(
            modifier = modifier,
            factory = {
                // A recomposed viewfinder must not steal the view from a still-alive parent.
                (previewView.parent as? ViewGroup)?.removeView(previewView)
                previewView
            },
        )
    }

    override fun stop() {
        val provider = cameraProvider
        imageCapture = null
        cameraProvider = null
        mainExecutor.execute {
            runCatching { provider?.unbindAll() }
        }
    }

    override suspend fun capture(lens: CameraLens): CapturedImage? {
        val capture = imageCapture ?: return null
        val proxy = suspendCancellableCoroutine<ImageProxy?> { continuation ->
            capture.takePicture(
                mainExecutor,
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        if (continuation.isActive) continuation.resume(image) else runCatching { image.close() }
                    }

                    override fun onError(exception: ImageCaptureException) {
                        if (continuation.isActive) continuation.resume(null)
                    }
                },
            )
        } ?: return null
        return try {
            val rotation = proxy.imageInfo.rotationDegrees
            val bitmap = proxy.toBitmap()
            withContext(Dispatchers.Default) {
                encodeFrame(bitmap, rotation, mirror = lens == CameraLens.Front)
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { proxy.close() }
        }
    }

    private fun encodeFrame(bitmap: Bitmap, rotationDegrees: Int, mirror: Boolean): CapturedImage? {
        val rotateFirst = rotationDegrees == 90 || rotationDegrees == 270
        val rotatedWidth = if (rotateFirst) bitmap.height else bitmap.width
        val rotatedHeight = if (rotateFirst) bitmap.width else bitmap.height
        val (outWidth, outHeight) = CameraFramePolicy.scaledSize(rotatedWidth, rotatedHeight, CameraFramePolicy.MAX_SIDE_PX)

        // Normalize orientation and scale in one drawing pass: no EXIF survives the re-encode.
        val widthRatio = outWidth.toFloat() / rotatedWidth
        val heightRatio = outHeight.toFloat() / rotatedHeight
        val matrix = Matrix().apply {
            if (rotationDegrees != 0) postRotate(rotationDegrees.toFloat())
            postScale(
                if (mirror) -widthRatio else widthRatio,
                heightRatio,
            )
        }
        val oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)

        val out = ByteArrayOutputStream()
        if (!oriented.compress(Bitmap.CompressFormat.JPEG, CameraFramePolicy.JPEG_QUALITY, out)) return null
        val jpeg = out.toByteArray()

        val (lumaWidth, lumaHeight) = CameraFramePolicy.scaledSize(oriented.width, oriented.height, CameraFramePolicy.LUMA_MAX_SIDE_PX)
        val small = if (oriented.width == lumaWidth && oriented.height == lumaHeight) {
            oriented
        } else {
            Bitmap.createScaledBitmap(oriented, lumaWidth, lumaHeight, true)
        }
        val pixels = IntArray(lumaWidth * lumaHeight)
        small.getPixels(pixels, 0, lumaWidth, 0, 0, lumaWidth, lumaHeight)
        val luma = ByteArray(lumaWidth * lumaHeight) { index ->
            val color = pixels[index]
            val red = (color shr 16) and 0xFF
            val green = (color shr 8) and 0xFF
            val blue = color and 0xFF
            (0.299 * red + 0.587 * green + 0.114 * blue).toInt().coerceIn(0, 255).toByte()
        }

        val result = CapturedImage(
            jpeg = jpeg,
            width = oriented.width,
            height = oriented.height,
            luma = LumaPlane(lumaWidth, lumaHeight, luma),
        )
        if (small !== oriented && !small.isRecycled) small.recycle()
        if (!oriented.isRecycled) oriented.recycle()
        return result
    }
}
