package com.voluene.monobrowser.ui.handoff

import android.content.Context
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.voluene.monobrowser.handoff.QrCodes
import com.voluene.monobrowser.handoff.QrDecoder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A QR code drawn on the canvas: black modules on a white square with the quiet zone the standard asks for, whatever the
 * app's theme (scanners need that contrast). Rectangular modules, no rounding.
 */
@Composable
fun QrCodeView(text: String, modifier: Modifier = Modifier) {
    val modules = remember(text) { QrCodes.encode(text) }
    Canvas(modifier.aspectRatio(1f).background(Color.White).padding(2.dp)) {
        val grid = modules ?: return@Canvas
        val total = grid.size + 2 * QrCodes.QUIET_MODULES
        // A whole number of pixels per module keeps the edges crisp (a blurry code scans badly).
        val cell = kotlin.math.floor(size.minDimension / total).coerceAtLeast(1f)
        val side = cell * total
        val origin = Offset((size.width - side) / 2f + QrCodes.QUIET_MODULES * cell, (size.height - side) / 2f + QrCodes.QUIET_MODULES * cell)
        for (y in grid.indices) for (x in grid[y].indices) {
            if (grid[y][x]) drawRect(Color.Black, Offset(origin.x + x * cell, origin.y + y * cell), Size(cell, cell))
        }
    }
}

/**
 * The camera scanner: CameraX preview plus an [ImageAnalysis] that reads each frame's luminance plane with ZXing (no Google
 * Play Services, so it works on every phone the app supports). Calls [onResult] once with the first QR code's text; the
 * camera permission must have been granted by the caller. [onUnavailable] is called when the camera cannot be opened.
 */
@Composable
fun QrScanner(onResult: (String) -> Unit, onUnavailable: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val result = rememberUpdatedState(onResult)
    val unavailable = rememberUpdatedState(onUnavailable)
    val resources = remember { ScannerResources() }
    DisposableEffect(resources) { onDispose { resources.close() } }
    AndroidView(
        modifier = modifier.clipToBounds(),
        factory = { ctx ->
            // TextureView (COMPATIBLE) instead of SurfaceView: a SurfaceView's scaled surface ignores the parent's clip,
            // so FILL_CENTER spilled the 4:3 image over the buttons above and below the square frame.
            val preview = PreviewView(ctx).apply {
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }
            try {
                val controller = LifecycleCameraController(ctx)
                controller.setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
                controller.cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
                controller.setImageAnalysisBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                val decoder = QrDecoder()
                val found = AtomicBoolean(false)
                controller.setImageAnalysisAnalyzer(resources.executor) { image ->
                    try {
                        if (found.get()) return@setImageAnalysisAnalyzer
                        val text = decodeFrame(decoder, image) ?: return@setImageAnalysisAnalyzer
                        if (found.compareAndSet(false, true)) preview.post { result.value(text) }
                    } finally {
                        image.close()
                    }
                }
                controller.bindToLifecycle(lifecycle)
                preview.controller = controller
                resources.controller = controller
            } catch (e: Exception) {
                preview.post { unavailable.value() }
            }
            preview
        },
        onRelease = { resources.close() },
    )
}

private class ScannerResources {
    val executor: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "qr-scan").apply { isDaemon = true } }
    var controller: LifecycleCameraController? = null

    fun close() {
        controller?.unbind()
        controller = null
        executor.shutdown()
    }
}

/** Reads the QR code of one camera frame (its Y plane), or null. */
private fun decodeFrame(decoder: QrDecoder, image: ImageProxy): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val buffer = plane.buffer
    buffer.rewind()
    val bytes = ByteArray(buffer.remaining())
    buffer.get(bytes)
    return decoder.decode(bytes, plane.rowStride, image.width, image.height)
}

/** True when the app already holds the camera permission. */
fun cameraGranted(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED
