package com.jarvis.perso

import android.annotation.SuppressLint
import android.content.res.AssetManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.util.Log
import com.jarvis.perso.core.WakeWord
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig

const val SAMPLE_RATE = 16_000

/**
 * Transforme le son en phrases, entièrement sur le téléphone.
 * Un détecteur de voix très léger tourne en continu ; la transcription ne démarre que si quelqu'un parle.
 */
class Transcriber(assets: AssetManager?, dir: String = "models", private val onPartial: (String) -> Unit, private val onPhrase: (String, FloatArray) -> Unit) {
    private val vad = Vad(
        assets,
        VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = "$dir/silero_vad.onnx", threshold = 0.45f, minSilenceDuration = 0.8f, minSpeechDuration = 0.15f,
                windowSize = WINDOW, maxSpeechDuration = 20f,
            ),
            sampleRate = SAMPLE_RATE, numThreads = 1, provider = "cpu",
        ),
    )
    private val recognizer = OnlineRecognizer(
        assets,
        OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80, dither = 0f),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(encoder = "$dir/encoder.onnx", decoder = "$dir/decoder.onnx", joiner = "$dir/joiner.onnx"),
                tokens = "$dir/tokens.txt", numThreads = 2, provider = "cpu",
            ),
            enableEndpoint = false, decodingMethod = "greedy_search",
        ),
    )
    private val before = ArrayDeque<FloatArray>()
    private var stream: OnlineStream? = null
    private val heard = ArrayList<FloatArray>()
    private var length = 0
    private var partial = ""

    /** [samples] : exactement [WINDOW] échantillons entre -1 et 1. */
    fun accept(samples: FloatArray) {
        vad.acceptWaveform(samples)
        while (!vad.empty()) vad.pop()
        val speaking = vad.isSpeechDetected()
        val current = stream
        if (current == null) {
            before.addLast(samples)
            if (before.size > PRE_ROLL) before.removeFirst()
            if (!speaking) return
            // On rejoue la dernière demi-seconde pour ne pas couper le début de « Jarvis ».
            stream = recognizer.createStream("").also { s -> before.forEach { s.acceptWaveform(it, SAMPLE_RATE) } }
            heard += before
            before.clear()
            length = 0
        } else {
            current.acceptWaveform(samples, SAMPLE_RATE)
            heard += samples
        }
        val active = stream ?: return
        decode(active)
        length += samples.size
        val text = recognizer.getResult(active).text.trim()
        if (text != partial && text.isNotEmpty()) { partial = text; onPartial(text) }
        if (!speaking || length > MAX_PHRASE) finish()
    }

    /** Oublie ce qui est en cours, par exemple la propre voix de Jarvis. */
    fun reset() {
        stream?.release()
        stream = null
        partial = ""
        before.clear()
        heard.clear()
        vad.reset()
        vad.clear()
    }

    private fun finish() {
        val done = stream ?: return
        done.acceptWaveform(FloatArray(SAMPLE_RATE / 2), SAMPLE_RATE)
        done.inputFinished()
        decode(done)
        val text = recognizer.getResult(done).text.trim()
        done.release()
        stream = null
        partial = ""
        val audio = FloatArray(heard.sumOf { it.size })
        heard.fold(0) { at, part -> part.copyInto(audio, at); at + part.size }
        heard.clear()
        if (text.isNotEmpty()) onPhrase(text, audio)
    }

    private fun decode(s: OnlineStream) { while (recognizer.isReady(s)) recognizer.decode(s) }

    fun release() {
        stream?.release()
        stream = null
        recognizer.release()
        vad.release()
    }

    companion object {
        const val WINDOW = 512
        private const val PRE_ROLL = 20
        private const val MAX_PHRASE = SAMPLE_RATE * 25
    }
}

/** Écoute le micro dans son propre fil d'exécution. */
class Ears(
    private val assets: AssetManager,
    private val onReady: () -> Unit,
    private val onPartial: (String) -> Unit,
    private val onPhrase: (String, FloatArray) -> Unit,
    /** Vrai si cette phrase vaut une deuxième écoute. */
    private val matters: (String) -> Boolean,
    private val onError: (String) -> Unit,
) {
    @Volatile private var running = false
    @Volatile var muted = false
    @Volatile private var fine: FineEar? = null
    private var thread: Thread? = null

    /** Branche ou débranche l'écoute précise. */
    fun attach(ear: FineEar?) { val old = fine; fine = ear; old?.release() }

    fun start() {
        if (running) return
        running = true
        thread = Thread(::loop, "jarvis-ears").apply { start() }
    }

    fun stop() {
        running = false
        thread = null
    }

    @SuppressLint("MissingPermission") // La permission est vérifiée avant de lancer le service.
    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        var transcriber: Transcriber? = null
        var record: AudioRecord? = null
        try {
            val listener = Transcriber(
                assets,
                onPartial = { if (!muted) { if (matters(it)) fine?.prepare(); onPartial(it) } },
                onPhrase = { text, audio -> if (!muted) onPhrase(if (matters(text)) fine?.transcribe(audio)?.let { better -> bestOf(text, better) } ?: text else text, audio) },
            )
            transcriber = listener
            var ready = false
            val shorts = ShortArray(Transcriber.WINDOW)
            var wasMuted = false
            var failures = 0
            while (running) {
                val mic = record ?: open().also { record = it }
                if (mic == null) {
                    if (++failures > 20) error("micro indisponible")
                    Thread.sleep(500)
                    continue
                }
                if (!ready) { ready = true; onReady() }
                var read = 0
                while (read < shorts.size && running) {
                    val n = mic.read(shorts, read, shorts.size - read)
                    if (n <= 0) break
                    read += n
                }
                if (read < shorts.size) { // Le micro a été repris par une autre application : on le rouvre.
                    mic.release()
                    record = null
                    Thread.sleep(300)
                    continue
                }
                failures = 0
                fine?.rest()
                if (muted) { wasMuted = true; continue }
                if (wasMuted) { wasMuted = false; listener.reset() }
                listener.accept(FloatArray(shorts.size) { shorts[it] / 32768f })
            }
        } catch (e: Throwable) {
            Log.e("Jarvis", "Écoute interrompue", e)
            if (running) onError(e.message ?: e.javaClass.simpleName)
        } finally {
            running = false
            record?.release()
            transcriber?.release()
            attach(null)
        }
    }

    @SuppressLint("MissingPermission")
    private fun open(): AudioRecord? {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, SAMPLE_RATE * 2 * BUFFER_S),
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) { record.release(); return null }
        record.startRecording()
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) { record.release(); return null }
        return record
    }

    private companion object {
        /** Assez pour ne rien perdre pendant la deuxième écoute. */
        const val BUFFER_S = 6
    }
}

/** Enregistrement au format WAV, compris par toutes les IA. */
fun wav(samples: FloatArray): ByteArray {
    val size = samples.size * 2
    val out = java.nio.ByteBuffer.allocate(44 + size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    out.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        .putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
    samples.forEach { out.putShort((it.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()) }
    return out.array()
}

/** Garde la meilleure transcription, sans perdre le nom « Jarvis » si seule la première l'a reconnu. */
internal fun bestOf(first: String, better: String): String = when {
    WakeWord.find(better) != null || WakeWord.find(first) == null -> better
    WakeWord.maybe(better) && ' ' in better -> "Jarvis, ${better.substringAfter(' ')}"
    else -> first
}
