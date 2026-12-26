package com.jarvis.perso.core

import java.text.Normalizer

/** Prépare chaque expression une seule fois : sur Android c'est lent, et la phrase est relue à chaque mot entendu. */
internal fun regex(pattern: String): Regex = prepared.getOrPut(pattern) { Regex(pattern) }
private val prepared = java.util.concurrent.ConcurrentHashMap<String, Regex>()

private val COMBINING = Regex("\\p{M}+")
private val NOT_WORD = Regex("[^a-z0-9]+")

/** Minuscules, sans accents ni ponctuation : « J’arrive à 7h ! » devient « j arrive a 7h ». */
fun normalize(text: String): String =
    Normalizer.normalize(text.lowercase().replace("œ", "oe").replace("æ", "ae"), Normalizer.Form.NFD)
        .replace(COMBINING, "")
        .replace(NOT_WORD, " ")
        .trim()

fun levenshtein(a: String, b: String): Int {
    if (a == b) return 0
    var previous = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val current = IntArray(b.length + 1)
        current[0] = i
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
        }
        previous = current
    }
    return previous[b.length]
}

/** Écriture phonétique grossière du français, pour comparer des mots mal transcrits. */
fun phonetic(text: String): String =
    normalize(text)
        .replace(" ", "")
        .replace("eau", "o").replace("au", "o").replace("ph", "f")
        .replace("qu", "k").replace("ck", "k").replace("chr", "kr").replace("ch", "S")
        .replace(regex("c(?=[eiy])"), "s").replace("c", "k")
        .replace(regex("g(?=[eiy])"), "j")
        .replace("ai", "e").replace("ei", "e").replace("y", "i")
        .replace("h", "")
        .replace(regex("(.)\\1+"), "$1")
        .replace(regex("(?<=.{2})[estdxz]+$"), "")

/** Ressemblance entre 0 et 1, à l'écrit comme à l'oreille. */
fun similarity(a: String, b: String): Double {
    fun ratio(x: String, y: String): Double {
        val longest = maxOf(x.length, y.length)
        return if (longest == 0) 0.0 else 1.0 - levenshtein(x, y).toDouble() / longest
    }
    val x = normalize(a).replace(" ", "")
    val y = normalize(b).replace(" ", "")
    if (x.isEmpty() || y.isEmpty()) return 0.0
    return maxOf(ratio(x, y), ratio(phonetic(a), phonetic(b)) - 0.02)
}

/** Garde le lien entre le texte normalisé et le texte d'origine, pour recopier un message tel quel. */
class Utterance(original: String) {
    private data class Word(val start: Int, val end: Int, val from: Int, val to: Int)

    val original: String = original.trim()
    val norm: String
    private val words: List<Word>

    init {
        val builder = StringBuilder()
        val list = mutableListOf<Word>()
        for (raw in regex("[\\p{L}\\p{M}\\p{N}]+['’]?|[^\\s\\p{L}\\p{M}\\p{N}]+").findAll(this.original)) {
            val n = normalize(raw.value)
            if (n.isEmpty()) continue
            if (builder.isNotEmpty()) builder.append(' ')
            val start = builder.length
            builder.append(n)
            list += Word(start, builder.length, raw.range.first, raw.range.last + 1)
        }
        norm = builder.toString()
        words = list
    }

    /** Texte d'origine correspondant à un intervalle du texte normalisé. */
    fun originalOf(range: IntRange): String {
        val inside = words.filter { it.start <= range.last && it.end > range.first }
        if (inside.isEmpty()) return ""
        return original.substring(inside.first().from, inside.last().to).trim()
    }
}
