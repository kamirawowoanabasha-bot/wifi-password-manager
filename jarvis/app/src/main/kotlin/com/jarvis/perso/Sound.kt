package com.jarvis.perso

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import android.os.SystemClock
import com.jarvis.perso.core.loudness
import com.jarvis.perso.core.toFloats
import com.jarvis.perso.core.toShorts
import kotlinx.coroutines.delay
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

private val SPEECH: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

/**
 * Le micro. [echoless] : réglage des appels, qui retire de l'enregistrement ce qui sort du haut-parleur.
 * Il sert quand Jarvis parle ; sinon, le réglage de la reconnaissance vocale entend mieux de loin.
 */
class Mic private constructor(private val record: AudioRecord, val echoless: Boolean) {
    /** À garder en mémoire : Android coupe un effet que plus personne ne tient. */
    private val effects: List<AudioEffect> = if (!echoless) emptyList() else listOfNotNull(
        runCatching { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(record.audioSessionId) else null }.getOrNull(),
        runCatching { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(record.audioSessionId) else null }.getOrNull(),
    ).onEach { runCatching { it.enabled = true } }

    /** Remplit [into]. Renvoie faux si le micro a été repris par une autre application. */
    fun read(into: ShortArray, running: () -> Boolean): Boolean {
        var read = 0
        while (read < into.size && running()) {
            val n = record.read(into, read, into.size - read)
            if (n <= 0) return false
            read += n
        }
        return read == into.size
    }

    fun release() { effects.forEach { runCatching { it.release() } }; runCatching { record.release() } }

    companion object {
        /** Assez pour ne rien perdre pendant la deuxième écoute. */
        private const val BUFFER_S = 6

        @SuppressLint("MissingPermission") // Vérifiée avant de lancer le service.
        fun open(echoless: Boolean): Mic? {
            val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val source = if (echoless) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION
            val record = AudioRecord(source, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, SAMPLE_RATE * 2 * BUFFER_S))
            if (record.state != AudioRecord.STATE_INITIALIZED) { record.release(); return null }
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) { record.release(); return null }
            return Mic(record, echoless)
        }
    }
}

/** Joue une voix à mesure qu'elle arrive. */
interface Output {
    fun play(samples: ShortArray)
    /** Se tait tout de suite et oublie la suite. */
    fun flush()
    /** Vrai quand tout ce qui a été confié a été entendu. */
    val silent: Boolean
    fun release()
}

suspend fun Output.drain() { while (!silent) delay(30) }

/** Haut-parleur, avec le volume de la voix publié au moment où on l'entend. */
class Speaker(private val rate: Int) : Output {
    private val queue = LinkedBlockingQueue<ShortArray>()
    private val pending = AtomicInteger()
    private val generation = AtomicInteger()
    @Volatile private var open = true
    private val lock = Any()
    private var written = 0L
    private var lastHead = 0L
    private var movedAt = 0L
    private val track = AudioTrack(
        SPEECH, AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build(),
        maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), rate / 5 * 2), AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE,
    ).also { runCatching { it.setStartThresholdInFrames(rate / 50) } } // Sans cela, un mot plus court que la réserve d'Android ne partirait jamais.
    private val thread = Thread(::loop, "jarvis-speaker").apply { start() }

    override fun play(samples: ShortArray) { if (open && samples.isNotEmpty()) { pending.addAndGet(samples.size); queue.put(samples) } }

    override fun flush() {
        generation.incrementAndGet()
        queue.clear()
        pending.set(0)
        synchronized(lock) { runCatching { track.pause(); track.flush(); track.play() }; written = 0 }
        JarvisState.level.value = 0f
    }

    override val silent: Boolean get() = pending.get() == 0 && synchronized(lock) { !open || written <= head() || stalled() }

    private fun head() = track.playbackHeadPosition.toLong() and 0xffffffffL

    /** Sur certains téléphones, les tout derniers échantillons restent coincés : un son qui n'avance plus est un son fini. */
    private fun stalled(): Boolean {
        val at = head()
        val time = SystemClock.elapsedRealtime()
        if (at != lastHead) { lastHead = at; movedAt = time }
        return time - movedAt > 500
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        runCatching { track.play() }
        val slice = rate / 25
        var spoke = false
        while (open) {
            val samples = try { queue.poll(200, TimeUnit.MILLISECONDS) } catch (e: InterruptedException) { break }
            if (samples == null) { if (spoke && silent) { spoke = false; JarvisState.level.value = 0f }; continue }
            spoke = true
            val mine = generation.get()
            var at = 0
            while (at < samples.size && open && mine == generation.get()) {
                val n = minOf(slice, samples.size - at)
                val done = track.write(samples, at, n)
                if (done <= 0) break
                synchronized(lock) { if (mine == generation.get()) { written += done; movedAt = SystemClock.elapsedRealtime(); pending.addAndGet(-done) } }
                JarvisState.level.value = loudness(samples.copyOfRange(at, at + done).toFloats())
                at += done
            }
            // Android n'a pas voulu de la suite : elle ne sera jamais entendue.
            if (mine == generation.get() && at < samples.size) pending.addAndGet(at - samples.size)
        }
        runCatching { track.release() }
    }

    override fun release() { open = false; queue.clear(); runCatching { track.pause() }; JarvisState.level.value = 0f; thread.interrupt() }
}

