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
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizer
import com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizerResult
import com.jarvis.perso.core.Gesture
import com.jarvis.perso.core.GestureFilter
import com.jarvis.perso.core.Hand
import com.jarvis.perso.core.HandWatcher
import com.jarvis.perso.core.Sight
import com.jarvis.perso.core.View
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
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
    private var watch: Watch? = null
    private val watching get() = analysis != null

    override suspend fun watchGestures() = lock.withLock { open() }

    override suspend fun stopGestures() = lock.withLock { close() }

    private suspend fun open() {
        if (watching) return
        val provider = ProcessCameraProvider.awaitInstance(context)
        val useCase = ImageAnalysis.Builder()
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setOutputImageRotationEnabled(true)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        val eyes = Watch(useCase)
        try {
            provider.unbindAll()
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, useCase)
        } catch (e: Exception) {
            eyes.stop()
            throw e
        }
        analysis = useCase
        watch = eyes
    }

    /** Lit les images une par une, tant que la caméra est ouverte. */
    private inner class Watch(private val useCase: ImageAnalysis) {
        private val recognizer = GestureRecognizer.createFromOptions(
            context,
            GestureRecognizer.GestureRecognizerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("models/gesture_recognizer.task").build())
                .setRunningMode(RunningMode.VIDEO)
                .setNumHands(2) // Une main posée ne doit pas cacher celle qui fait le geste.
                // Seuils plus bas que d'origine (0,5), pour trouver aussi une main lointaine, un poing ou une main dans la pénombre.
                .setMinHandDetectionConfidence(0.15f).setMinHandPresenceConfidence(0.3f).setMinTrackingConfidence(0.3f)
                .build(),
        )
        private val worker = Executors.newSingleThreadExecutor()
        private val posture = Posture(context) { useCase.targetRotation = it }
        private val watcher = HandWatcher()
        private val filter = GestureFilter()
        private var last = 0L
        private var handSeen = false

        init {
            useCase.setAnalyzer(worker) { frame -> frame.use(::look) }
        }

        private fun look(frame: ImageProxy) {
            val now = SystemClock.elapsedRealtime()
            if (now - last < if (handSeen) HAND_GAP_MS else if (guard) GUARD_GAP_MS else FRAME_GAP_MS) return
            last = now
            val sight = try {
                val whole = frame.toBitmap()
                val view = if (watcher.closer) View.center(whole.width, whole.height) else View.whole(whole.width, whole.height)
                val hands = hands(recognizer.recognizeForVideo(BitmapImageBuilder(prepare(whole, view)).build(), now), view)
                handSeen = hands.isNotEmpty()
                watcher.look(hands, view, maxOf(whole.width, whole.height), now, posture.quarters)
            } catch (e: Exception) {
                Log.w("Jarvis", "Image non analysée", e)
                Sight(null)
            }
            if (MainActivity.visible) JarvisState.seen.value = sight.advice.ifEmpty { sight.gesture?.let { "Je vois ${it.sign}" }.orEmpty() }
            val fired = filter.update(sight, now)
            val held = filter.holding
            if (fired != null || held != null) ContextCompat.getMainExecutor(context).execute { fired?.let(onGesture); held?.let(onHold) }
        }

        /** L'image entière est réduite de moitié : moyenner les points efface le grain de la pénombre, et la main reste bien assez grande. */
        private fun prepare(whole: Bitmap, view: View): Bitmap =
            if (view.width < whole.width || view.height < whole.height) Bitmap.createBitmap(whole, view.left, view.top, view.width, view.height)
            else Bitmap.createScaledBitmap(whole, whole.width / 2, whole.height / 2, true)

        /** Les points sont donnés de 0 à 1 dans la partie analysée : on les remet en pixels de l'image entière. */
        private fun hands(result: GestureRecognizerResult, view: View): List<Hand> = result.landmarks().mapIndexed { i, points ->
            val numbers = FloatArray(Hand.POINTS * 3)
            points.forEachIndexed { n, point ->
                numbers[n * 3] = view.left + point.x() * view.width
                numbers[n * 3 + 1] = view.top + point.y() * view.height
                numbers[n * 3 + 2] = point.z() * view.width
            }
            Hand(numbers, left = result.handedness()[i].first().categoryName() == "Left")
        }

        fun stop() {
            useCase.clearAnalyzer()
            posture.stop()
            // Fermeture dans le fil d'analyse, une fois la dernière image traitée.
            worker.execute { recognizer.close(); JarvisState.seen.value = "" }
            worker.shutdown()
            JarvisState.seen.value = ""
        }
    }

    /** Va toujours au bout, même si la demande est annulée : « éteinte » doit vouloir dire éteinte. */
    private suspend fun close() = withContext(NonCancellable) {
        val useCase = analysis ?: return@withContext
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
        watch?.stop()
        watch = null
        analysis = null
    }

    companion object {
        private const val FRAME_GAP_MS = 95L // Aucune main : environ 10 images par seconde suffisent pour la voir arriver.
        private const val HAND_GAP_MS = 60L // Une main est là : plus d'images, pour réagir vite et arrêter le son dès qu'elle se baisse.
        private const val GUARD_GAP_MS = 195L

        /** Réduit l'image : assez précise pour l'IA, sans gaspiller de données. */
        fun toJpeg(bitmap: Bitmap, rotation: Int = 0, longEdge: Int = 1280): ByteArray {
            val scale = minOf(1f, longEdge.toFloat() / maxOf(bitmap.width, bitmap.height))
            val matrix = Matrix().apply { postScale(scale, scale); postRotate(rotation.toFloat()) }
            val small = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            return ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
        }
    }
}
