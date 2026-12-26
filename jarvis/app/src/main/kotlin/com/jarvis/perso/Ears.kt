package com.jarvis.perso

import android.content.res.AssetManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.jarvis.perso.core.Echo
import com.jarvis.perso.core.Gain
import com.jarvis.perso.core.NameEar
import com.jarvis.perso.core.Pause
import com.jarvis.perso.core.Phrase
import com.jarvis.perso.core.Phrases
import com.jarvis.perso.core.Scribe
import com.jarvis.perso.core.Script
import com.jarvis.perso.core.SoundImage
import com.jarvis.perso.core.WakeWord
import com.jarvis.perso.core.toFloats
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
class Transcriber(
    assets: AssetManager?, dir: String = "models", onPartial: (String) -> Unit, onPhrase: (Phrase) -> Unit, pauseAfter: (String) -> Int = Pause::after, mine: (String) -> Boolean = { false },
    name: (FloatArray) -> NameEar.Heard? = { null },
) {
    private val vad = Vad(
        assets,
        VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = "$dir/silero_vad.onnx", threshold = 0.45f, minSilenceDuration = Phrases.SILENCE_MS / 1000f, minSpeechDuration = 0.15f,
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
                // Un seul cœur : à deux, ils passent leur temps à s'attendre. Même texte, aussi vite, et deux fois moins de calcul.
                tokens = "$dir/tokens.txt", numThreads = 1, provider = "cpu",
            ),
            enableEndpoint = false, decodingMethod = "greedy_search",
        ),
    )
    private val scribe = object : Scribe {
        private var stream: OnlineStream? = null
        override var script = Script.EMPTY
            private set

        override fun open() { drop(); stream = recognizer.createStream("") }
        override fun hear(samples: FloatArray): Int {
            val s = stream ?: return 0
            s.acceptWaveform(samples, SAMPLE_RATE)
            return decode(s).also { if (it > 0) script = script(s) }
        }
        override fun close(): Script { val s = stream ?: return Script.EMPTY; stream = null; script = Script.EMPTY; return close(s) }
        override fun drop() { stream?.release(); stream = null; script = Script.EMPTY }
    }
    private val phrases = Phrases(scribe, ::hears, onPartial, onPhrase, pauseAfter, mine, name)

    /** Une phrase est en cours. */
    val busy: Boolean get() = phrases.busy

    /** Ce qui est compris pour l'instant de la phrase en cours. */
    val partial: String get() = phrases.partial

    /** Dit seulement si quelqu'un parle, sans transcrire. */
    fun hears(samples: FloatArray): Boolean {
        vad.acceptWaveform(samples)
        while (!vad.empty()) vad.pop()
        return vad.isSpeechDetected()
    }

    /** [samples] : exactement [WINDOW] échantillons entre -1 et 1, amplifiés [gain] fois. */
    fun accept(samples: FloatArray, gain: Float = 1f) = phrases.accept(samples, gain)

    /** Oublie ce qui est en cours, par exemple la propre voix de Jarvis. */
    fun reset() {
        phrases.reset()
        vad.reset()
        vad.clear()
    }

    /** Relit un son entier, après [shift] secondes de silence. */
    fun again(audio: FloatArray, shift: Float): Script {
        val s = recognizer.createStream("")
        s.acceptWaveform(FloatArray((SAMPLE_RATE * shift).toInt()), SAMPLE_RATE)
        s.acceptWaveform(audio, SAMPLE_RATE)
        return close(s)
    }

    /** Ajoute assez de silence pour que la dernière tranche soit lue elle aussi, avec le dernier mot. */
    private fun close(s: OnlineStream): Script {
        s.acceptWaveform(FloatArray(SAMPLE_RATE * 3 / 2), SAMPLE_RATE)
        s.inputFinished()
        decode(s)
        return script(s).also { s.release() }
    }

    private fun script(s: OnlineStream): Script = recognizer.getResult(s).let { Script.of(it.text.trim(), it.tokens, it.timestamps) }

    private fun decode(s: OnlineStream): Int { var slices = 0; while (recognizer.isReady(s)) { recognizer.decode(s); slices++ }; return slices }

    fun release() {
        scribe.drop()
        recognizer.release()
        vad.release()
    }

    companion object { const val WINDOW = 512 }
}

