package com.jarvis.perso.core

import kotlin.math.sqrt

/** Ce que la petite oreille a écrit, et l'instant où elle a entendu chaque mot, en secondes. */
class Script(val text: String, private val words: List<Pair<String, Float>> = emptyList()) {
    /** Seulement les mots entendus après [second]. */
    fun after(second: Float): String = words.dropWhile { it.second < second }.joinToString(" ") { it.first }

    /** Seulement les mots entendus avant [second]. */
    fun before(second: Float): Script = words.takeWhile { it.second < second }.let { kept -> if (kept.size == words.size) this else Script(kept.joinToString(" ") { it.first }, kept) }

    /** L'instant où le nom a été dit, s'il est écrit. */
    fun called(): Float? {
        val rest = WakeWord.find(text) ?: return null
        return words.getOrNull(maxOf(0, words.size - 1 - rest.split(' ').count { it.isNotBlank() }))?.second
    }

    /** « J'arrive » est écrit là où le nom finit, à [second] : c'est ce qui lui ressemble le plus en français. */
    fun arriving(second: Float): Boolean = words.any { (word, at) -> at in second - 1f..second + 0.1f && "arriv" in normalize(word) }

    companion object {
        val EMPTY = Script("")

        /** [pieces] : des bouts de mots. Une espace, ou « ▁ », commence un nouveau mot. */
        fun of(text: String, pieces: Array<String>, times: FloatArray): Script {
            val words = mutableListOf<Pair<StringBuilder, Float>>()
            for ((i, piece) in pieces.withIndex()) {
                val start = piece.startsWith(' ') || piece.startsWith('▁')
                if (start || words.isEmpty()) words += StringBuilder(if (start) piece.drop(1) else piece) to times[i] else words.last().first.append(piece)
            }
            return Script(text, words.map { (word, at) -> word.toString() to at })
        }
    }
}

/** Écrit ce qu'il entend, par tranches de plus d'une seconde : la fin d'une phrase n'est lue qu'une fois la tranche pleine, ou la phrase fermée. */
interface Scribe {
    fun open()
    /** Renvoie combien de tranches viennent d'être lues. */
    fun hear(samples: FloatArray): Int
    /** Ce qui est écrit pour l'instant. */
    val script: Script
    /** Lit ce qui reste, ferme la phrase, et renvoie tout ce qui a été dit. */
    fun close(): Script
    /** Oublie la phrase. */
    fun drop()
}

/**
 * Une phrase finie. [text] : ce qui a été écrit, avec le nom devant s'il n'a été reconnu qu'à l'oreille.
 * [order] : là où l'ordre commence alors dans [audio] ; 0 sinon. [sure] : faux si le son ressemble seulement au nom, sans qu'il soit dans [text].
 */
class Phrase(val text: String, val audio: FloatArray, val order: Int = 0, val sure: Boolean = true) {
    /** « Jarvis » tout seul, et rien que le silence après lui. */
    val alone: Boolean get() = order > 0 && text == NAME && audio.size - order < ONLY_SILENCE

    /** Le son à faire écouter ailleurs : l'ordre seul, si son début est connu. */
    fun sound(): FloatArray = if (order > 0 && sure) tail() else audio

    /** Ce qu'une autre oreille a écrit de l'ordre seul. Vide si ça ne prouve rien : quand le nom n'est pas sûr, ou que rien n'était écrit après lui, il faut un ordre clair. */
    fun named(heard: String): String = when {
        order == 0 || heard.isEmpty() -> heard
        sure && text != NAME || WakeWord.firm(heard) -> "$NAME, $heard"
        else -> ""
    }

    /**
     * Relit la phrase autrement, de la façon la plus utile (la première, 0) à la moins utile (2). [read] lit un son, précédé de quelques dixièmes de seconde de silence :
     * le moteur avance par tranches de 1,3 s, et un mot coupé en deux la première fois tombe alors au milieu d'une tranche.
     */
    fun again(times: Int, read: (FloatArray, Float) -> Script): String = when {
        order == 0 -> read(audio, floatArrayOf(0.8f, 0.32f, 0.5f)[times]).text
        times == 1 -> named(read(tail(), 0.32f).text)
        else -> (if (times == 0) 0.16f else 0.5f).let { shift -> named(cut(read(audio, shift), order, shift)) }
    }

