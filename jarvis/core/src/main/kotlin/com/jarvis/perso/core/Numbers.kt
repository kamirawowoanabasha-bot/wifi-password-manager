package com.jarvis.perso.core

/** Remplace les nombres écrits en lettres par des chiffres : « sept heures trente » devient « 7 heures 30 ». */
object Numbers {
    private val UNITS = mapOf(
        "zero" to 0, "un" to 1, "une" to 1, "deux" to 2, "trois" to 3, "quatre" to 4, "cinq" to 5, "six" to 6,
        "sept" to 7, "huit" to 8, "neuf" to 9, "dix" to 10, "onze" to 11, "douze" to 12, "treize" to 13,
        "quatorze" to 14, "quinze" to 15, "seize" to 16,
    )
    private val TENS = mapOf(
        "vingt" to 20, "vingts" to 20, "trente" to 30, "quarante" to 40, "cinquante" to 50, "soixante" to 60,
        "septante" to 70, "huitante" to 80, "octante" to 80, "nonante" to 90,
    )

    fun toDigits(norm: String): String {
        val words = norm.split(' ').filter { it.isNotEmpty() }
        val out = mutableListOf<String>()
        var i = 0
        while (i < words.size) {
            val (value, used) = parse(words, i)
            if (used == 0) out += words[i++] else { out += value.toString(); i += used }
        }
        return out.joinToString(" ")
    }

    private fun parse(words: List<String>, start: Int): Pair<Int, Int> {
        var i = start
        var total = 0
        if (words.getOrNull(i) == "cent" || words.getOrNull(i) == "cents") { total = 100; i++ }
        else if (words.getOrNull(i + 1) in setOf("cent", "cents") && (UNITS[words[i]] ?: 0) in 2..9) {
            total = UNITS.getValue(words[i]) * 100; i += 2
        }
        val word = words.getOrNull(i)
        if (word == "quatre" && words.getOrNull(i + 1) in setOf("vingt", "vingts")) {
            i += 2
            val rest = small(words, i)
            return (total + 80 + (rest?.first ?: 0)) to (i + (rest?.second ?: 0) - start)
        }
        val tens = TENS[word]
        if (tens != null) {
            i++
            if (words.getOrNull(i) == "et" && words.getOrNull(i + 1) in setOf("un", "une", "onze")) i++
            val rest = small(words, i)?.takeIf { it.first < 10 || tens == 60 }
            return (total + tens + (rest?.first ?: 0)) to (i + (rest?.second ?: 0) - start)
        }
        val rest = small(words, i)
        if (rest != null) return (total + rest.first) to (i + rest.second - start)
        return total to (i - start)
    }

    /** De 0 à 19. */
    private fun small(words: List<String>, i: Int): Pair<Int, Int>? {
        val value = UNITS[words.getOrNull(i) ?: return null] ?: return null
        val next = UNITS[words.getOrNull(i + 1) ?: ""]
        return if (value == 10 && next != null && next in 7..9) (10 + next) to 2 else value to 1
    }
}