/** Écoute le micro dans son propre fil d'exécution. */
class Ears(
    private val assets: AssetManager,
    private val onReady: () -> Unit,
    private val onPartial: (String) -> Unit,
    /** La phrase telle qu'elle est comprise au bout du compte, le son, puis ce que la petite oreille avait d'abord écrit. */
    private val onPhrase: (String, FloatArray, String) -> Unit,
    /** On vient de couper la parole à Jarvis. */
    private val onCut: (Echo.Cut) -> Unit,
    /** Vrai si cette phrase est pour Jarvis : elle vaut une deuxième écoute, sauf si [sure] le dit. */
    private val matters: (String) -> Boolean,
    private val sure: (String) -> Boolean,
    /** Choisit entre ces écoutes d'une même phrase et ses relectures. Vrai si son nom a été reconnu à l'oreille, même sans certitude. */
    private val clearest: (List<String>, Boolean, (Int) -> String) -> String,
    private val onError: (String) -> Unit,
) {
    @Volatile private var running = false
    @Volatile private var fine: FineEar? = null
    @Volatile private var spoken: String? = null
    @Volatile private var forget = false
    private var thread: Thread? = null

    /** N'écoute plus rien. */
    @Volatile var muted = false

    /** Amplifie les voix faibles ou lointaines. */
    @Volatile var far = true

    /** Pendant une conversation en direct, reçoit le son du micro et dit si quelqu'un parle. La transcription locale se repose. */
    @Volatile var live: ((ShortArray, Boolean) -> Unit)? = null

    @Volatile private var noisyUntil = 0L

    /** Le téléphone va faire du bruit pendant [ms] : l'oreille garde ses réglages. */
    fun ignore(ms: Long) { noisyUntil = SystemClock.elapsedRealtime() + ms }

    /** Branche ou débranche l'écoute précise. */
    fun attach(ear: FineEar?) { val old = fine; fine = ear; old?.release() }

    /** Jarvis commence à dire [text] : on ne guette plus que son nom ou « stop ». */
    fun talking(text: String) { spoken = text }

    /** Jarvis a fini de parler. */
    fun silent() { if (spoken != null) { forget = true; spoken = null } }

    fun start() {
        if (running) return
        running = true
        thread = Thread(::loop, "jarvis-ears").apply { start() }
    }

    fun stop() {
        running = false
        thread = null
    }

    private fun partial(text: String) {
        val own = spoken
        if (own != null) { interrupt(text, own); return }
        if (matters(text)) fine?.prepare()
        onPartial(text)
    }

    private fun phrase(heard: Phrase, read: (FloatArray, Float) -> Script) {
        val text = heard.text
        val own = spoken
        if (own != null) { interrupt(text, own); return }
        val better = if ((matters(text) || WakeWord.perhaps(text)) && !sure(text) && !heard.alone) fine?.transcribe(heard.sound())?.let { if (heard.sure) heard.named(it) else it } else null
        val best = clearest(if (better.isNullOrEmpty()) listOf(text) else listOf(bestOf(text, better), text), heard.order > 0 && !heard.alone) { heard.again(it, read) }
        if (best.isNotEmpty()) onPhrase(best, heard.audio, text)
    }

    /** Dès cet instant la phrase est pour Jarvis : la suite arrive normalement dans [onPhrase]. */
    private fun interrupt(text: String, own: String) {
        val cut = Echo.cut(text, own) ?: return
        spoken = null
        called = cut is Echo.Cut.Called
        onCut(cut)
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        var transcriber: Transcriber? = null
        var names: LiteNet? = null
        var mic: Mic? = null
        try {
            // Sans lui, il reste ce que la petite oreille écrit.
            names = runCatching { LiteNet(assets, "jarvis.tflite", NameEar.FRAMES * SoundImage.BANDS, listOf(NameEar.PLACES)) }.onFailure { Log.e("Jarvis", "Son nom ne sera reconnu qu'à l'écrit", it) }.getOrNull()
            val listener = Transcriber(
                assets, onPartial = { if (!muted) partial(it) },
                onPhrase = { heard -> if (!muted) phrase(heard) { sound, shift -> transcriber?.again(sound, shift) ?: Script.EMPTY } },
                mine = { !muted && spoken == null && matters(it) },
                name = names?.let { net -> NameEar { image, scores -> net.run(image, scores) }::find } ?: { null },
            )
            transcriber = listener
            // Chaque réglage du micro a son propre niveau : la voix de Jarvis ne doit pas assourdir l'écoute qui suit.
            val gains = mapOf(true to Gain(), false to Gain())
            /** Les deux dernières secondes entendues pendant que Jarvis parle dans une conversation en direct. */
            val recent = ArrayDeque<ShortArray>()
            val shorts = ShortArray(Transcriber.WINDOW)
            var ready = false
            var idle = false
            var failures = 0
            while (running) {
                val direct = live
                // Quand on le coupe, la suite de la phrase arrive : changer de micro maintenant en avalerait un mot.
                val echoless = spoken != null || direct != null || mic?.echoless == true && listener.busy
                if (mic != null && mic.echoless != echoless) { mic.release(); mic = null }
                val open = mic ?: Mic.open(echoless)?.also { mic = it }
                if (open == null) {
                    if (++failures > 20) error("micro indisponible")
                    Thread.sleep(500)
                    continue
                }
                if (!ready) { ready = true; onReady() }
                if (!open.read(shorts) { running }) { // Le micro a été repris par une autre application : on le rouvre.
                    open.release()
                    mic = null
                    Thread.sleep(300)
                    continue
                }
                failures = 0
                fine?.rest()
                val gain = gains.getValue(open.echoless)
                val samples = gain.apply(shorts, learn = SystemClock.elapsedRealtime() > noisyUntil).let { if (far) it else shorts.toFloats() }
                if (direct != null && spoken == null) {
                    // On l'a appelé pendant qu'il parlait : ces premiers mots comptent. Sinon, seulement l'instant qui suit sa voix.
                    recent.takeLast(if (called) RECENT else JUST_AFTER).forEach { direct(it, called) }
                    recent.clear()
                    called = false
                    idle = true
                    direct(shorts.copyOf(), listener.hears(samples))
                    JarvisState.hear(gain.level)
                    continue
                }
                if (direct != null) { recent.addLast(shorts.copyOf()); if (recent.size > RECENT) recent.removeFirst() }
                if (muted) { idle = true; continue }
                if (idle) { idle = false; listener.reset() }
                if (forget) {
                    forget = false
                    // Quelqu'un a commencé à répondre sans attendre la fin : on garde ses premiers mots.
                    val answering = listener.partial.isNotEmpty() && !Echo.repeats(listener.partial, last)
                    if (!answering) listener.reset()
                }
                spoken?.let { last = it }
                JarvisState.hear(gain.level)
                listener.accept(samples, if (far) gain.gain else 1f)
            }
        } catch (e: Throwable) {
            Log.e("Jarvis", "Écoute interrompue", e)
            if (running) onError(e.message ?: e.javaClass.simpleName)
        } finally {
            running = false
            mic?.release()
            transcriber?.release()
            names?.close()
            attach(null)
        }
    }

    /** La dernière chose dite par Jarvis, et s'il vient d'être appelé pendant qu'il la disait. Uniquement dans la boucle. */
    private var last = ""
    private var called = false

    private companion object {
        const val RECENT = 60
        const val JUST_AFTER = 8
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
