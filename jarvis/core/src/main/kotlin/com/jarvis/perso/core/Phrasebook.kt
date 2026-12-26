package com.jarvis.perso.core

/**
 * Les phrases que l'utilisateur a inventées : chacune lance une de ses routines.
 * Ce ne sont pas des phrases courantes : la petite oreille les écrit rarement telles quelles. « Jarvis, en bien bien » devient « Gervi sent bien ».
 */
object Phrasebook {
    /** [heard] : ce que l'oreille a déjà écrit à la place de [name]. [calls] : la même chose, quand « Jarvis » était lui aussi méconnaissable. */
    class Entry(val name: String, val heard: Set<String> = emptySet(), val calls: Set<String> = emptySet()) {
        internal val norm = normalize(name)
        internal val sound = sound(name)
    }

    @Volatile var entries: List<Entry> = emptyList()

    /** La phrase dite, si c'est l'une des siennes. [text] : ce qui suit « Jarvis ». */
    fun find(text: String): Entry? {
        if (entries.isEmpty() || normalize(text).isEmpty()) return null
        return exact(text) ?: entries.filter { it.name.length > 5 && numbers(it.name) == numbers(text) }.maxByOrNull { similarity(it.name, text) }?.takeIf { similarity(it.name, text) >= ALIKE }
            // Un ordre clair n'est pas une de ses phrases mal entendue.
            ?: closest(text, SURE, margin = 0.2)?.takeIf { !CommandParser.isOrder(text) }
    }

    /** Écrite exactement comme il l'a donnée, ou comme l'oreille l'a déjà écrite. */
    fun exact(text: String): Entry? = normalize(text).let { said -> entries.firstOrNull { it.norm == said } ?: entries.firstOrNull { said in it.heard } }

    /** « Charlie, en bien » : cette phrase entière a déjà voulu dire l'une des siennes. */
    internal fun call(text: String): Entry? = entries.firstOrNull { it.calls.isNotEmpty() && normalize(text) in it.calls }

    /** Une autre de ses phrases commence par celle-ci : elle n'est peut-être pas finie. */
    fun unfinished(text: String): Boolean = normalize(text).let { said -> entries.any { it.norm.startsWith("$said ") } }

    /** Celle qui y ressemble, sans certitude : il faut lui demander. */
    fun near(text: String): Entry? = closest(text, NEAR, margin = 0.1)

    /** Ces deux noms s'entendent pareil : « en bien » et « en bien bien ». */
    fun same(a: String, b: String): Boolean = sound(a).let { it.length >= SHORTEST && it == sound(b) }

    /** Peut-être l'une de ses phrases, ou seulement son début : elle vaut d'être retenue sous cette autre écriture. */
    fun plausible(name: String, text: String): Boolean = maxOf(similarity(name, text), alike(sound(name), sound(text))) >= PLAUSIBLE

    /** [margin] : de combien la deuxième doit être moins ressemblante. */
    private fun closest(text: String, min: Double, margin: Double): Entry? {
        val said = sound(text)
        val ranked = entries.filter { it.sound.length >= SHORTEST && numbers(it.name) == numbers(text) }.map { it to alike(it.sound, said) }.sortedByDescending { it.second }
        val (best, score) = ranked.firstOrNull() ?: return null
        return best.takeIf { score >= min && (ranked.size == 1 || ranked[1].second <= score - margin) }
    }

    /** « Épisode 1 » n'est pas « épisode 2 », même si presque tout se ressemble. */
    private fun numbers(text: String) = regex("\\d+").findAll(text).map { it.value }.toList()

    private fun alike(a: String, b: String): Double = if (a.isEmpty() || b.isEmpty()) 0.0 else 1.0 - levenshtein(a, b).toDouble() / maxOf(a.length, b.length)

    /**
     * Ce qu'on entend d'une phrase, à peu près : les lettres muettes disparaissent, « en », « an » et « sent » se ressemblent,
     * et un mot répété ne compte qu'une fois, car l'oreille n'en écrit souvent qu'un. Le « s » du début est peut-être celui de « Jarvis ».
     */
    internal fun sound(text: String): String {
        val words = normalize(text).replace(regex("\\b(qu|[cdjlmnst]) (?=[aeiouyh])"), "$1").split(' ')
        return words.filterIndexed { i, word -> i == 0 || word != words[i - 1] }.joinToString("") { word ->
            if (word.all(Char::isDigit)) word else word.replace(regex("(?<=[a-z])[stdxzp]+$"), "").replace(regex("(?<=[a-z]{2})e$"), "")
                .replace("eau", "o").replace("au", "o").replace("ph", "f").replace("qu", "k").replace("ch", "S").replace(regex("c(?=[eiy])"), "s").replace(regex("ck|c|q"), "k")
                .replace(regex("gu(?=[eiy])"), "g").replace(regex("g(?=[eiy])"), "j").replace("h", "").replace("y", "i")
                .replace(regex("ien(?![aeioun])"), "i1").replace(regex("(?:ai|ei|i|u)[nm](?![aeiounm])"), "1").replace(regex("[ea][nm](?![aeiounm])"), "@").replace(regex("o[nm](?![aeiounm])"), "0")
                .replace("oi", "wa").replace("ou", "w").replace(regex("ai|ei"), "e").replace(regex("(.)\\1+"), "$1")
        }.removePrefix("s")
    }

    private const val ALIKE = 0.85
    private const val SURE = 0.86
    private const val NEAR = 0.7
    private const val PLAUSIBLE = 0.45
    private const val SHORTEST = 4
}
