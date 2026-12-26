package com.jarvis.perso.core

/** Repère « Jarvis » dans une phrase transcrite, même écrit « Jarvi », « Gerbis », « Jarre vit » ou « Harvy ». */
object WakeWord {
    private val TARGETS = listOf("jarvi", "djarvi", "arvi")

    private val CALLS = setOf("dis", "dit", "hey", "he", "ok", "eh")

    /** « Hey Jarvis » est souvent écrit « Et Jarvis », « Ai-Jarvis » ou d'un seul bloc : « Aijarvis », « Dijarvis ». */
    private val HEARD_CALLS = CALLS + setOf("et", "ai", "ay", "ais", "des")
    private const val STUCK = "^(?:di[ts]?|ai|ay|ei|he?y?|e)(?=[gj][ae]r)"

    /** Mots courants proches de « Jarvis » à l'oreille, qui ne doivent pas réveiller l'assistant. */
    private val FALSE_FRIENDS = setOf(
        "arrive", "arrives", "arriver", "arrivee", "avis", "j avis", "j avise", "servi", "suivi", "ravi", "ravie",
        "je vis", "je vie", "j ai vu", "jamais", "jardin", "java", "gravi", "l avis", "a vie", "survie", "charlie", "charli",
        "jerry", "gerry", "geri", "gervais", "gervaise", "gerai", "gerais", "gerait", "gerie", "jardins", "jardinier", "jardiniere",
    )

    /**
     * Ce que la petite oreille écrit parfois pour « Jarvis ». Accepté seulement en tête de phrase et suivi d'un ordre clair :
     * personne ne dit « j'ai envie ouvre YouTube ».
     */
    private val SOUND_ALIKES = setOf(
        "j invite", "je revis", "j avis", "leur vie", "j ai revu", "je m invite", "service", "j ai envie", "j envie", "j avais", "j invis", "je vis", "j ai vis", "j ai revi",
        "j ai revis", "j en revis", "j en ravi", "j avi", "j invi", "l arvie", "l art vie", "l invite", "je ris", "servi", "jarry", "jarre", "jardin", "la revie",
    )

    /** Mêmes conditions. */
    private const val NEARLY =
        "(?:d?j[ae]|ge)r+[a-z]?i[a-z]*|jar[a-z]{1,4}|j ar(?:r[iy]s?|[bdglv][a-z]*)|" + // Jariste, Jardisme, Jarus, Jarde, J'arry, J'arbie
            "[cdstz]ar+[vb]+[iy][a-z]{0,2}|ver[bdv][iy][a-z]{0,3}|harriv[a-z]*|jord(?:is|vis?)|" + // Darvi, Zarbie, Vervice, Harrive, Jordis
            "l ?ar(?:t )?[bdv][iy](?!tr)[a-z]*" // Lardi, L'arbie, L'art vite

    /** Ce que la petite oreille écrit quand cet utilisateur-là dit « Jarvis » : voir [NameLearner]. Mêmes conditions. */
    @Volatile var learned: Set<String> = emptySet()
        set(value) { field = value.map(::normalize).toSet() }

    /** Dits juste avant un ordre donné à quelqu'un d'autre : ils ne deviennent jamais son nom. */
    private val PLAIN = setOf("maman", "papa", "tiens", "attends", "attend", "arrete", "allez", "donc", "ensuite", "enfin", "voila", "merci", "pardon", "cherie", "cheri", "mon coeur", "quelqu un", "quelqu un peut")

    /** « J'avais allumé la lumière » n'est pas un ordre. */
    private const val PARTICIPLE = "^(?:[\\p{L}-]*(?:é|ée|és|ées|ert|erte|int|inte|mis|mise|pris|prise|uit|uite|crit|crite)|fait|faite|lu|vu|dit|descendu|répondu)$"

    /** « Jarvis, stop » s'entend « Gerbistop » ou « J'avistop ». */
    private const val STOPPED = "^((?:[dj]|g(?=e))['’ ]?[ae]r?[vb]i)(?:s?|e) ?s?top$"

    /** Renvoie null si le nom est absent, sinon la suite de la phrase (vide si rien ne suit). */
    fun find(text: String): String? {
        if (regex(STOPPED).containsMatchIn(text.trim().trimEnd('.', '!', ' ').lowercase())) return "stop"
        val utterance = Utterance(text)
        val words = utterance.norm.split(' ').filter { it.isNotEmpty() }
        var offset = 0
        val starts = words.map { w -> offset.also { offset += w.length + 1 } }
        fun candidate(i: Int, length: Int) = words.subList(i, i + length).joinToString(" ").let { if (i == 0 && length == 1) it.replace(regex(STUCK), "") else it }
        fun rest(i: Int, length: Int): String {
            val end = starts[i + length - 1] + words[i + length - 1].length
            return if (end >= utterance.norm.length) "" else utterance.originalOf(end + 1 until utterance.norm.length)
        }
        for (i in words.indices) {
            val lengths = 1..minOf(3, words.size - i)
            lengths.firstOrNull { it <= 2 && matches(candidate(i, it), i, called = i > 0 && it == 1 && words[i - 1] in CALLS) }?.let { return rest(i, it) }
            if (i == 0 || i == 1 && words[0] in HEARD_CALLS) lengths.firstOrNull { sounds(candidate(i, it), rest(i, it), first = i == 0) }?.let { return rest(i, it) }
        }
        Phrasebook.call(text)?.let { return it.name }
        if (learned.isEmpty()) return null
        return (1..minOf(3, words.size - 1)).firstOrNull { val name = words.take(it).joinToString(" "); name in learned && ordered(name, rest(0, it)) }?.let { rest(0, it) }
    }

