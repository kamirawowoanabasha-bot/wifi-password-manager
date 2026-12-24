package com.jarvis.perso

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch

@RunWith(RobolectricTestRunner::class)
class NaturalVoiceTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val made = CopyOnWriteArrayList<String>()
    private val played = CopyOnWriteArrayList<Int>()
    @Volatile private var loud = false
    private var opened = 0

    /** Une lettre fait 100 échantillons ; [slow] : secondes passées pour une seconde de voix. */
    private inner class Fake(val slow: Double = 0.2, val gate: CountDownLatch? = null, val fail: Boolean = false) : Synthesizer {
        override val rate = 1_000
        var quick = 0
        override fun speak(text: String, speaker: Int, speed: Float, care: Int): FloatArray {
            made += text
            if (fail) error("moteur cassé")
            if (made.size > 1) gate?.await()
            if (care < 5) quick++
            val seconds = text.length * 100 / 1000.0
            ShadowSystemClock.advanceBy(Duration.ofMillis((seconds * slow * 1000).toLong()))
            return FloatArray(text.length * 100) { 0.1f }
        }
        override fun release() = Unit
    }

    private fun voice(engine: Synthesizer) = NaturalVoice({ opened++; engine }, {
        object : Output {
            override fun play(samples: ShortArray) { played += samples.size / 100 }
            override fun flush() { loud = false }
            override val silent get() = !loud
            override fun release() = Unit
        }
    })

    private val long = "Bonjour Karim. Il fait très beau ce matin à Lyon, avec un grand soleil. " + "Cet après-midi, quelques nuages passeront, mais sans pluie. ".repeat(4)

    @Test fun `parle morceau par morceau, dans l'ordre`() {
        val voice = voice(Fake())
        assertTrue(runBlocking { voice.speak(long, 8, 1f) })
        assertTrue("$made", made.size >= 3 && made[0].length <= 90)
        assertEquals(made.map { it.length }, played.toList())
        assertEquals(long.trim(), made.joinToString(" "))
        assertEquals(1, opened)
        runBlocking { repeat(2) { voice.speak("Oui ?", 8, 1f) } }
        assertEquals("un mot court n'est fabriqué qu'une fois", 1, made.count { it == "Oui ?" })
        voice.release()
    }

    @Test fun `se tait tout de suite, meme si le moteur travaille encore`() = runBlocking {
        val gate = CountDownLatch(1)
        val voice = voice(Fake(gate = gate))
        loud = true
        val speech = async { voice.speak(long, 8, 1f) }
        // Le premier morceau sort du haut-parleur, le deuxième est en fabrication.
        withTimeout(5_000) { while (made.size < 2 || played.isEmpty()) delay(5) }
        voice.stop()
        withTimeout(1_000) { speech.await() }
        assertEquals("rien après « stop »", 1, played.size)
        gate.countDown()
        assertTrue("la phrase suivante passe", withTimeout(5_000) { voice.speak("Oui ?", 8, 1f) })
        val cancelled = launch { voice.speak(long, 8, 1f) }
        delay(50); cancelled.cancel()
        withTimeout(1_000) { cancelled.join() }
        voice.release()
    }

    @Test fun `laisse la place a l'autre voix si le telephone ne suit pas`() {
        val lazy = Fake(slow = 3.0)
        val voice = voice(lazy)
        runBlocking { assertTrue("la première phrase est quand même dite", voice.speak(long, 8, 1f)); assertFalse(voice.speak(long, 8, 1f)) }
        assertTrue(lazy.quick > 0); assertTrue(NaturalVoice.tooSlow.value)
        NaturalVoice.tooSlow.value = false

        val tired = Fake(slow = 0.9)
        runBlocking { val ok = voice(tired); repeat(3) { assertTrue(ok.speak(long, 8, 1f)) } }
        assertTrue("un peu lent : il soigne moins mais garde sa voix", tired.quick > 0)
        assertFalse(runBlocking { voice(Fake(fail = true)).speak("Bonjour", 8, 1f) })
        assertFalse(runBlocking { NaturalVoice({ error("fichier abîmé") }, { error("jamais") }).speak("Bonjour", 8, 1f) })
    }
}
