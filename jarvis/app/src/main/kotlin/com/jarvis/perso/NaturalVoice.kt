package com.jarvis.perso

import android.os.SystemClock
import android.util.Log
import com.jarvis.perso.core.Speech
import com.jarvis.perso.core.toShorts
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Fabrique le son d'un morceau de texte. */
interface Synthesizer {
    val rate: Int
    /** [care] : nombre de passes. Avec moins de cinq, il va plus vite mais articule un peu moins bien. */
    fun speak(text: String, speaker: Int, speed: Float, care: Int): FloatArray
    fun release()
}

/** Le moteur Supertonic 3 : des voix françaises naturelles, sans Internet. */
class Supertonic(dir: File) : Synthesizer {
    private val tts = OfflineTts(
        null,
        OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                supertonic = OfflineTtsSupertonicModelConfig(
                    durationPredictor = "$dir/duration_predictor.int8.onnx", textEncoder = "$dir/text_encoder.int8.onnx", vectorEstimator = "$dir/vector_estimator.int8.onnx",
                    vocoder = "$dir/vocoder.int8.onnx", ttsJson = "$dir/tts.json", unicodeIndexer = "$dir/unicode_indexer.bin", voiceStyle = "$dir/voice.bin",
                ),
                numThreads = 4, provider = "cpu",
            ),
        ),
    )
    override val rate: Int = tts.sampleRate()

    override fun speak(text: String, speaker: Int, speed: Float, care: Int): FloatArray =
        tts.generateWithConfig(text, GenerationConfig(sid = speaker, speed = 1.05f * speed, numSteps = care, extra = mapOf("lang" to "fr"))).samples

    override fun release() = tts.release()
}

/**
 * Voix naturelle. Le texte est coupé en morceaux : le deuxième se prépare pendant que le premier se fait entendre.
 * [open] charge le moteur, [output] ouvre le haut-parleur.
 */
class NaturalVoice(private val open: () -> Synthesizer, private val output: (Int) -> Output = ::Speaker) {
    private val worker: ExecutorCoroutineDispatcher = Executors.newSingleThreadExecutor { Thread(it, "jarvis-voice") }.asCoroutineDispatcher()
    private var engine: Synthesizer? = null // Uniquement dans [worker].
    @Volatile private var broken = false
    @Volatile private var rate = 0
    private val stops = AtomicInteger()
    @Volatile private var playing: Output? = null
    /** Morceaux du discours en cours qui attendent leur tour. */
    @Volatile private var queue: Channel<ShortArray?>? = null

    /** Phrases courtes déjà fabriquées : « Oui ? » ou « C'est fait. » partent aussitôt. */
    private val ready = object : LinkedHashMap<String, ShortArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ShortArray>?) = size > 12
    }

    /** Fabrique sans que personne n'ait à l'attendre : on ne peut pas arrêter le moteur au milieu d'une phrase. */
    private val making = CoroutineScope(SupervisorJob() + worker)

    /** Temps de fabrication d'une seconde de voix, lissé. Au-delà de 1, la voix finit par être hachée. */
    @Volatile private var slowness = 0f
    private var measures = 0
    private val hopeless get() = measures >= 3 && slowness > TOO_SLOW || measures == 2 && slowness > 2 * TOO_SLOW

    private fun load(): Synthesizer? = engine ?: if (broken) null else try { open().also { engine = it; rate = it.rate } } catch (e: Throwable) {
        Log.e("Jarvis", "Voix naturelle impossible à charger", e)
        broken = true
        null
    }

    private fun make(text: String, speaker: Int, speed: Float): ShortArray? {
        val id = "$speaker/$speed/$text"
        ready[id]?.let { return it }
        val voice = load() ?: return null
        val start = SystemClock.elapsedRealtime()
        val samples = voice.speak(text, speaker, speed, care = if (slowness > LATE) 3 else if (slowness > HURRY) 4 else 5)
        if (samples.isEmpty()) return null
        val lasts = samples.size.toFloat() / rate
        if (lasts > 1.5f) { // Un mot tout seul coûte presque autant qu'une phrase : il ne dit rien de la vitesse du téléphone.
            val took = (SystemClock.elapsedRealtime() - start) / 1000f / lasts
            slowness = if (measures++ == 0) took else slowness * 0.6f + took * 0.4f
            tooSlow.value = hopeless
        }
        return samples.toShorts().also { if (text.length <= 40) ready[id] = it }
    }

    /** Charge le moteur à l'avance. */
    suspend fun prepare() = withContext(worker) { load() != null }

    /** Parle et attend la fin. Renvoie faux si cette voix ne peut pas servir : l'autre prend le relais. */
    suspend fun speak(text: String, speaker: Int, speed: Float): Boolean {
        if (broken || hopeless) return false
        val pieces = Speech.pieces(text)
        val sounds = Channel<ShortArray?>(2).also { queue = it }
        val session = stops.get()
        val maker = making.launch {
            try {
                for (piece in pieces) { if (session != stops.get()) break; sounds.send(make(piece, speaker, speed)) }
            } catch (e: CancellationException) { throw e } catch (_: ClosedSendChannelException) { // On l'a fait taire pendant qu'il préparait la suite.
            } catch (e: Throwable) { Log.e("Jarvis", "Voix naturelle", e); broken = true; sounds.trySend(null) } finally { sounds.close() }
        }
        var out: Output? = null
        return try {
            for (sound in sounds) {
                if (session != stops.get()) break
                if (sound == null) { if (out == null) return false else break }
                val speakerOut = out ?: output(rate).also { out = it; playing = it }
                speakerOut.play(sound)
            }
            if (session == stops.get()) out?.drain()
            true
        } finally { maker.cancel(); playing = null; out?.release() }
    }

    fun stop() { stops.incrementAndGet(); queue?.close(); playing?.flush() }

    fun release() {
        stop()
        broken = true
        making.cancel()
        worker.executor.execute { engine?.release(); engine = null }
        worker.close()
    }

    companion object {
        /** À partir d'ici, il soigne un peu moins pour aller plus vite, puis encore un peu moins. */
        private const val HURRY = 0.75f
        private const val LATE = 0.95f
        /** À partir d'ici, la voix du téléphone est plus agréable qu'une voix hachée. */
        private const val TOO_SLOW = 1.25f

        /** Le téléphone n'arrive pas à suivre : Jarvis a repris l'autre voix. */
        val tooSlow = MutableStateFlow(false)

        fun from(dir: File, store: PackStore) = NaturalVoice({ store.loading(true); try { Supertonic(dir) } finally { store.loading(false) } })

        /** Voix du modèle, avec leur hauteur mesurée en français. Les graves d'abord. */
        val SPEAKERS = listOf(9 to "Atlas, très grave", 6 to "Hugo, grave", 7 to "Léon, posé", 8 to "Marc, clair", 5 to "Noé, jeune", 4 to "Alice, douce", 2 to "Rose, chaude", 0 to "Emma, claire", 3 to "Lina, vive", 1 to "Zoé, aiguë")
    }
}
