package com.jarvis.perso

import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Deuxième écoute, bien plus précise mais lourde : elle ne relit que les phrases adressées à Jarvis.
 * Tout reste sur le téléphone. Avec [keep], le moteur reste en mémoire ; sinon il en sort après quelques minutes.
 */
class FineEar(private val dir: File, private val keep: Boolean, private val loading: (Boolean) -> Unit = {}) {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "jarvis-fine-ear") }
    private var recognizer: OfflineRecognizer? = null // Uniquement dans [worker].
    @Volatile private var lastUse = 0L
    @Volatile private var loaded = false

    /** Charge le moteur à l'avance, dès que quelqu'un semble appeler Jarvis. */
    fun prepare() {
        lastUse = SystemClock.elapsedRealtime()
        if (!loaded) runCatching { worker.execute { engine() } } // Refusé si l'écoute vient de s'arrêter.
    }

    /** Renvoie null si le moteur ne répond pas à temps : la première transcription sert alors de secours. */
    fun transcribe(audio: FloatArray): String? = try {
        lastUse = SystemClock.elapsedRealtime()
        worker.submit<String?> {
            val engine = engine() ?: return@submit null
            val stream = engine.createStream()
            try {
                stream.acceptWaveform(audio, SAMPLE_RATE)
                engine.decode(stream)
                engine.getResult(stream).text.trim().ifEmpty { null }
            } finally { stream.release() }
        }.get(TIMEOUT_S, TimeUnit.SECONDS)
    } catch (e: Exception) {
        Log.w("Jarvis", "Écoute précise indisponible", e)
        null
    }

    /** À appeler de temps en temps : libère la mémoire quand on ne parle plus à Jarvis. */
    fun rest() {
        if (!keep && loaded && SystemClock.elapsedRealtime() - lastUse > IDLE_MS) { loaded = false; runCatching { worker.execute(::unload) } }
    }

    fun release() { worker.execute(::unload); worker.shutdown() }

    private fun unload() { recognizer?.release(); recognizer = null; loaded = false }

    private fun engine(): OfflineRecognizer? = recognizer ?: try {
        loading(true)
        OfflineRecognizer(
            null,
            OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80, dither = 0f),
                modelConfig = OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(encoder = "$dir/$ENCODER", decoder = "$dir/$DECODER", joiner = "$dir/$JOINER"),
                    tokens = "$dir/$TOKENS", modelType = "nemo_transducer", numThreads = 4, provider = "cpu",
                ),
            ),
        ).also { recognizer = it; loaded = true }
    } catch (e: Throwable) {
        Log.e("Jarvis", "Écoute précise impossible à charger", e)
        null
    } finally { loading(false) }

    companion object {
        const val ENCODER = "encoder.int8.onnx"
        const val DECODER = "decoder.int8.onnx"
        const val JOINER = "joiner.int8.onnx"
        const val TOKENS = "tokens.txt"
        private const val TIMEOUT_S = 8L
        private const val IDLE_MS = 180_000L
    }
}
