package com.jarvis.perso.core

/** Ce que l'on entend pendant que Jarvis parle : sa propre voix dans le haut-parleur, ou quelqu'un qui l'interrompt. */
object Echo {
    sealed interface Cut {
        /** « Stop », « chut »… */
        data object Hush : Cut
        /** Jarvis a été appelé. [rest] : la suite de la phrase. */
        data class Called(val rest: String) : Cut
    }

    private val HUSH = Regex("^(?:(?:non|ok|c est bon|jarvis|oh|eh|he) )*(?:stop|arrete|arretes|arrete toi|tais toi|chut|silence|ca suffit|attends|c est bon|laisse tomber)\\b")

    /** [spoken] : ce que Jarvis est en train de dire. Renvoie null si on n'entend que lui. */
    fun cut(heard: String, spoken: String): Cut? {
        val words = normalize(heard)
        val own = normalize(spoken)
        val rest = WakeWord.find(heard)
        if (rest != null && !saysName(own)) return if (rest.isNotBlank() && HUSH.containsMatchIn(normalize(rest))) Cut.Hush else Cut.Called(rest)
        val hush = HUSH.find(words)?.value ?: return null
        // « Dis stop pour arrêter » : ce mot vient peut-être de lui.
        val word = hush.substringAfterLast(' ').ifEmpty { hush }
        return if (word in own.split(' ')) null else Cut.Hush
    }

    /** Jarvis dit son propre nom, ou un mot que l'oreille confond avec lui. */
    private fun saysName(own: String): Boolean {
        val words = own.split(' ')
        return words.indices.any { i -> (1..2).any { n -> i + n <= words.size && close(words.subList(i, i + n).joinToString("")) } }
    }

    private fun close(word: String) = word.length >= 4 && levenshtein(word.take(6).replace(regex("^(?:g|dj|ch|z|h)"), "j"), "jarvi") <= 2

    /** Pendant quelques secondes après avoir parlé, une phrase qui répète la sienne n'est que son écho. */
    fun repeats(heard: String, spoken: String): Boolean {
        val words = normalize(heard).split(' ').filter { it.length > 2 }
        if (words.isEmpty()) return false
        val own = normalize(spoken).split(' ').toSet()
        return words.count { it in own } >= maxOf(1, (words.size * 0.7).toInt())
    }
}

/** Décide quand une phrase est finie : vite si l'ordre est complet, plus tard si l'on cherche encore ses mots. */
object Pause {
    private val HANGING = setOf(
        "et", "puis", "ensuite", "apres", "a", "au", "aux", "de", "du", "des", "d", "l", "le", "la", "les", "un", "une", "mon", "ma", "mes", "ton", "ta", "tes", "son", "sa", "ses",
        "pour", "que", "qu", "qui", "sur", "dans", "avec", "euh", "heu", "hum", "en", "par", "dis", "dire", "est", "c", "j", "je", "tu", "si", "quand", "ou", "mais", "donc", "alors", "ce", "cette",
    )
    /** Tout est dit, et rien ne peut suivre. */
    const val NOW_MS = 400
    const val SHORT_MS = 550
    const val NORMAL_MS = 850
    const val LONG_MS = 1_500

    fun after(text: String): Int {
        val request = WakeWord.find(text) ?: text
        val words = normalize(request).split(' ').filter { it.isNotEmpty() }
        return when {
            words.isEmpty() -> NORMAL_MS // « Jarvis » tout seul : la demande suit souvent.
            // Une de ses phrases est complète par définition.
            Phrasebook.exact(request) != null -> if (Phrasebook.unfinished(request)) NORMAL_MS else NOW_MS
            // « Son » est aussi le volume : « monte le son » est complet.
            words.last() in HANGING && !(words.last() == "son" && words.getOrNull(words.size - 2) in setOf("le", "du")) -> LONG_MS
            Phrasebook.find(request) != null -> if (Phrasebook.unfinished(request)) NORMAL_MS else NOW_MS
            CommandParser.yesNo(request) != null && words.size <= 3 -> SHORT_MS
            else -> CommandParser.plan(request).let { steps ->
                if (steps.size == 1 && CommandParser.begins(steps[0])) LONG_MS else if (steps.all { it.command != null && complete(it.command) }) SHORT_MS else NORMAL_MS
            }
        }
    }

