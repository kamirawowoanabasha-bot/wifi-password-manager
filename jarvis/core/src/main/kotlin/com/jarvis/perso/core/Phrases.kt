package com.jarvis.perso.core

import kotlin.math.sqrt

/** Écrit ce qu'il entend, par tranches de plus d'une seconde : la fin d'une phrase n'est lue qu'une fois la tranche pleine, ou la phrase fermée. */
interface Scribe {
    fun open()
    /** Renvoie combien de tranches viennent d'être lues. */
    fun hear(samples: FloatArray): Int
    /** Ce qui est écrit pour l'instant. */
    val text: String
    /** Lit ce qui reste, ferme la phrase, et renvoie tout ce qui a été dit. */
    fun close(): String
    /** Oublie la phrase. */
    fun drop()
}

/**
 * Découpe le son en phrases, et décide quand chacune est finie.
 * Dès que la voix s'arrête, la fin d'une phrase dite à Jarvis est lue tout de suite, sans attendre : si l'ordre est complet, il part aussitôt.
 */
class Phrases(
    private val scribe: Scribe,
    /** Quelqu'un parle-t-il ? Ne dit non qu'après [SILENCE_MS] de silence. */
    private val voice: (FloatArray) -> Boolean,
    private val onPartial: (String) -> Unit,
    private val onPhrase: (String, FloatArray) -> Unit,
    /** Le silence qui termine cette phrase, en millisecondes. */
    private val pauseAfter: (String) -> Int = Pause::after,
    /** Cette phrase, comprise en partie, est-elle pour Jarvis ? Les autres ne méritent pas de calculs en plus. */
    private val mine: (String) -> Boolean = { false },
    private val nanos: () -> Long = System::nanoTime,
) {
    private val before = ArrayDeque<FloatArray>()
    private val heard = ArrayList<FloatArray>()
    private var length = 0

    /** Une phrase est en cours. */
    var busy = false
        private set

    /** Ce qui est compris pour l'instant de la phrase en cours. */
    var partial = ""
        private set

    /** Ce que le moteur avait écrit la dernière fois qu'on l'a regardé. */
    private var written = ""

    /** Échantillons de silence depuis la fin de la voix, et le silence à atteindre pour que la phrase soit finie. */
    private var quiet = 0
    private var pause = Pause.NORMAL_MS

    /** La phrase entière, lue dès la fin de la voix. Null si le moteur l'écoute encore. */
    private var whole: String? = null
    /** Sa fin a déjà été cherchée pendant ce silence. */
    private var peeked = false

    /** Les tranches lues depuis le début de la phrase, et le temps que ce téléphone met pour chacune. */
    private var slices = 0
    private var sliceMs = 100.0

    fun accept(samples: FloatArray) {
        val speaking = voice(samples)
        if (!busy) {
            before.addLast(samples)
            if (before.size > PRE_ROLL) before.removeFirst()
            if (!speaking) return
            // On rejoue la dernière demi-seconde pour ne pas couper le début de « Jarvis ».
            heard += before
            before.clear()
            busy = true; length = 0; pause = Pause.NORMAL_MS; written = ""; partial = ""
            listen()
        } else {
            heard += samples
            // La voix reprend : la phrase n'était pas finie, et le moteur la réécoute depuis le début.
            if (whole == null) hear(samples) else if (speaking) listen()
        }
        length += samples.size
        if (speaking) { quiet = 0; peeked = false } else quiet += samples.size
        if (whole == null && scribe.text != written) { written = scribe.text; understand(written) }
        if (quiet > 0 && !peeked) { peeked = true; peek() }
        if (quiet > 0 && over() || length > MAX_PHRASE) finish()
    }

    /** Oublie ce qui est en cours. */
    fun reset() {
        scribe.drop()
        busy = false; whole = null; partial = ""
        before.clear()
        heard.clear()
    }

    /** Le moteur écoute la phrase depuis son début. */
    private fun listen() {
        whole = null; slices = 0
        scribe.open()
        heard.forEach(::hear)
    }

    private fun hear(samples: FloatArray) {
        val start = nanos()
        val read = scribe.hear(samples)
        if (read == 0) return
        slices += read
        sliceMs = sliceMs * 0.7 + (nanos() - start) / 1e6 / read * 0.3
    }

    private fun understand(text: String) {
        if (text == partial || text.isEmpty()) return
        partial = text
        pause = pauseAfter(text)
        onPartial(text)
    }

    /** Lit la phrase jusqu'au bout pendant le silence, si ce téléphone en a le temps. S'il reste sûrement quelque chose à dire, le moteur se remet aussitôt à écouter. */
    private fun peek() {
        if (!mine(partial) || TAIL * sliceMs > Pause.NORMAL_MS - SILENCE_MS || slices * sliceMs > REPLAY_MS) return
        val text = scribe.close()
        understand(text)
        if (pause <= Pause.NORMAL_MS && text == partial) whole = text else listen()
    }

    private fun over(): Boolean {
        val silence = SILENCE_MS + quiet * 1000 / SAMPLES
        return silence >= pause && (silence >= Pause.SHORT_MS || calm())
    }

    /** [voice] met un moment à être sûre que l'on reparle : avant de conclure très vite, il faut que ce soit vraiment silencieux. */
    private fun calm(): Boolean {
        val levels = heard.map(::level)
        return levels.takeLast(LAST).max() < levels.sorted()[levels.size * 3 / 4] * CALM
    }

    private fun level(samples: FloatArray): Float { var sum = 0f; for (x in samples) sum += x * x; return sqrt(sum / samples.size) }

    private fun finish() {
        val text = whole ?: scribe.close()
        busy = false; whole = null; partial = ""
        val audio = FloatArray(heard.sumOf { it.size })
        heard.fold(0) { at, part -> part.copyInto(audio, at); at + part.size }
        heard.clear()
        if (text.isNotEmpty()) onPhrase(text, audio)
    }

    companion object {
        /** Silence après lequel la voix est jugée arrêtée ; la phrase, elle, attend [Pause]. */
        const val SILENCE_MS = 300
        private const val SAMPLES = 16_000
        private const val PRE_ROLL = 20
        private const val MAX_PHRASE = SAMPLES * 25
        /** Les tranches qu'il reste au plus à lire pour fermer une phrase. */
        private const val TAIL = 2
        /** Si la voix reprend, réécouter la phrase ne doit pas prendre plus longtemps. */
        private const val REPLAY_MS = 900
        /** Les derniers instants, et leur force par rapport à celle de la voix. */
        private const val LAST = 3
        private const val CALM = 0.35f
    }
}
