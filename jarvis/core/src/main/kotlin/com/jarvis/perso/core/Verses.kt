package com.jarvis.perso.core

/** Une phrase de chanson, redite de mémoire, parmi les lignes affichées. */
object Verses {
    /** [at] : la ligne où elle commence. [score] : de 0 à 1, à quel point c'est elle. */
    class Found(val at: Int, val score: Double)

    /** C'est elle : inutile de chercher plus loin. */
    const val SURE = 0.8
    /** C'est sans doute elle, s'il n'y a pas mieux. */
    const val POSSIBLE = 0.64

    /** La ligne de [lines] où se trouve [wanted], dite en entier, en partie, ou à cheval sur la suivante. À égalité, la première. Null si rien n'y ressemble. */
    fun find(wanted: String, lines: List<String>): Found? {
        val said = normalize(wanted)
        val count = said.count { it == ' ' } + 1
        if (said.length < 3) return null
        val shown = lines.map { normalize(it).split(' ').filter(String::isNotEmpty) }
        var best: Found? = null
        for ((i, first) in shown.withIndex()) {
            if (first.isEmpty()) continue
            // Une phrase longue tient parfois sur deux ou trois lignes.
            val words = first.toMutableList()
            for (next in shown.drop(i + 1).take(2)) if (words.size < count + first.size) words += next
            var score = similarity(said, first.joinToString(" "))
            for (size in maxOf(1, count - 1)..count + 1) for (from in first.indices) if (from + size <= words.size)
                score = maxOf(score, similarity(said, words.subList(from, from + size).joinToString(" ")) - 0.02 - if (from + size > first.size) 0.01 else 0.0)
            // Un seul mot, même proche, se retrouve partout.
            if (score >= (if (count == 1) 0.9 else POSSIBLE) && score > (best?.score ?: 0.0) + 0.001) best = Found(i, score)
        }
        return best
    }
}
