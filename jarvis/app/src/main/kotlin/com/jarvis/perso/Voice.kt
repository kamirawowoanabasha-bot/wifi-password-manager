package com.jarvis.perso

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** La voix de Jarvis : la synthèse vocale gratuite d'Android. */
class Voice(context: Context) {
    private val ready = CompletableDeferred<Boolean>()
    private val waiting = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val counter = AtomicInteger()
    private val stops = AtomicInteger()
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status -> ready.complete(status == TextToSpeech.SUCCESS) }
    private var configured = false

    /** Parle et attend la fin de la phrase. */
    suspend fun speak(text: String) {
        if (text.isBlank() || withTimeoutOrNull(5_000) { ready.await() } != true) return
        if (!configured) configure()
        val session = stops.get()
        for (chunk in text.chunked(TextToSpeech.getMaxSpeechInputLength() - 1)) {
            if (session != stops.get()) return
            val id = "j${counter.incrementAndGet()}"
            val done = CompletableDeferred<Unit>()
            waiting[id] = done
            if (tts.speak(chunk, TextToSpeech.QUEUE_ADD, Bundle(), id) != TextToSpeech.SUCCESS) { waiting.remove(id); return }
            withTimeoutOrNull(3_000L + chunk.length * 150L) { done.await() }
            waiting.remove(id)
        }
    }

    private fun configure() {
        configured = true
        tts.language = Locale.FRANCE
        tts.setSpeechRate(1.08f)
        tts.setPitch(0.92f)
        tts.setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
        )
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            private fun finish(id: String?) { id?.let { waiting[it]?.complete(Unit) } }
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) = finish(id)
            @Deprecated("Requis par la classe parente") override fun onError(id: String?) = finish(id)
            override fun onError(id: String?, code: Int) = finish(id)
            override fun onStop(id: String?, interrupted: Boolean) = finish(id)
        })
    }

    fun stop() {
        stops.incrementAndGet()
        tts.stop()
        waiting.values.forEach { it.complete(Unit) }
    }

    /** Petit « bip » : Jarvis a entendu son nom et attend l'ordre. */
    fun beep() {
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 60)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ tone.release() }, 300)
        }
    }

    fun release() {
        stop()
        tts.shutdown()
    }
}
