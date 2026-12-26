package com.jarvis.perso

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.os.Bundle
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.jarvis.perso.core.Envelope
import com.jarvis.perso.core.Speech
import com.jarvis.perso.core.toFloats
import com.jarvis.perso.core.toShorts
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** La voix de Jarvis : la voix naturelle si elle est installée, sinon la synthèse vocale gratuite d'Android. */
class Voice(context: Context, private val settings: Settings) {
    private val android = AndroidVoice(context, settings)
    private var natural: NaturalVoice? = null

    /** Branche ou débranche la voix naturelle. */
    fun attach(voice: NaturalVoice?) { val old = natural; natural = voice; old?.release() }

    /** Parle et attend la fin de la phrase. */
    suspend fun speak(text: String) {
        val readable = Speech.readable(text)
        if (readable.isBlank()) return
        val better = natural.takeIf { settings.naturalVoice }
        if (better?.speak(readable, settings.speaker, settings.speed) != true) android.speak(readable)
    }

    fun stop() { natural?.stop(); android.stop(); JarvisState.level.value = 0f }

    fun chime(kind: Chime.Kind) { if (settings.chimes) Chime.play(kind) }

    fun release() { attach(null); android.release() }
}

/** La synthèse vocale fournie avec le téléphone. */
private class AndroidVoice(context: Context, private val settings: Settings) {
    private val ready = CompletableDeferred<Boolean>()
    private val waiting = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val counter = AtomicInteger()
    private val stops = AtomicInteger()
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status -> ready.complete(status == TextToSpeech.SUCCESS) }
    private var configured = false

    /** Le volume de la voix, noté pendant qu'Android la fabrique, pour animer l'orbe quand on l'entend. */
    private val envelope = Envelope()
    @Volatile private var rate = 0
    @Volatile private var startedAt = 0L

    suspend fun speak(text: String) = coroutineScope {
        if (withTimeoutOrNull(5_000) { ready.await() } != true) return@coroutineScope
        if (!configured) configure()
        tts.setSpeechRate(1.08f * settings.speed)
        val session = stops.get()
        val meter = launch { while (true) { JarvisState.level.value = if (startedAt == 0L) 0f else envelope.at(SystemClock.elapsedRealtime() - startedAt) ?: 0f; delay(40) } }
        try {
            for (chunk in text.chunked(TextToSpeech.getMaxSpeechInputLength() - 1)) {
                if (session != stops.get()) break
                val id = "j${counter.incrementAndGet()}"
                val done = CompletableDeferred<Unit>()
                waiting[id] = done
                envelope.clear()
                startedAt = 0
                if (tts.speak(chunk, TextToSpeech.QUEUE_ADD, Bundle(), id) != TextToSpeech.SUCCESS) { waiting.remove(id); break }
                withTimeoutOrNull(3_000L + chunk.length * 150L) { done.await() }
                waiting.remove(id)
            }
        } finally { meter.cancel(); JarvisState.level.value = 0f }
    }

    private fun configure() {
        configured = true
        tts.language = Locale.FRANCE
        tts.setPitch(0.92f)
        tts.setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
        )
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            private fun finish(id: String?) { id?.let { waiting[it]?.complete(Unit) } }
            override fun onStart(id: String?) { startedAt = SystemClock.elapsedRealtime() }
            override fun onDone(id: String?) = finish(id)
            @Deprecated("Requis par la classe parente") override fun onError(id: String?) = finish(id)
            override fun onError(id: String?, code: Int) = finish(id)
            override fun onStop(id: String?, interrupted: Boolean) = finish(id)
            override fun onBeginSynthesis(id: String?, sampleRate: Int, format: Int, channels: Int) { rate = if (format == AudioFormat.ENCODING_PCM_16BIT && channels == 1) sampleRate else 0 }
            override fun onAudioAvailable(id: String?, audio: ByteArray?) { if (audio != null && rate > 0) envelope.add(audio.toShorts().toFloats(), rate) }
        })
    }

    fun stop() {
        stops.incrementAndGet()
        tts.stop()
        waiting.values.forEach { it.complete(Unit) }
    }

    fun release() {
        stop()
        tts.shutdown()
    }
}
