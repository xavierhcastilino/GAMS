package edu.git.gams.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Base64
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import edu.git.gams.ui.theme.AccentGold
import edu.git.gams.ui.theme.DustyPurpleSoft
import edu.git.gams.ui.theme.SuccessGreen
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

@Composable
fun CameraXPreview(
    modifier: Modifier = Modifier,
    faceStatus: FaceStatus,
    onFaceStatusChanged: (FaceStatus) -> Unit,
    onImageCaptureReady: (ImageCapture) -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
    val faceDetector = remember { FaceDetectorHelper(onFaceStatusChanged) }

    DisposableEffect(Unit) {
        onDispose {
            faceDetector.close()
            cameraExecutor.shutdown()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val previewView = PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }

            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
            cameraProviderFuture.addListener({
                val cameraProvider = cameraProviderFuture.get()

                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }

                val imageCapture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .build()
                onImageCaptureReady(imageCapture)

                val imageAnalyzer = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also {
                        it.setAnalyzer(cameraExecutor, faceDetector)
                    }

                val cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA

                try {
                    cameraProvider.unbindAll()
                    cameraProvider.bindToLifecycle(
                        lifecycleOwner,
                        cameraSelector,
                        preview,
                        imageCapture,
                        imageAnalyzer
                    )
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }, ContextCompat.getMainExecutor(ctx))

            previewView
        }
    )

    // Visual face guide overlay circle
    Canvas(modifier = modifier) {
        val strokeColor = when (faceStatus) {
            is FaceStatus.Ready -> SuccessGreen
            is FaceStatus.OffCenter -> AccentGold
            else -> DustyPurpleSoft
        }

        val radius = size.minDimension * 0.38f
        drawCircle(
            color = strokeColor,
            radius = radius,
            center = Offset(size.width / 2f, size.height / 2f),
            style = Stroke(width = 6f)
        )
    }
}

/**
 * Captures selfie, rotates/mirrors, downscales to max 640px off the main thread, and returns base64.
 */
fun captureAndProcessSelfie(
    imageCapture: ImageCapture,
    context: Context,
    onSuccess: (String) -> Unit,
    onError: (String) -> Unit
) {
    val mainExecutor = ContextCompat.getMainExecutor(context)
    imageCapture.takePicture(
        mainExecutor,
        object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(imageProxy: ImageProxy) {
                val rotation = imageProxy.imageInfo.rotationDegrees
                val buffer = imageProxy.planes[0].buffer
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                imageProxy.close()

                Thread {
                    var rawBitmap: Bitmap? = null
                    var rotatedBitmap: Bitmap? = null
                    var resizedBitmap: Bitmap? = null
                    try {
                        rawBitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            ?: throw IllegalStateException("Failed to decode captured image")

                        val matrix = Matrix().apply {
                            postRotate(rotation.toFloat())
                            postScale(-1f, 1f)
                        }
                        rotatedBitmap = Bitmap.createBitmap(
                            rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true
                        )
                        if (rotatedBitmap !== rawBitmap) {
                            rawBitmap.recycle()
                            rawBitmap = null
                        }

                        val maxDim = 640
                        val scale = (maxDim.toFloat() / rotatedBitmap.width.coerceAtLeast(rotatedBitmap.height)).coerceAtMost(1f)
                        val targetWidth = (rotatedBitmap.width * scale).toInt().coerceAtLeast(1)
                        val targetHeight = (rotatedBitmap.height * scale).toInt().coerceAtLeast(1)

                        resizedBitmap = Bitmap.createScaledBitmap(rotatedBitmap, targetWidth, targetHeight, true)
                        if (resizedBitmap !== rotatedBitmap) {
                            rotatedBitmap.recycle()
                            rotatedBitmap = null
                        }

                        val outputStream = ByteArrayOutputStream()
                        resizedBitmap.compress(Bitmap.CompressFormat.JPEG, 85, outputStream)
                        resizedBitmap.recycle()
                        resizedBitmap = null

                        val base64 = Base64.encodeToString(outputStream.toByteArray(), Base64.NO_WRAP)
                        mainExecutor.execute { onSuccess(base64) }
                    } catch (e: Exception) {
                        rawBitmap?.recycle()
                        rotatedBitmap?.recycle()
                        resizedBitmap?.recycle()
                        mainExecutor.execute { onError("Failed to process photo: ${e.message}") }
                    }
                }.start()
            }

            override fun onError(exception: ImageCaptureException) {
                onError("Camera capture failed: ${exception.message}")
            }
        }
    )
}
