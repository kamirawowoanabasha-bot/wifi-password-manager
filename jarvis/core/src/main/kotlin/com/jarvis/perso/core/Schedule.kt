package com.jarvis.perso.core

/** « À 6 h 30, va sur le Play Store et télécharge… » : trouve l'heure, où qu'elle soit dans la phrase, et ce qu'il faudra faire à ce moment-là. */
internal object Schedule {
    private const val UNIT = "(?:secondes?|minutes?|heures?|h|min|mn)"
    private const val PART = "(?:matin|soir|midi|apres midi|aprem|nuit)"
    private const val DAY = "(?:aujourd hui|ce (?:matin|soir|midi)|cette nuit|cet(?:te)? (?:apres midi|aprem)|(?:apres )?demain(?: $PART)?)"
    private const val MORE = "(?: ?(?:et )?(?:\\d{1,2}(?: minutes?)?|demi(?:es?)?|quart|1 quart)| moins (?:le quart|1 quart|\\d{1,2}))?"
    /** « 6h30 », « 6 heures et demie », « midi », « 6:30 ». « Sept heures » s'écrit souvent « cette heure ». */
    private const val CLOCK = "(?:(?:\\d{1,2} ?(?:heures?|h)|cet(?:te)? heures?|ces heures?)$MORE|(?:midi|minuit)(?: (?:et )?(?:\\d{1,2}|demi(?:es?)?|quart))?|\\d{1,2} \\d{2})"
    private const val AT = "(?:(?:a|vers|pour|des)(?: exactement)?|(?:quand|lorsque|des que|une fois que) (?:il (?:est|sera|fera)|on (?:est|sera) a)|(?:quand|lorsqu|des qu|une fois qu) ?il (?:est|sera|fera))"

    /** « Dans dix minutes », « d'ici une demi-heure ». */
    internal const val DELAY = "dans (?:(?:une |1 )?demi heure|(?:un |1 |3 )?quarts? d heure|\\d+ ?$UNIT(?: ?(?:et )?(?:\\d+(?: $UNIT)?|demi(?:es?)?|quart|1 quart))?)"
    /** « Demain matin à 6 h 30 », « à 6 heures et demie du matin », « quand il sera midi ». */
    internal const val HOUR = "(?:$DAY )?$AT $CLOCK(?: pile| precises?)?(?: (?:du |ce |de l |cet |le )?$PART)?(?: $DAY)?"
    private val WHEN = Regex("^(?:$DELAY|$HOUR)$")
    private val ONLY_DAY = Regex("^$DAY$")

    /** Ce qui n'a pas une seule heure : il ne saurait le faire qu'une fois. */
    private val REPEATED = Regex("\\b(?:tous les|toutes les|chaque|le (?:lundi|mardi|mercredi|jeudi|vendredi|samedi|dimanche))\\b")
    private val LINKS = setOf("et", "puis", "ensuite", "apres")
    /** Le mot qui peut commencer une heure. */
    private val OPENS = setOf("a", "vers", "pour", "des", "quand", "lorsque", "lorsqu", "une", "dans", "aujourd", "ce", "cette", "cet", "demain", "apres")

    /** Une heure trouvée dans la phrase : du mot [from] au mot [to], celui-ci non compris. */
    internal class Found(val from: Int, val to: Int, val at: Moment)

    /** Le moment que disent ces mots, sans accents : « a 6 h 30 », « dans 10 minutes ». Null si ce n'est pas une heure. */
    fun moment(said: String): Moment? {
        val words = Numbers.toDigits(said).replace(Regex("\\b(?:cet(?:te)?|ces) heures?\\b"), "7 heures")
        if (!WHEN.matches(words)) return null
        if (words.startsWith("dans ")) return CommandParser.duration(words)?.let { Moment.In(it) }
        // « À 6:30 ».
        val clear = words.replace(Regex("\\b(\\d{1,2}) (\\d{2})(?=$| )"), "$1 h $2").replace(Regex("\\b(\\d{1,2}) ?h ?h "), "$1 h ")
        val time = CommandParser.clock(clear) ?: return null
        return Moment.At(time.hour, time.minute, if ("apres demain" in words) 2 else if ("demain" in words) 1 else 0, sure = Regex("\\b(?:matin|soir|midi|nuit|minuit)\\b").containsMatchIn(words) || time.hour == 0 || time.hour > 11)
    }

    /** La première heure dite dans la phrase, la plus longue possible. */
    fun find(words: List<String>): Found? {
        for (from in words.indices) {
            if (words[from] !in OPENS) continue
            for (to in minOf(words.size, from + LONGEST) downTo from + 2) moment(words.subList(from, to).joinToString(" "))?.let { return Found(from, to, it) }
        }
        return null
    }

    /** « À 6 h 30… », « demain matin… » : un moment, et rien d'autre. */
    fun alone(norm: String): Boolean = ONLY_DAY.matches(norm) || moment(norm) != null

    fun repeats(norm: String): Boolean = REPEATED.containsMatchIn(norm)
    fun links(word: String): Boolean = word in LINKS

    /** « Demain matin à six heures quarante-cinq précises ». */
    private const val LONGEST = 14
}
