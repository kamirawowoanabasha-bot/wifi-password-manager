package com.jarvis.perso

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizer
import com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizerResult
import com.jarvis.perso.core.Gesture
import com.jarvis.perso.core.GestureFilter
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Les yeux de Jarvis : gestes de la main (sur le téléphone) et photo à la demande (pour l'IA). */
interface Eyes {
    /** Vrai quand on ne fait que guetter ✌️ : moins d'images analysées, pour ménager la batterie. */
    var guard: Boolean

    suspend fun watchGestures()
    suspend fun stopGestures()

    /** Prend une photo et la renvoie en JPEG. Les gestes reprennent ensuite s'ils étaient actifs. */
    suspend fun photo(front: Boolean): ByteArray
    fun release()
}

/**
 * [onGesture] : un geste vient d'être reconnu. [onHold] : à chaque image où ce geste est encore tenu.
 * Les deux sont appelés dans le fil principal.
 */
class CameraEyes(
    private val context: Context,
    private val owner: LifecycleOwner,
    private val onGesture: (Gesture) -> Unit,
    private val onHold: (Gesture) -> Unit,
) : Eyes {
    /** Une seule opération à la fois : une photo ne doit pas rallumer une caméra qu'on vient d'éteindre. */
    private val lock = Mutex()
    @Volatile override var guard = false
    private var analysis: ImageAnalysis? = null
    private var recognizer: GestureRecognizer? = null
    private var worker: ExecutorService? = null
    private val watching get() = analysis != null

    override suspend fun watchGestures() = lock.withLock { open() }

    override suspend fun stopGestures() = lock.withLock { close() }

    private suspend fun open() {
        if (watching) return
        val provider = ProcessCameraProvider.awaitInstance(context)
        val filter = GestureFilter()
        val executor = Executors.newSingleThreadExecutor()
        val gestures = GestureRecognizer.createFromOptions(
            context,
            GestureRecognizer.GestureRecognizerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("models/gesture_recognizer.task").build())
                .setRunningMode(RunningMode.VIDEO)
                .setNumHands(1)
                .build(),
        )
        val useCase = ImageAnalysis.Builder()
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        var last = 0L
        useCase.setAnalyzer(executor) { frame ->
            frame.use {
                val now = SystemClock.elapsedRealtime()
                val volume = filter.holding == Gesture.THUMB_UP || filter.holding == Gesture.THUMB_DOWN
                if (now - last < if (guard) GUARD_GAP_MS else if (volume) VOLUME_GAP_MS else FRAME_GAP_MS) return@use
                last = now
                val result = runCatching {
                    gestures.recognizeForVideo(
                        BitmapImageBuilder(it.toBitmap()).build(),
                        ImageProcessingOptions.builder().setRotationDegrees(it.imageInfo.rotationDegrees).build(),
                        now,
                    )
                }.onFailure { e -> Log.w("Jarvis", "Geste non analysé", e) }.getOrNull()
                val (gesture, score) = read(result)
                if (MainActivity.visible) JarvisState.seen.value = describe(result, gesture)
                val fired = filter.update(gesture, score, now)
                val held = filter.holding
                if (fired != null || held != null) ContextCompat.getMainExecutor(context).execute { fired?.let(onGesture); held?.let(onHold) }
            }
        }
        try {
            provider.unbindAll()
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, useCase)
        } catch (e: Exception) {
            gestures.close()
            executor.shutdown()
            throw e
        }
        analysis = useCase
        recognizer = gestures
        worker = executor
    }

    private fun describe(result: GestureRecognizerResult?, gesture: Gesture?): String = when {
        gesture != null -> "La caméra voit ${gesture.sign}"
        result?.gestures().isNullOrEmpty() -> "La caméra ne voit pas de main"
        else -> "La caméra voit une main, mais pas un geste connu"
    }

    private fun read(result: GestureRecognizerResult?): Pair<Gesture?, Float> {
        val top = result?.gestures()?.firstOrNull()?.firstOrNull() ?: return null to 0f
        val gesture = when (top.categoryName()) {
            "Open_Palm" -> Gesture.OPEN_PALM
            "Closed_Fist" -> Gesture.FIST
            "Pointing_Up" -> Gesture.POINT_UP
            "Thumb_Up" -> Gesture.THUMB_UP
            "Thumb_Down" -> Gesture.THUMB_DOWN
            "Victory" -> Gesture.VICTORY
            "ILoveYou" -> Gesture.LOVE
            else -> null
        }
        return gesture to top.score()
    }

    /** Va toujours au bout, même si la demande est annulée : « éteinte » doit vouloir dire éteinte. */
    private suspend fun close() = withContext(NonCancellable) {
        val useCase = analysis ?: return@withContext
        useCase.clearAnalyzer()
        ProcessCameraProvider.awaitInstance(context).unbind(useCase)
        release()
    }

    override suspend fun photo(front: Boolean): ByteArray = lock.withLock {
        val resume = watching
        close()
        val provider = ProcessCameraProvider.awaitInstance(context)
        val capture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
        try {
            provider.unbindAll()
            provider.bindToLifecycle(owner, if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA, capture)
            delay(900) // Laisse à la caméra le temps de régler la lumière et la netteté.
            suspendCancellableCoroutine { continuation ->
                capture.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val jpeg = runCatching { image.use { toJpeg(it.toBitmap(), it.imageInfo.rotationDegrees) } }
                        if (continuation.isActive) jpeg.fold(continuation::resume, continuation::resumeWithException)
                    }
                    override fun onError(exception: ImageCaptureException) { if (continuation.isActive) continuation.resumeWithException(exception) }
                })
            }
        } finally {
            provider.unbind(capture)
            if (resume) withContext(NonCancellable) { runCatching { open() }.onFailure { Log.w("Jarvis", "Gestes non repris", it) } }
        }
    }

    override fun release() {
        val gestures = recognizer
        val executor = worker
        recognizer = null
        worker = null
        analysis = null
        // Fermeture dans le fil d'analyse, une fois la dernière image traitée.
        executor?.execute { gestures?.close(); JarvisState.seen.value = "" }
        executor?.shutdown()
        JarvisState.seen.value = ""
    }

    companion object {
        private const val FRAME_GAP_MS = 125L // Environ 8 images par seconde suffisent.
        private const val GUARD_GAP_MS = 300L
        private const val VOLUME_GAP_MS = 60L // Plus souvent, pour arrêter le son dès que la main se baisse.

        /** Réduit l'image : assez précise pour l'IA, sans gaspiller de données. */
        fun toJpeg(bitmap: Bitmap, rotation: Int = 0, longEdge: Int = 1280): ByteArray {
            val scale = minOf(1f, longEdge.toFloat() / maxOf(bitmap.width, bitmap.height))
            val matrix = Matrix().apply { postScale(scale, scale); postRotate(rotation.toFloat()) }
            val small = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            return ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
        }
    }
}
