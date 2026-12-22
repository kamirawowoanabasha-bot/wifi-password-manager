package com.jarvis.perso.core

/** Repère « Jarvis » dans une phrase transcrite, même écrit « Jarvi », « Jarre vit » ou « Harvy ». */
object WakeWord {
    private val TARGETS = listOf("jarvi", "djarvi", "arvi")

    private val CALLS = setOf("dis", "dit", "hey", "he", "ok", "eh")

    /** Mots courants proches de « Jarvis » à l'oreille, qui ne doivent pas réveiller l'assistant. */
    private val FALSE_FRIENDS = setOf(
        "arrive", "arrives", "arriver", "arrivee", "avis", "j avis", "j avise", "servi", "suivi", "ravi", "ravie",
        "je vis", "je vie", "j ai vu", "jamais", "jardin", "java", "gravi", "l avis", "a vie", "survie",
    )

    /** Renvoie null si le nom est absent, sinon la suite de la phrase (vide si rien ne suit). */
    fun find(text: String): String? {
        val utterance = Utterance(text)
        val words = utterance.norm.split(' ').filter { it.isNotEmpty() }
        var offset = 0
        val starts = words.map { w -> offset.also { offset += w.length + 1 } }
        for (i in words.indices) {
            for (length in 1..minOf(2, words.size - i)) {
                val candidate = words.subList(i, i + length).joinToString(" ")
                val called = i > 0 && words[i - 1] in CALLS && length == 1
                if (!matches(candidate, i, called)) continue
                val end = starts[i + length - 1] + words[i + length - 1].length
                return if (end >= utterance.norm.length) "" else utterance.originalOf(end + 1 until utterance.norm.length)
            }
        }
        return null
    }

    private fun matches(candidate: String, position: Int, called: Boolean): Boolean {
        if (candidate in FALSE_FRIENDS) return false
        if (candidate.split(' ').any { it == "arrive" || it == "arrives" || it == "arriver" }) return false
        val sound = candidate.replace(" ", "")
            .replace(Regex("^h"), "j").replace(Regex("^g(?=[aeiy])"), "j").replace(Regex("^ch"), "j")
            .replace("y", "i").replace("rr", "r").replace("ff", "f")
            .replace(Regex("(?<=[iv])(e|s|t|x|es|ce|sse|ts)$"), "")
            .replace("rev", "rv").replace("rov", "rv")
        if (sound == "jarvi" || sound == "djarvi") return true
        // « Dis Jardie » : après une interpellation, on tolère aussi une consonne mal entendue.
        if (called && sound.startsWith("jar") && levenshtein(sound, "jarvi") <= 1) return true
        if (sound.length < 4 || 'v' !in sound) return false
        if (sound == "arvi" || sound == "jarv") return position <= 1
        // Une seule lettre d'écart, uniquement en début de phrase, là où l'on appelle quelqu'un.
        return position <= 1 && sound.startsWith("j") && 'r' in sound && TARGETS.any { levenshtein(sound, it) <= 1 }
    }
}