    /** Un peu avant la fin du nom : le premier mot de l'ordre s'y accroche souvent. */
    private fun tail() = audio.copyOfRange(maxOf(0, order - 3_200), audio.size)

    companion object {
        const val NAME = "Jarvis"
        /** Les façons de relire une phrase : voir [again]. */
        const val READINGS = 3
        /** 1,4 s : le silence qui termine une phrase, et un reste du nom. */
        private const val ONLY_SILENCE = 22_400
        /** L'instant où finit le nom n'est connu qu'à deux dixièmes près : autant d'endroits où couper, du plus probable au moins probable. */
        private val CUTS = listOf(-0.1f, -0.25f, 0.05f)

        /** Ce qui est écrit après le nom, qui finit à [order] échantillons. [shift] : le silence lu avant le son. */
        fun cut(script: Script, order: Int, shift: Float = 0f): String =
            CUTS.map { script.after(order / 16_000f + shift + it) }.distinct().maxBy { if (it.isEmpty()) 0.0 else Hearing.clarity(it, called = true) }
    }
}

/**
 * Découpe le son en phrases, et décide quand chacune est finie.
 * Dès que la voix s'arrête, la fin d'une phrase dite à Jarvis est lue tout de suite, sans attendre : si l'ordre est complet, il part aussitôt.
 * Si d'autres voix continuent autour, seule celle qui a dit « Jarvis » compte.
 * Quand son nom n'est pas écrit, il est cherché dans le son lui-même ; s'il y est, seul ce qui est écrit après lui compte.
 */
