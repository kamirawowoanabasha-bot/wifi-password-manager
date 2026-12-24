package com.jarvis.perso.core

/** Repère « Jarvis » dans une phrase transcrite, même écrit « Jarvi », « Jarre vit » ou « Harvy ». */
object WakeWord {
    private val TARGETS = listOf("jarvi", "djarvi", "arvi")

    private val CALLS = setOf("dis", "dit", "hey", "he", "ok", "eh")

    /** Mots courants proches de « Jarvis » à l'oreille, qui ne doivent pas réveiller l'assistant. */
    private val FALSE_FRIENDS = setOf(
        "arrive", "arrives", "arriver", "arrivee", "avis", "j avis", "j avise", "servi", "suivi", "ravi", "ravie",
        "je vis", "je vie", "j ai vu", "jamais", "jardin", "java", "gravi", "l avis", "a vie", "survie", "charlie", "charli", "jarry",
    )

    /** Ce que la transcription écrit parfois pour « Jarvis ». Accepté seulement en tête de phrase et suivi d'un ordre clair. */
    private val SOUND_ALIKES = setOf("j invite", "je revis", "je revise", "j ai revu", "je m invite")

    /** Renvoie null si le nom est absent, sinon la suite de la phrase (vide si rien ne suit). */
    fun find(text: String): String? {
        val utterance = Utterance(text)
        val words = utterance.norm.split(' ').filter { it.isNotEmpty() }
        var offset = 0
        val starts = words.map { w -> offset.also { offset += w.length + 1 } }
        for (i in words.indices) {
            for (length in 1..minOf(if (i == 0) 3 else 2, words.size - i)) {
                val candidate = words.subList(i, i + length).joinToString(" ")
                val end = starts[i + length - 1] + words[i + length - 1].length
                val rest = if (end >= utterance.norm.length) "" else utterance.originalOf(end + 1 until utterance.norm.length)
                val called = i > 0 && words[i - 1] in CALLS && length == 1
                // « Jarly, ouvre YouTube » : une lettre fausse ne gêne pas si un ordre suit aussitôt.
                val order = i == 0 && (length == 1 && almost(candidate) && CommandParser.looksLikeOrder(rest) || candidate in SOUND_ALIKES && CommandParser.isOrder(rest))
                if (order || length <= 2 && matches(candidate, i, called)) return rest
            }
        }
        return null
    }

    /** Le début ressemble un peu à « Jarvis » : assez pour réécouter la phrase avec plus d'attention. */
    fun maybe(text: String): Boolean {
        val words = normalize(text).split(' ').filter { it.isNotEmpty() }.take(3)
        return words.indices.any { i ->
            (1..3).any { length ->
                val word = words.subList(i, minOf(words.size, i + length)).joinToString("")
                val sound = word.replace(regex("^(?:ch|g|dj|h|c)"), "j").take(6)
                sound.startsWith("jar") || sound.length >= 4 && levenshtein(sound, "jarvi") <= (if (sound.startsWith("j") && 'v' in sound) 3 else 2)
            }
        }
    }

    private fun sound(candidate: String) = candidate.replace(" ", "")
        .replace(regex("^[hz]"), "j").replace(regex("^g(?=[aeiy])"), "j").replace(regex("^ch"), "j")
        .replace("y", "i").replace("rr", "r").replace("ff", "f")
        .replace(regex("(?<=[iv])(e|s|t|x|es|ce|sse|ts)$"), "")
        .replace("rev", "rv").replace("rov", "rv")

    private fun almost(candidate: String): Boolean {
        val sound = sound(candidate)
        return candidate !in FALSE_FRIENDS && sound.startsWith("ja") && (sound.startsWith("jarvi") || levenshtein(sound, "jarvi") <= 1)
    }

    private fun matches(candidate: String, position: Int, called: Boolean): Boolean {
        if (candidate in FALSE_FRIENDS) return false
        if (candidate.split(' ').any { it == "arrive" || it == "arrives" || it == "arriver" }) return false
        val sound = sound(candidate)
        if (sound == "jarvi" || sound == "djarvi") return true
        // « Dis Jardie » : après une interpellation, on tolère aussi une consonne mal entendue.
        if (called && sound.startsWith("jar") && levenshtein(sound, "jarvi") <= 1) return true
        if (sound.length < 4 || 'v' !in sound) return false
        if (sound == "arvi" || sound == "jarv") return position <= 1
        // Une seule lettre d'écart, uniquement en début de phrase, là où l'on appelle quelqu'un.
        return position <= 1 && sound.startsWith("j") && 'r' in sound && TARGETS.any { levenshtein(sound, it) <= 1 }
    }
}