/** Petits signaux sonores, fabriqués sur place. */
object Chime {
    enum class Kind(val notes: List<Double>) { LISTEN(listOf(784.0, 1175.0)), CLOSE(listOf(1175.0, 784.0)), DONE(listOf(988.0)), REMIND(listOf(784.0, 988.0, 1175.0, 1568.0)) }
    private const val RATE = 44_100

    internal fun sound(kind: Kind): ShortArray {
        val gap = RATE * 90 / 1000
        val length = RATE * 260 / 1000
        val mix = FloatArray(gap * (kind.notes.size - 1) + length)
        kind.notes.forEachIndexed { n, frequency ->
            for (i in 0 until length) {
                val t = i / RATE.toDouble()
                val shape = minOf(1.0, i / 200.0) * exp(-t * 16) * minOf(1.0, (length - i) / 400.0)
                mix[n * gap + i] += (0.22 * shape * (sin(2 * PI * frequency * t) + 0.25 * sin(4 * PI * frequency * t))).toFloat()
            }
        }
        return mix.toShorts()
    }

    fun play(kind: Kind) {
        runCatching {
            val samples = sound(kind)
            val track = AudioTrack(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build(),
                samples.size * 2, AudioTrack.MODE_STATIC, AudioManager.AUDIO_SESSION_ID_GENERATE,
            )
            track.write(samples, 0, samples.size)
            track.play()
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ track.release() }, samples.size * 1000L / RATE + 250)
        }
    }
}

/** Baisse ou suspend la musique des autres applications pendant qu'on se parle, puis la rend. [onLost] : une autre application, ou un appel, prend le son. */
class Focus(context: Context, private val onLost: () -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var request: AudioFocusRequest? = null
    private var strong = false

    /** [pause] : la musique s'arrête le temps d'une vraie conversation, au lieu de baisser. */
    fun take(pause: Boolean) {
        if (request != null && (strong || !pause)) return
        release()
        val kind = if (pause) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        val next = AudioFocusRequest.Builder(kind).setAudioAttributes(SPEECH).setOnAudioFocusChangeListener {
            if (it == AudioManager.AUDIOFOCUS_LOSS) request = null
            if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) onLost()
        }.build()
        if (audio.requestAudioFocus(next) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { request = next; strong = pause }
    }

    fun release() { request?.let(audio::abandonAudioFocusRequest); request = null; strong = false }
}

/** Un casque qui couvre les oreilles ou un kit mains libres : le micro n'entend pas la voix de Jarvis. */
fun wearsHeadphones(context: Context): Boolean = context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
    // Une enceinte Bluetooth se déclare comme un casque Bluetooth classique : dans le doute, on se méfie de l'écho.
    it.type in setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID)
}
