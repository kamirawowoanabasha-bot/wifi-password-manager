package com.jarvis.perso.core

/**
 * Les erreurs que la petite oreille du téléphone fait souvent, relevées sur une vingtaine de voix.
 * On ne corrige une phrase que si Jarvis n'y a rien compris telle quelle.
 */
internal object Slips {
    private const val START = "(?<!\\p{L})"
    private const val END = "(?!\\p{L})"
    private const val HOUR = "\\d{1,2}|une|deux|trois|quatre|cinq|six|sept|huit|neuf|dix|onze|douze|treize|quatorze|quinze|seize|dix-sept|dix-huit|dix-neuf|vingt"
    private const val MINUTES = "\\d{2}|cinq|dix|quinze|vingt|trente|quarante|cinquante"
    private const val WAKE_UP = "r[ée]v[èéê]l\\p{L}*"

    private val FIXES = listOf(
        // Le « s » de « Jarvis » glisse sur le mot suivant : « Jarvi s'ouvre YouTube », « Jarvi se retourne à l'accueil ».
        "^s(?:['’] ?|e )(?=\\p{L})" to "",
        "^(?:is|ice|ys),? (?=\\p{L})" to "",
        "^(?:[tlz]['’] ?|[aà] )(?=(?:appelle|allume|active|ouvre|éteins?|envoie|augmente|emmène)$END)" to "",
        // « Mets pause » est presque toujours écrit de travers.
        "^(?:m['’] ?(?:é?pau?s\\p{L}*|épouse|impose|oppose)|m[eé]s? (?:pauses?|poses?|poussettes?)|mépause)$" to "mets pause",
        "$START$WAKE_UP[ -]moi$END" to "réveille-moi",
        // « Six heures quinze » : « six vers quinze ».
        "$START($HOUR) (?:vers|vert|verre|air|or|leurs?) (?=(?:$MINUTES)$END)" to "$1 heures ",
        "$START(une?|le|mon) $WAKE_UP" to "$1 réveil",
        "^mess?un$END" to "mets un",
        "^(?:disai[st]|disent|dises?|dire|dis et|dites) (?=(?:à|au) )" to "dis ",
        "^(?:disai[st]|disent|dises?|dire|dis|dites) (?!ce |moi |lui |leur |nous |toi )(?=(?:ma |mon )?\\p{L}+ qu(?:e |['’]))" to "dis à ",
        // « Mets un », « mets du », « mets la » : le verbe se perd dans le « s » de « Jarvis ».
        "^(?:n[ée]e?s?|et|est|m['’]est|même|mai|mes|mère) (?=(?:un|une|du|de la|la|le) )" to "mets ",
        "^(?:que|re|le|je) prends? (?=la (?:musique|vidéo|chanson|lecture)$)" to "reprends ",
        "^(?:ou|où) (?=(?:(?-i:\\p{Lu})|t[ée]l[ée]gram))" to "ouvre ",
        "$START(?:rappel(?:le|les|er)?|r[ée]veille[rz]?|(?:em|a)m[èe]ne[rz]?) et moi$END" to "rappelle-moi",
        "^(?:rappelle|frappait) moins?(?= (?:dans|demain|de|à|ce) )" to "rappelle-moi",
        "^(?:[aà][ -]t[ -]elle|à celles?|à pelle|appel|à peine) (?=\\p{L})" to "appelle ",
        "^face (?=à la (?:chanson|musique|vidéo|piste))" to "passe ",
        "^v[ée]rr?ou(?:le|lle|)s? (?=le |l['’]|mon )" to "verrouille ",
        // « Scrolle » n'est pas un mot français pour elle.
        "^(?:crotte|roll|scool|scoll?e?|spoils?|spoile|strolle?|crolle?|crawl|trolls?|frôles?|folle|colle)$" to "scrolle",
        "$START(éteint?s?|allume) la (?:langue|rampe|lance|lente|lampes)$END" to "$1 la lampe",
        "^comm?e(?:nt)? (?:il )?me reste$END" to "combien il me reste",
        "^(?:samuel|manuel|s['’]?ann?ule?|anul)$" to "annule",
        "$START(monte|baisse|coupe|augmente|mets?) (?:et )?(?:leçons?|(?:le|ce|au|du) (?:son|sang|sens|cent|centre|signe|songe))$END" to "$1 le son",
        "$START(descends?|remonte|monte) la (?:tâche|pâte|pêche|plage|cage|paix|patte|place)$END" to "$1 la page",
        "$START(?:l['’]écueil|la cueill\\p{L}*)" to "l'accueil",
        "^(?:mente|montre|monde|montant) (?=le (?:son|volume)$END)" to "monte ",
        "^(?:mon|montre|mente) (?:leçons?|l['’]esson|esson)$" to "monte le son",
        "^(?:(?:vie|vis|vit|y|lie?|lits?|dis|il y a|et|ligne|non|une?|ni|mais) ){1,2}(?:mes )?(?=notif\\p{L}*$)" to "lis mes ",
        "^(?:sait|c['’]est|ces|ses) ce que (?=tu (?:peux|pourrais)$END)" to "est-ce que ",
        "^(?:ma|la) (?=musique en p)" to "mets la ",
        "^ouvrement$END" to "ouvre mon",
        "^dans (?=(?-i:\\p{Lu})\\p{L}+$)" to "lance ",
        "^(?:semaine|s['’]emmène|ça mène|en (?:même|mène)|même)[ -]moi(?:ns?)?$END" to "emmène-moi",
        "^((?:em|a)m[èe]ne[rz]?[ -]moi) (?=(?-i:\\p{Lu}))" to "$1 à ",
        "^(?:état|étain|étaient|étang) (?:à )?(?=la (?:lampe|lumière|torche))" to "éteins ",
        "^pique sur " to "clique sur ",
        "^(?:à |a )?puis sur (?=(?:la|le|les) |l['’])" to "appuie sur ",
        "^(?:à |a )?ventre[sz]? dans " to "entre dans ",
        // Un petit mot en trop à la fin : un souffle, ou le début d'un mot jamais dit.
        " (?:et|en|de|à|le|la|un|il|on|que)$" to "",
    ).map { (heard, said) -> Regex(heard, RegexOption.IGNORE_CASE) to said }

