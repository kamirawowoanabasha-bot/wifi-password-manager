package com.jarvis.perso.core

/**
 * Les erreurs que la petite oreille du téléphone fait souvent, relevées sur une vingtaine de voix.
 * On ne corrige une phrase que si Jarvis n'y a rien compris telle quelle.
 */
internal object Slips {
    private const val START = "(?<!\\p{L})"
    private const val END = "(?!\\p{L})"
    private const val WAKE_UP = "r[ée]v[èéê]l\\p{L}*"

    private val FIXES = listOf(
        // Le « s » de « Jarvis » glisse sur le mot suivant : « Jarvi s'ouvre YouTube », « Jarvi se retourne à l'accueil ».
        "^s(?:['’] ?|e )(?=\\p{L})" to "",
        "^(?:[tlz]['’] ?|[aà] )(?=(?:appelle|allume|active|ouvre|éteins?|envoie|augmente|emmène)$END)" to "",
        // « Mets pause » est presque toujours écrit de travers.
        "^(?:m['’] ?(?:é?pau?s\\p{L}*|épouse|impose|oppose)|m[eé]s? (?:pauses?|poses?|poussettes?)|mépause)$" to "mets pause",
        "$START$WAKE_UP[ -]moi$END" to "réveille-moi",
        "$START(une?|le|mon) $WAKE_UP" to "$1 réveil",
        "^mess?un$END" to "mets un",
        "^(?:disai[st]|dises?|dis et|dites) (?=(?:à|au) )" to "dis ",
        "$START(?:rappel(?:le|les|er)?|r[ée]veille[rz]?|(?:em|a)m[èe]ne[rz]?) et moi$END" to "rappelle-moi",
        "^(?:[aà][ -]t[ -]elle|à celles?|à pelle|appel) (?=\\p{L})" to "appelle ",
        "^((?:em|a)m[èe]ne[rz]?[ -]moi) (?=(?-i:\\p{Lu}))" to "$1 à ",
        "^comm?e(?:nt)? (?:il )?me reste$END" to "combien il me reste",
        "$START(monte|baisse|coupe|augmente|mets?) leçons?$END" to "$1 le son",
        "^(?:mente|montre|monde|montant) (?=le (?:son|volume)$END)" to "monte ",
        "^(?:(?:vie|vis|vit|y|lie?|lits?|dis|il y a|et|ligne|non|une?|ni|mais) ){1,2}(?:mes )?(?=notif\\p{L}*$)" to "lis mes ",
        "^(?:sait|c['’]est|ces|ses) ce que (?=tu (?:peux|pourrais)$END)" to "est-ce que ",
        "^(?:ma|la) (?=musique en p)" to "mets la ",
        "^ouvrement$END" to "ouvre mon",
        "^dans (?=(?-i:\\p{Lu})\\p{L}+$)" to "lance ",
        "^(?:semaine|s['’]emmène|en (?:même|mène)|même)[ -]moi(?:ns?)?$END" to "emmène-moi",
        "^(?:état|étain|étaient|étang) (?:à )?(?=la (?:lampe|lumière|torche))" to "éteins ",
    ).map { (heard, said) -> Regex(heard, RegexOption.IGNORE_CASE) to said }

    /** La phrase corrigée, ou null s'il n'y a rien à corriger. */
    fun fix(text: String): String? {
        val phrase = text.trim().trimEnd('.', '!', '?', ',', ';', '…', ' ')
        return FIXES.fold(phrase) { fixed, (heard, said) -> fixed.replace(heard, said) }.takeIf { it != phrase }
    }
}