class Phrases(
    private val scribe: Scribe,
    /** Quelqu'un parle-t-il ? Ne dit non qu'après [SILENCE_MS] de silence. */
    private val voice: (FloatArray) -> Boolean,
    private val onPartial: (String) -> Unit,
    private val onPhrase: (Phrase) -> Unit,
    /** Le silence qui termine cette phrase, en millisecondes. */
    private val pauseAfter: (String) -> Int = Pause::after,
    /** Cette phrase, comprise en partie, est-elle pour Jarvis ? Les autres ne méritent pas de calculs en plus. */
    private val mine: (String) -> Boolean = { false },
    /** Cherche « Jarvis » dans un son. */
    private val name: (FloatArray) -> NameEar.Heard? = { null },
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

    /** Le moteur vient de lire une tranche. */
    private var fresh = false

    /** Ce qui ressemble le plus au nom dans le son, et jusqu'où il y a été cherché. */
    private var found: NameEar.Heard? = null
    private var searched = 0

    /** Celui qui a dit « Jarvis », et s'il a déjà été repéré dans cette phrase. */
    private val caller = Caller()
    private var placed = 0
    /** D'autres voix que la sienne s'entendent en ce moment. */
    private var around = false
    /** Tranches écoutées depuis la fin de sa dernière phrase. */
    private var since = 0

    /** Échantillons de silence depuis la fin de la voix, et le silence à atteindre pour que la phrase soit finie. */
    private var quiet = 0
    private var pause = Pause.NORMAL_MS

    /** La phrase entière, lue dès la fin de la voix. Null si le moteur l'écoute encore. */
    private var whole: Script? = null
    /** Sa fin a déjà été cherchée pendant ce silence. */
    private var peeked = false

    /** Les tranches lues depuis le début de la phrase, et le temps que ce téléphone met pour chacune. */
    private var slices = 0
    private var sliceMs = 100.0

    /** [gain] : par combien ce son a été amplifié. */
    fun accept(samples: FloatArray, gain: Float = 1f) {
        caller.hear(samples, gain)
        val voiced = voice(samples)
        val starts = !busy
        if (starts) {
            // Il l'a appelé, puis donne son ordre dans une autre phrase : c'est toujours sa voix qui compte. Sinon, n'importe qui peut parler.
            if (caller.known && ++since > KNOWN && !mine("")) caller.forget()
            before.addLast(samples)
            if (before.size > PRE_ROLL) before.removeFirst()
            if (!voiced || caller.silent) return
            start()
        } else { heard += samples; length += samples.size }
        // Le détecteur entend encore une voix, mais laquelle ? Il faut un peu plus de temps pour être sûr que lui a fini.
        around = voiced && caller.known
        val still = if (around) maxOf(0, caller.quietFor(talking(), if (quiet > 0) Caller.BACK else Caller.DROP) * SLICE - AROUND) else 0
        val speaking = voiced && still == 0
        // La voix reprend : la phrase n'était pas finie, et le moteur la réécoute depuis le début.
        if (!starts) if (whole == null) hear(samples) else if (speaking) listen()
        if (speaking) { quiet = 0; peeked = false } else quiet = if (around) still else quiet + samples.size
        if (fresh) { fresh = false; if (whole == null) { search(scribe.script); understand(said(scribe.script)) } }
        if (quiet > 0 && !peeked) { peeked = true; peek() }
        if (quiet > 0 && over() || length - placed > MAX_PHRASE) finish()
    }

    private fun start() {
        // On rejoue la dernière demi-seconde pour ne pas couper le début de « Jarvis ».
        heard += before
        before.clear()
        busy = true; length = heard.sumOf { it.size }; pause = Pause.NORMAL_MS; partial = ""
        found = null; searched = 0; placed = 0
        listen()
    }

    /** Depuis combien de tranches il parle : depuis la fin de son nom, ou, s'il l'a déjà appelé, depuis le début de la phrase. */
    private fun talking() = if (placed > 0) (length - placed) / SLICE + TOUCH else maxOf(0, heard.size - PRE_ROLL)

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

    /** Le son de la phrase, à partir de [from] échantillons. */
    private fun sound(from: Int = 0): FloatArray {
        val out = FloatArray(length - from)
        var at = -from
        for (part in heard) { if (at + part.size > 0) part.copyInto(out, maxOf(0, at), maxOf(0, -at)); at += part.size }
        return out
    }

    /** À quel point c'est le nom. S'il est écrit « j'arrive » à cet endroit, il faut en être encore plus sûr. */
    private fun worth(heard: NameEar.Heard, script: Script): Float = heard.score - if (script.arriving(heard.end.toFloat() / SAMPLES)) DOUBT else 0f

    /** Là où l'ordre commence dans le son, juste après le nom, si c'est sûrement lui. 0 sinon, ou s'il est écrit. */
    private fun order(script: Script): Int = found?.takeIf { worth(it, script) >= NameEar.SURE }?.end ?: 0

    /** Ce qui est écrit, avec le nom devant s'il a été reconnu à l'oreille. */
    private fun said(script: Script): String {
        val order = order(script)
        if (order == 0) return script.text
        val rest = Phrase.cut(script, order)
        return if (rest.isEmpty()) Phrase.NAME else "${Phrase.NAME}, $rest"
    }

    /** Cherche le nom dans ce qui n'a pas encore été écouté pour ça, s'il n'est pas écrit. */
    private fun search(script: Script) {
        if (length == searched || order(script) > 0 || WakeWord.find(script.text) != null) return
        val from = maxOf(0, searched - NAME_LENGTH)
        searched = length
        val heard = name(sound(from))?.let { NameEar.Heard(it.score, maxOf(1, from + it.end)) } ?: return
        if (heard.score < NameEar.POSSIBLE || found?.let { worth(heard, script) <= worth(it, script) } == true) return
        found = heard
        place(heard.end)
    }

    /** Le nom finit là, dans le son de la phrase. */
    private fun place(end: Int) { placed = maxOf(1, end); caller.called((length - end) / SLICE) }

    private fun hear(samples: FloatArray) {
        val start = nanos()
        val read = scribe.hear(samples)
        if (read == 0) return
        slices += read
        fresh = true
        sliceMs = sliceMs * 0.7 + (nanos() - start) / 1e6 / read * 0.3
    }

    private fun understand(text: String) {
        if (placed == 0) scribe.script.called()?.let { place(((it + SPOKEN) * SAMPLES).toInt()) }
        if (text == partial || text.isEmpty()) return
        partial = text
        pause = pauseAfter(text)
        onPartial(text)
    }

    /** Lit la phrase jusqu'au bout pendant le silence, si ce téléphone en a le temps. S'il reste sûrement quelque chose à dire, le moteur se remet aussitôt à écouter. */
    private fun peek() {
        search(scribe.script)
        understand(said(scribe.script))
        if (!mine(partial) || TAIL * sliceMs > Pause.NORMAL_MS - SILENCE_MS || slices * sliceMs > REPLAY_MS) return
        val end = scribe.close()
        understand(said(end))
        if (pause <= Pause.NORMAL_MS && said(end) == partial) whole = end else listen()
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
        val script = whole ?: scribe.close()
        search(script)
        val phrase = if (around && quiet > 0) alone(script) else phrase(script, sound())
        busy = false; whole = null; partial = ""; since = 0
        heard.clear()
        if (phrase.text.isNotEmpty() || phrase.order > 0) onPhrase(phrase)
    }

    /** D'autres parlent encore : ce qu'ils disent après lui ne compte pas. Où a-t-il fini, au juste ? Là où l'ordre est clair ; sinon, à l'endroit le plus probable. */
    private fun alone(script: Script): Phrase {
        val end = length - caller.hushedFor(talking()) * SLICE
        val ends = listOf(end, length - caller.quietFor(talking(), Caller.BACK) * SLICE).map { it + LAST_WORD } + length
        val audio = sound().copyOf(minOf(length, end + 2 * LAST_WORD))
        val heard = ends.map { phrase(script.before(it.toFloat() / SAMPLES), audio) }
        // Il s'est tu juste après son nom : les mots suivants sont aux autres, sauf s'ils font un ordre clair.
        val only = placed > 0 && end - placed < ONLY_NAME && (order(script) > 0 || WakeWord.find(script.text) != null)
        return (if (only) listOf(Phrase(Phrase.NAME, audio, order(script))) + heard else heard)
            .maxBy { maxOf(1.0, Hearing.clarity(it.text, called = true)) - if (Pause.after(it.text) == Pause.LONG_MS) 0.5 else 0.0 }
    }

    /** Un son qui ressemble seulement au nom le devient si un ordre clair le suit. */
    private fun phrase(script: Script, audio: FloatArray): Phrase {
        order(script).let { if (it > 0) return Phrase(said(script), audio, it) }
        val doubt = found?.takeIf { WakeWord.find(script.text) == null } ?: return Phrase(script.text, audio)
        val rest = Phrase.cut(script, doubt.end)
        val clear = rest.isNotEmpty() && WakeWord.firm(rest)
        return Phrase(if (clear) "${Phrase.NAME}, $rest" else script.text, audio, doubt.end, sure = clear)
    }

    companion object {
        /** Silence après lequel la voix est jugée arrêtée ; la phrase, elle, attend [Pause]. */
        const val SILENCE_MS = 300
        private const val SAMPLES = 16_000
        /** Un nom coupé par la fin d'une recherche doit tenir en entier dans la suivante. */
        private const val NAME_LENGTH = SAMPLES * 11 / 10
        /** Mesuré sur 896 « j'arrive » : un sur trente passait pour lui, il en reste un sur cent. */
        private const val DOUBT = 3f
        /** Un mot écrit a commencé à peu près à l'instant noté ; le nom, lui, finit un peu après. */
        private const val SPOKEN = 0.35f
        /** Les derniers mots s'écrivent un peu après avoir été dits. */
        private const val LAST_WORD = SAMPLES * 3 / 20
        /** L'ordre le plus court, « stop », dure plus longtemps que ça. */
        private const val ONLY_NAME = SAMPLES * 3 / 10
        private const val SLICE = 512
        /** Un nom dit seul : la voix s'arrête avec lui. */
        private const val TOUCH = 10
        /** Le silence compté d'office par [SILENCE_MS], et un quart de seconde de plus. */
        private const val AROUND = SAMPLES * 11 / 20
        /** Une seconde : le temps que Jarvis se mette à attendre l'ordre. */
        private const val KNOWN = 31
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