    /** La phrase s'arrête là, ou un autre ordre suit : « et mets les paroles » n'est pas « mais les paroles sont belles ». */
    private const val NEXT = "(?=\\W*$|[,.;:]| (?:et|puis|ensuite) )"
    /** « Et mets les paroles », tel que l'oreille l'écrit : « aimer les paroles », « humain les paroles », « email et paroles ». */
    private const val SHOW_LYRICS =
        "(?:(?:et |est )?(?:aim(?:er|ez|ée?s?|es?|ai[st]|[ée]e?)|[ée]met(?:s|tre)?|n(?:ez|é|a[iî]t?s?)|main|min|met|mai[st]?|mes|mal|humain) (?:et )?les|(?:et |est )?(?:(?:e|ga)[- ]?m[ae]il|ML)(?: et)?(?: les)?) paroles?$NEXT"
    private const val SONG = "(?:le son|la chanson|la musique|le titre|le morceau)"

    /**
     * Corrigé même quand la phrase voulait déjà dire quelque chose : « rentre dans le son aimer les paroles » n'est pas un titre.
     * Un message dicté passe aussi par ici : chaque ligne ne vise que des mots qu'on ne dit pas autrement.
     */
    private val ALWAYS = listOf(
        "(?:$START(?:de |sur )?(?:whatsappa|watsappa|ouate ?sapa|où happe à|ou happe à|au[ -]dessap{1,2}a|au tsap{1,2}a))$END" to "WhatsApp à",
        // « Spotifaille » s'écrit « Spotifel », « Sportefeuille », « Stotifil »… « Portefeuille » et « sportif » restent ce qu'ils sont.
        "$START(?!spotify$END)(?:s[pt]or?t[eio]?[- ]?f{1,2}(?:[iy]e?s?|il{0,2}e?s?|el{0,2}e?s?|euille?s?|aille?s?|i?er|a)|spot effets?)$END" to "Spotify",
        // « Ouvre Spotify à sept heures » : « ouvre spotifier la sept heures ».
        "$START(?:la|as|ah|de la) (?=(?:$HOUR) heures?$END)" to "à ",
        "$START(?:ou|où) r[eéo]s?potif\\p{L}*" to "ouvre Spotify",
        // « Ma playlistackimbo » : le nom se colle au mot.
        "${START}playlist(?!e?s?$END)(?=\\p{L})" to "playlist ",
        "^$SHOW_LYRICS" to "mets les paroles",
        // « Jarvis, rentre dans le son » : « Jarvi se rend dans le son ».
        "$START(?:[sct]e )?ren(?:des?|ds?|ts?)(?:[- ]toi)? dans (?=(?:$SONG|(?:les|la) paroles?)$END)" to "rentre dans ",
        "$START(r?entre[rsz]?) (?:(?:en|dans) (?:(?:le|la|les|ma|mes) )?leçons?|dans le (?:sondes?|sang|sens|songe|cent))$NEXT" to "$1 dans le son",
        "$START(r?entre[rsz]? dans|(?:clique|appuie)[rsz]? sur|ouvre[rsz]?|lance[rsz]?|agrandi[rst]?) ($SONG(?: \\S+){0,3}?),? $SHOW_LYRICS" to "$1 $2 et mets les paroles",
        "(^|[,.;:] ?|$START(?:et|puis|ensuite|tu) )d[ée]fi\\p{L}{0,2} (?=jusqu)" to "$1défile ",
        "$START(barre (?:tout )?)en bass?es?$END" to "$1en bas",
        "^clics? sur " to "clique sur ",
        // « Six heures » s'écrit parfois « 6x heures ».
        "$START(\\d{1,2})x (?=heures?$END)" to "$1 ",
        "$START((?:ouvre|mets?|affiche) $SONG) (?:en ?gr[aei]n\\p{L}*|enfants?|(?:d['’]|n['’]|nom |en |dans )?(?:un )?grand|d['’]encre)$NEXT" to "$1 en grand",
    ).map { (heard, said) -> Regex(heard, RegexOption.IGNORE_CASE) to said }

    /** La phrase, sans ce que l'oreille écrit toujours de travers. */
    fun tidy(text: String): String = ALWAYS.fold(text) { fixed, (heard, said) -> fixed.replace(heard, said) }

    /** La phrase corrigée, ou null s'il n'y a rien à corriger. */
    fun fix(text: String): String? {
        val phrase = text.trim().trimEnd('.', '!', '?', ',', ';', '…', ' ')
        return FIXES.fold(phrase) { fixed, (heard, said) -> fixed.replace(heard, said) }.takeIf { it != phrase }
    }
}