    /** Un nom approximatif suffit s'il est tout ce qui est dit (« Gerdis ! »), ou si un ordre suit aussitôt (« Jarly, ouvre YouTube »). */
    private fun sounds(candidate: String, rest: String, first: Boolean): Boolean =
        ' ' !in candidate && almost(candidate) && (rest.isEmpty() || CommandParser.looksLikeOrder(rest) || Phrasebook.find(rest) != null) ||
            first && (candidate in SOUND_ALIKES || regex(NEARLY).matches(candidate) && candidate !in FALSE_FRIENDS) && ordered(candidate, rest)

    private fun ordered(name: String, rest: String) = !(regex("^(?:j (?:ai|avais)|on|tu|il|elle)\\b").containsMatchIn(name) && regex(PARTICIPLE).matches(rest.lowercase().substringBefore(' '))) && firm(rest)

    /** Un ordre sans ambiguïté : « lance la partie sans moi » n'ouvre aucune application. */
    internal fun firm(text: String): Boolean = Phrasebook.find(text) != null || when (val command = CommandParser.plan(text).first().command) {
        // « Regarde-moi faire », « c'est pas ça » et « le troisième son » se disent aussi à quelqu'un d'autre.
        null, is Command.Show, is Command.AskAi, Command.Keep -> false
        is Command.Pick -> CommandParser.startsWithVerb(text)
        is Command.OpenApp -> normalize(command.name).split(' ').size <= 2 || command.name == CommandParser.MUSIC
        else -> true
    }

    /** Le début ressemble un peu à « Jarvis » : assez pour réécouter la phrase avec plus d'attention. */
    fun maybe(text: String): Boolean {
        val words = normalize(text).split(' ').filter { it.isNotEmpty() }.take(3)
        return words.indices.any { i ->
            (1..3).any { length ->
                val word = words.subList(i, minOf(words.size, i + length)).joinToString("")
                val sound = word.replace(regex("^(?:ch|g|dj|h|c)"), "j").take(6)
                word == "service" || word.startsWith("ger") || sound.startsWith("jar") || sound.length >= 4 && levenshtein(sound, "jarvi") <= (if (sound.startsWith("j") && 'v' in sound) 3 else 2)
            }
        }
    }

    /** Un ordre clair suit un à trois mots sans rapport, comme « Aujourd'hui baisse le volume » : c'était peut-être son nom. */
    fun perhaps(text: String): Boolean = split(text) != null

    /** « J'arrive, vidéo suivante » : ce qui précède l'ordre, là où l'on attendait « Jarvis », puis l'ordre. */
    internal fun split(text: String): Pair<String, String>? {
        val words = regex("[\\p{L}\\p{M}\\p{N}]+").findAll(text).toList()
        if (words.size !in 2..LONG || CommandParser.isOrder(text)) return null // « Tu peux baisser le son ? » n'appelle personne.
        return (1..minOf(3, words.size - 1)).map { text.substring(words[0].range.first, words[it - 1].range.last + 1) to text.substring(words[it].range.first) }
            .firstOrNull { (name, order) -> ordered(normalize(name), order) && name.count(Char::isLetter) >= 4 && normalize(name) !in PLAIN }
    }

    private const val LONG = 16

    private fun sound(candidate: String) = candidate.replace(" ", "")
        .replace(regex("^[hz]"), "j").replace(regex("^g(?=[aeiy])"), "j").replace(regex("^ch"), "j")
        .replace("y", "i").replace("rr", "r").replace("ff", "f")
        .replace(regex("(?<=[iv])(e|s|t|x|es|ce|sse|ts)$"), "")
        .replace("rev", "rv").replace("rov", "rv")

    /** Pour la petite oreille, « jar » et « ger », « v » et « b » se ressemblent : « Gerbis », « Jervice », « Jabis »… Aucun n'est un mot français. */
    private fun blur(candidate: String) = sound(candidate.replace("b", "v")).let { if (regex("^[gj]er").containsMatchIn(candidate)) "ja" + it.drop(2) else it }

    /** Presque « Jarvis ». « Harry », « Charly » ou « garni » sont de vrais mots : sans « j », le « v » doit s'entendre. */
    private fun almost(candidate: String): Boolean = candidate !in FALSE_FRIENDS &&
        (regex("^(?:d?j[ae]|ge|c?ha)r+[vb]+[iy]").containsMatchIn(candidate) || regex("^(?:j|ge)").containsMatchIn(candidate) && levenshtein(blur(candidate), "jarvi") <= 1)

    private fun matches(candidate: String, position: Int, called: Boolean): Boolean {
        if (candidate in FALSE_FRIENDS) return false
        if (candidate.split(' ').any { it == "arrive" || it == "arrives" || it == "arriver" }) return false
        val sound = sound(candidate)
        if (sound == "jarvi" || sound == "djarvi" || position <= 1 && regex("^[gj] ?[ae]r").containsMatchIn(candidate) && blur(candidate) == "jarvi") return true
        // « Dis Jardie » : après une interpellation, on tolère aussi une consonne mal entendue.
        if (called && sound.startsWith("jar") && levenshtein(sound, "jarvi") <= 1) return true
        if (sound.length < 4 || 'v' !in sound) return false
        if (sound == "arvi" || sound == "jarv") return position <= 1
        // Une seule lettre d'écart, uniquement en début de phrase, là où l'on appelle quelqu'un.
        return position <= 1 && sound.startsWith("j") && 'r' in sound && TARGETS.any { levenshtein(sound, it) <= 1 }
    }
}
