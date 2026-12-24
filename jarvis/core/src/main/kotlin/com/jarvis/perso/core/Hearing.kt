package com.jarvis.perso.core

/** Choisit entre plusieurs écoutes de la même phrase. */
object Hearing {
    /** Chaque ordre de la phrase est compris. */
    const val CLEAR = 2.0

    /** De combien décaler les relectures, en secondes, de la plus utile à la moins utile (mesuré sur dix voix). */
    private val SHIFTS = listOf(0.8f, 0.32f)

    /**
     * À quel point une phrase veut dire quelque chose pour Jarvis, de 0 à [CLEAR].
     * [called] : on lui parle déjà, son nom n'est plus nécessaire. [ai] : une IA répondra aux questions.
     */
    fun clarity(text: String, called: Boolean = false, ai: Boolean = false): Double {
        val request = WakeWord.find(text) ?: if (called) text else return 0.0
        if (request.isBlank()) return 0.5
        if (ai && CommandParser.looksLikeQuestion(request)) return CLEAR
        val steps = CommandParser.plan(request)
        return 1 + steps.count { it.command != null }.toDouble() / steps.size
    }

    /** Relit une phrase, au plus [tries] fois, tant qu'elle n'est pas claire. [again] la relit avec un décalage. */
    fun clearest(first: String, tries: Int, clarity: (String) -> Double, again: (Float) -> String): String {
        if (WakeWord.find(first)?.isBlank() == true) return first // « Jarvis » tout seul : la demande suit.
        var best = first
        var score = clarity(first)
        for (shift in SHIFTS.take(tries)) {
            if (score >= CLEAR) break
            val other = again(shift)
            val value = clarity(other)
            if (value > score) { best = other; score = value }
        }
        return best
    }
}
