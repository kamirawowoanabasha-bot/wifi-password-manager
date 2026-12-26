package com.jarvis.perso

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.camera2.CaptureRequest
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.camera2.interop.applyCamera2InteropAsync
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.jarvis.perso.core.CameraPicture
import com.jarvis.perso.core.Gesture
import com.jarvis.perso.core.GestureFilter
import com.jarvis.perso.core.HandWatcher
import com.jarvis.perso.core.Plane
import com.jarvis.perso.core.Scratch
import com.jarvis.perso.core.Sight
import kotlinx.coroutines.Dispatchers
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
    /** Vrai quand on ne fait que guetter ✌️ : la caméra ralentit et on regarde moins souvent, pour ménager la batterie. */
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
        set(value) { field = value; pace() }
    private var analysis: ImageAnalysis? = null
    private var camera: Camera? = null
    private var watch: Watch? = null
    private val watching get() = analysis != null

    /** Le téléphone est déjà chaud (un jeu, la charge…) : la caméra ralentit, et on cherche moins souvent une nouvelle main. */
    @Volatile private var hot = false
    private val power = context.getSystemService(PowerManager::class.java)
    private val onHeat = PowerManager.OnThermalStatusChangedListener { status ->
        val now = status >= PowerManager.THERMAL_STATUS_MODERATE
        if (now != hot) { hot = now; pace() }
    }

    override suspend fun watchGestures() = lock.withLock { open() }

    override suspend fun stopGestures() = lock.withLock { close() }

    private suspend fun open() {
        if (watching) return
        val provider = ProcessCameraProvider.awaitInstance(context)
        // Une image assez fine pour lire une main à deux mètres, dans toute la largeur que voit la caméra. Elle n'est ni tournée ni convertie :
        // seuls les petits morceaux utiles le sont.
        val useCase = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                    .build(),
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        // Hors du fil de l'écran : charger les réseaux prend un instant. Jusqu'au bout, pour qu'ils soient toujours refermés.
        val eyes = Watch(useCase, withContext(NonCancellable + Dispatchers.Default) { LiteHandNets(context) })
        try {
            provider.unbindAll()
            camera = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, useCase).also { camera ->
                // Certaines caméras avant voient plus large que d'habitude : une main sur le côté y entre mieux.
                camera.cameraInfo.zoomState.value?.minZoomRatio?.takeIf { it < 1f }?.let(camera.cameraControl::setZoomRatio)
            }
        } catch (e: Exception) {
            eyes.stop()
            throw e
        }
        analysis = useCase
        watch = eyes
        power.addThermalStatusListener(ContextCompat.getMainExecutor(context), onHeat)
        pace()
    }

    /** Pour guetter ✌️, ou si le téléphone est déjà chaud, 15 images par seconde suffisent, et la caméra chauffe moins. Sinon, elle garde son rythme normal. */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun pace() {
        val camera = camera ?: return
        val slow = camera.cameraInfo.supportedFrameRateRanges.filter { it.upper == 15 }.maxByOrNull { it.lower }
        runCatching {
            camera.cameraControl.applyCamera2InteropAsync {
                if ((guard || hot) && slow != null) setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, slow)
                else clearCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE)
            }
        }.onFailure { Log.w("Jarvis", "Rythme de la caméra inchangé", it) }
    }

    /** Lit les images une par une, tant que la caméra est ouverte. */
    private inner class Watch(private val useCase: ImageAnalysis, private val nets: LiteHandNets) {
        private val worker = Executors.newSingleThreadExecutor()
        private val posture = Posture(context) { useCase.targetRotation = it }
        private val watcher = HandWatcher(nets)
        private val filter = GestureFilter()
        private val copies = arrayOfNulls<ByteArray>(3)
        private val scratch = Scratch()
        private var last = 0L

        init { useCase.setAnalyzer(worker) { frame -> frame.use(::look) } }

        private fun look(frame: ImageProxy) {
            val now = SystemClock.elapsedRealtime()
            if (now - last < FRAME_GAP_MS) return
            last = now
            watcher.guard = guard
            // Pendant un ordre, seul ✋ compte : le téléphone garde ses forces pour aller plus vite.
            watcher.busy = hot || JarvisState.phase.value == JarvisState.Phase.WORKING
            filter.guard = guard
            val sight = try {
                val picture = CameraPicture(frame.width, frame.height, frame.imageInfo.rotationDegrees / 90, plane(frame, 0), scratch) { plane(frame, 1) to plane(frame, 2) }
                watcher.look(picture, now, posture.quarters)
            } catch (e: Exception) {
                Log.w("Jarvis", "Image non analysée", e)
                Sight(null)
            }
            if (MainActivity.visible) JarvisState.seen.value = sight.advice.ifEmpty { sight.gesture?.let { "Je vois ${it.sign}" }.orEmpty() }
            val fired = filter.update(sight, now)
            val held = filter.holding
            if (fired != null || held != null) ContextCompat.getMainExecutor(context).execute { fired?.let(onGesture); held?.let(onHold) }
        }

        private fun plane(frame: ImageProxy, index: Int): Plane {
            val plane = frame.planes[index]
            val buffer = plane.buffer.duplicate().apply { rewind() }
            val bytes = copies[index]?.takeIf { it.size == buffer.remaining() } ?: ByteArray(buffer.remaining()).also { copies[index] = it }
            buffer.get(bytes)
            return Plane(bytes, plane.rowStride, plane.pixelStride)
        }

        fun stop() {
            useCase.clearAnalyzer()
            posture.stop()
            // Fermeture dans le fil d'analyse, une fois la dernière image traitée.
            worker.execute { nets.close(); JarvisState.seen.value = "" }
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
        if (watching) power.removeThermalStatusListener(onHeat)
        watch?.stop()
        watch = null
        analysis = null
        camera = null
    }

    companion object {
        private const val FRAME_GAP_MS = 50L // Environ 15 images par seconde : toutes si la caméra en donne 15, une sur deux si elle en donne 30.

        /** Réduit l'image : assez précise pour l'IA, sans gaspiller de données. */
        fun toJpeg(bitmap: Bitmap, rotation: Int = 0, longEdge: Int = 1280): ByteArray {
            val scale = minOf(1f, longEdge.toFloat() / maxOf(bitmap.width, bitmap.height))
            val matrix = Matrix().apply { postScale(scale, scale); postRotate(rotation.toFloat()) }
            val small = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            return ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
        }
    }
}