    /** Un ordre qui se termine par du texte libre peut toujours continuer. */
    private fun complete(command: Command): Boolean = when (command) {
        is Command.SendMessage, is Command.TypeText, is Command.WebSearch, is Command.SearchHere, is Command.SearchBar, Command.Enter, is Command.PlayOn, is Command.Navigate, is Command.Call, is Command.Click,
        is Command.Teach, is Command.Routine, is Command.Remember, is Command.Forget, is Command.Remind, is Command.Look, is Command.OpenApp, is Command.Pick, is Command.Show,
        // « Rentre dans le son… Bottega », « mets les paroles… de Bottega ».
        is Command.OpenPlayer, is Command.Lyrics, is Command.ScrollTo -> false
        is Command.AskAi -> command.question == null
        is Command.Install -> false
        is Command.Later -> CommandParser.plan(command.orders).all { it.command != null && complete(it.command) }
        else -> true
    }
}

/** Prépare un texte pour qu'il soit bien lu à voix haute. */
object Speech {
    private val SYMBOLS = listOf(
        Regex("\\b1er\\b") to "premier", Regex("\\b1ère\\b") to "première", Regex("(\\d) ?°C\\b") to "$1 degrés", Regex("(\\d) ?°") to "$1 degrés",
        Regex("(\\d) ?km/h\\b") to "$1 kilomètres heure", Regex("(\\d) ?km\\b") to "$1 kilomètres", Regex("(\\d) ?min\\b") to "$1 minutes", Regex("(\\d) ?s\\b") to "$1 secondes",
        Regex("\\b(\\d{1,2}) ?[hH] ?(\\d{2})\\b") to "$1 heures $2", Regex("\\b(\\d{1,2}) ?h\\b") to "$1 heures", Regex("(\\d) ?€") to "$1 euros", Regex("(\\d) ?%") to "$1 pour cent",
        Regex("\\b1 (heure|minute|seconde|kilomètre|degré|euro)s\\b") to "1 $1", Regex("&") to " et ",
        Regex("https?://\\S+") to "un lien",
    )
    /** Emojis, puces et mise en forme : rien de tout cela ne se prononce. */
    private val SILENT = Regex("[*#_`~|<>\\[\\]{}•▪►→←↑↓]|[\\p{So}\\p{Sk}\\p{Cs}\\uFE0F\\u200D]")
    private val PHONE = Regex("(?<!\\d)0\\d(?: ?\\d{2}){4}(?!\\d)")

    fun readable(text: String): String {
        var t = text.replace(PHONE) { it.value.replace(" ", "").chunked(2).joinToString(", ") }
        for ((from, to) in SYMBOLS) t = t.replace(from, to)
        return t.replace(regex("(?m)^\\s*[-–—]\\s+"), "").replace(SILENT, " ").replace(regex(":\\s*\\n+"), ": ").replace(regex("[«»“”]"), " ").replace(regex("\\s*\\n+\\s*"), ". ").replace(regex("(?:\\s*\\.){2,}(?!\\.)"), ".").replace(regex("\\s+"), " ").replace(regex(" ([,.])"), "$1").trim()
    }

    /** Coupe en morceaux d'au plus [max] lettres, le premier court pour commencer à parler tout de suite. */
    fun pieces(text: String, first: Int = 70, max: Int = 180): List<String> {
        val out = mutableListOf<String>()
        var rest = text.trim()
        while (rest.isNotEmpty()) {
            val limit = if (out.isEmpty()) first else max
            if (rest.length <= limit) { out += rest; break }
            val window = rest.take(limit)
            // La fin d'une phrase, sinon une virgule, sinon un espace.
            val cut = regex("[.!?…](?=\\s)").findAll(window).lastOrNull()?.range?.last?.plus(1)
                ?: regex("[,;:](?=\\s)").findAll(window).lastOrNull { it.range.first > 15 }?.range?.last?.plus(1)
                ?: rest.indexOfAny(charArrayOf('.', '!', '?', ',', ';', ':'), limit - 1).takeIf { it in 0 until max }?.plus(1)
                ?: rest.take(max).lastIndexOf(' ').takeIf { it > 0 } ?: minOf(max, rest.length)
            out += rest.take(cut).trim()
            rest = rest.drop(cut).trim()
        }
        return out
    }
}
