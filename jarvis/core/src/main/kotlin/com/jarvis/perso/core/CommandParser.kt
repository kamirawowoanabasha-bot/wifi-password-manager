package com.jarvis.perso.core

/** Comprend les ordres courants en français. Renvoie null quand il faut passer la main à l'IA. */
object CommandParser {
    private val POLITE = Regex("^(?:(?:s il te plait|s il vous plait|stp|est ce que tu peux|est ce que tu pourrais|tu peux|peux tu|tu pourrais|pourrais tu|je veux que tu|je voudrais que tu|j aimerais que tu|alors|et|euh|bon|ok|(?:dis|dit)(?! (?:a|au) )|hey|he|maintenant|vas y|puis|ensuite|apres(?! demain)) )+")
    private val REQUEST = Regex("^(?:est ce que tu (?:peux|pourrais)|tu (?:peux|pourrais)|peux tu|pourrais tu|je (?:veux|voudrais) que tu) ")
    private val POLITE_END = Regex("(?: (?:s il te plait|s il vous plait|stp|merci|jarvis|jarvi|jarvie))+$")

    /** Pour chaque verbe d'ordre, les formes que l'on dit ou que la transcription écrit à sa place. */
    /** Verbes en « -er » qui peuvent commencer un ordre, même au milieu d'une phrase. */
    private val STARTERS = words(
        "lance envoie appelle clique appuie cherche recherche allume active desactive baisse monte remonte augmente diminue regarde scrolle passe retourne ferme coupe joue montre affiche " +
            "verrouille raccroche decroche arrete swipe quitte ecoute supprime ajoute valide rentre telecharge installe",
    )
    /** Ceux-ci ne coupent pas une phrase en deux. */
    private val OTHER_VERBS = words(
        "reveille rappelle emmene amene donne annule efface enleve oublie note memorise relance continue recommence termine refuse accepte bloque navigue trouve tape defile demarre hausse compose guide selectionne entre observe",
    )
    private fun words(list: String) = list.split(' ')

    private val INFINITIVES: Map<String, String> = STARTERS.associateBy { it + "r" } + mapOf(
        "ouvrir" to "ouvre", "mettre" to "mets", "envoyer" to "envoie", "appeler" to "appelle", "appuyer" to "appuie", "ecrire" to "ecris", "lire" to "lis", "eteindre" to "eteins", "aller" to "va",
        "repondre" to "reponds", "descendre" to "descends", "prendre" to "prends", "reprendre" to "reprends", "revenir" to "reviens", "faire" to "fais",
    )
    private val SCROLL_FORMS = listOf("scroll", "scrolls", "scrol", "scrole", "scroles", "scrollait", "scrolla", "sroll", "skroll", "skrol", "scrool", "swroll", "srolle", "scoll", "scrolling")

    /** « Lances », « lancent » et « lancez » se prononcent presque comme « lance » : l'oreille écrit l'un pour l'autre. */
    private fun soundsLike(verbs: List<String>) = verbs.flatMap { verb -> listOf("s", "nt", "z").map { verb + it to verb } }

    private val STARTER_FORMS: Map<String, String> = soundsLike(STARTERS + "ouvre").toMap() + mapOf(
        "ouvrit" to "ouvre", "ouvrira" to "ouvre", "ouvrirait" to "ouvre", "couvre" to "ouvre", "couvres" to "ouvre", "couvrir" to "ouvre", "besse" to "baisse",
        "met" to "mets", "mettez" to "mets", "mais" to "mets", "envoi" to "envoie", "envoyez" to "envoie", "appelez" to "appelle", "appuyez" to "appuie",
        "lit" to "lis", "lisez" to "lis", "ecrivez" to "ecris", "vas" to "va", "allez" to "va", "fait" to "fais", "faites" to "fais", "prend" to "prends", "prenez" to "prends",
        "eteint" to "eteins", "etait" to "eteins", "etais" to "eteins", "etend" to "eteins", "etends" to "eteins", "eteignez" to "eteins", "reprend" to "reprends", "reprenez" to "reprends",
        "descend" to "descends", "descendez" to "descends", "repond" to "reponds", "repondez" to "reponds", "revient" to "reviens", "revenez" to "reviens",
        "raccrochait" to "raccroche", "decrochait" to "decroche", "ailles" to "va", "aille" to "va", "mettes" to "mets",
    ) + SCROLL_FORMS.associateWith { "scrolle" }
    private val OTHER_FORMS: Map<String, String> = (soundsLike(OTHER_VERBS) + OTHER_VERBS.map { it + "r" to it }).toMap() + mapOf(
        "rappelez" to "rappelle", "rappeler" to "rappelle", "remet" to "remets", "remettez" to "remets", "remettre" to "remets", "retient" to "retiens", "retenez" to "retiens", "retenir" to "retiens",
        "conduit" to "conduis", "conduisez" to "conduis", "conduire" to "conduis", "reduit" to "reduis", "reduisez" to "reduis", "reduire" to "reduis",
        "choisit" to "choisis", "choisissez" to "choisis", "choisir" to "choisis", "saisi" to "saisis", "saisit" to "saisis", "saisir" to "saisis", "ecrit" to "ecris", "ecrits" to "ecris",
        "pars" to "va", "part" to "va", "partez" to "va", "partir" to "va", "agrandi" to "agrandis", "agrandit" to "agrandis", "agrandir" to "agrandis", "agrandissez" to "agrandis",
    )
    private val FORMS = STARTER_FORMS + OTHER_FORMS + INFINITIVES
    /** Ceux qui n'ouvrent un ordre qu'après « et », une pause ou « tu » : ce sont aussi des noms, des prépositions, ou des mots de tous les jours. */
    private val SHY = setOf("dis", "tape", "trouve", "entre", "entres", "selectionne", "selectionnes", "choisis", "choisit", "ecrit", "ecrits", "saisis", "saisit")
    private val VERBS = INFINITIVES.values.toSet() + STARTER_FORMS.keys - setOf("mais", "fait") + SHY + setOf("defile", "emmene", "navigue", "agrandis")

    /** Verbes assez clairs pour commencer un nouvel ordre sans « et » ni pause : « ouvre Discord scrolle ». */
    private val BARE = VERBS - SHY - setOf("fais", "faites", "montes", "joues", "coupes", "rentres", "rentrent") - listOf("ajoute", "supprime", "regarde", "passe").flatMap { verb -> listOf("", "s", "nt", "z").map { verb + it } }.toSet() -
        setOf("telecharges", "installes", "ailles", "aille", "mettes")
    /** Ce qui met fin, sans pause, au texte écrit dans une barre de recherche : « écris Spotify entre et choisis… ». */
    private val AFTER_TEXT = setOf("entre", "entree", "entres", "rentres", "choisis", "choisit", "selectionne", "selectionnes", "touche")
    private val LINKS = setOf("et", "puis", "ensuite", "apres")
    /** « Tu écris », « il écrit » : une routine se raconte aussi. */
    private val PRONOUNS = setOf("tu", "il", "elle")
    /** « Je t'envoie », « ce que j'ouvre » : ce verbe-là raconte, il ne commande pas. */
    private val SUBJECTS = setOf("je", "j", "t", "m", "s", "n", "l", "on", "nous", "vous", "ils", "elles", "qu", "que", "qui", "ne", "te", "me", "se")
    /** « Pars sur la barre de recherche » est un ordre, « je pars » non. */
    private val LEAVE = setOf("pars", "part", "partez")
    private val TOWARDS = setOf("sur", "dans", "a", "au", "vers")
    /** « Ma playlist qui s'appelle Akimbo » : personne à appeler. */
    private val ITSELF = setOf("s", "se", "m", "me", "t", "te")
    /** Ordres sans verbe : « volume à fond ». */
    private val NOUNS = setOf("volume", "son", "minuteur", "minuterie", "timer", "reveil", "alarme", "capture", "screenshot", "pause", "accueil", "musique", "chanson", "video")
    private val BEFORE_SEARCH = setOf("de", "la", "ma", "une", "l", "en", "sur", "dans", "a", "pour", "barre", "barres", "bar", "bars", "bas", "haut", "zone", "champ", "case", "ligne")
    private const val PAUSE = "(?:pau[a-z]*|peaux?|pots?|poux|pose|poste?|prose|brose|cause)"
    private const val SCROLL_END = "(?: (?:la page|l ecran|le fil|un peu|un coup|vers le bas|en bas|plus bas|dedans|dessus))*"

    // --- La barre de recherche ---

    private const val SEARCH = "recherch(?:e|es|er|ee|ees|ent)"
    /** « La barre de recherche », « la barre tout en bas recherchée », « la loupe » : comme on le dit, et comme la petite oreille l'écrit. */
    private const val BAR = "(?:petite )?(?:barre?s?|zone|champ|case|ligne)(?: (?:tout |toute )?en (?:bas|haut))?(?: (?:de la|de|d|a|pour|la))? (?:$SEARCH|google)|(?:(?:petite|icone|bouton) )*loupe"
    /** Où elle est : « … qui est tout en bas de mon écran d'accueil numéro deux ». */
    private const val WHERE = "(?: (?:qui|est|se|trouve|situee?|tout|toute|juste|la|en|bas|haut|de|du|d|l|le|mon|ma|sur|dans|a|au|et|ou|quand|lorsque|je|defile|glisse|ecran|accueil|telephone|tel|portable|samsung|google|page|numero|premiere|deuxieme|seconde|principal|principale|milieu|1|2|3|un|deux|trois))*"
    /** La même chose, avant un texte à écrire qui peut commencer par n'importe quel mot. */
    private const val PLACE = "(?: (?:tout )?en bas)?(?: (?:de |du |sur )(?:l |mon |le |la )?(?:ecran d accueil|ecran|accueil|telephone|tel|portable)(?: numero (?:1|2|3|un|deux|trois))?)?"
    /** Celle du téléphone, et non celle de l'application ouverte. */
    private val HOME_BAR = Regex("\\b(?:accueil|telephone|tel|portable|samsung|google|numero|page (?:2|deux)|(?:deuxieme|seconde) page)\\b")
    private const val GO = "(?:va|pars|part|partez|rentre|entre|retourne|reviens|clique|clic|appuie|appui|touche|tape|selectionne|choisis|ouvre|lance|affiche|montre|trouve|cherche|mets|place|utilise|prends|active)"
    private const val WRITE = "(?:ecris|ecrit|tape|saisis)"
    private val WRITES = setOf("ecrit", "ecrits", "tape", "tapes", "saisis", "saisit")
    /** Juste avant ce que l'on va écrire, il a été question d'une recherche. */
    private val IN_SEARCH = Regex("(?:^| )(?:(?:$BAR)|(?:sur|dans|a|clique|appuie|touche|ouvre) (?:la |l |le )?$SEARCH)$WHERE$")

    /** « Rentre », « entrée » : la touche Entrée après un texte à chercher, rien de plus après « ouvre Spotify ». Voir [inContext]. */
    private val GO_IN = Command.OpenApp("", inside = true)
    /** « Rentre dedans », « ouvre-le », « clique dessus » : c'est l'ordre d'avant qui dit de quoi il s'agit. */
    private val IT = Command.Click("")

    /** « Télécharge-la », « installe l'application » : celle que l'on vient de chercher, ou celle qui est à l'écran. */
    private val INSTALL_IT = Command.Install("")

    private fun bar(said: String) = Command.SearchBar(phone = HOME_BAR.containsMatchIn(said))

    /** « Va sur la barre de recherche », « clique sur la loupe », ou juste « la barre de recherche ». */
    private fun searchBar(s: String): Command.SearchBar? =
        (rule("(?:(?:il|elle|tu|on) )?(?:$GO (?:toi |moi )?)?(?:(?:sur|dans|a|au|vers|en) )?(?:(?:la|le|l|ma|mon|une) )?((?:$BAR)$WHERE)").find(s)
            ?: rule("(?:(?:il|elle|tu|on) )?(?:va|pars|part|rentre|entre|retourne|reviens) (?:sur|dans|a|en) (?:(?:la|l|ma) )?($SEARCH$WHERE)").find(s))?.let { bar(it.groupValues[1]) }

    /** Ce qui désigne une recherche dans l'application ouverte, ou celle du téléphone. */
    internal fun isSearch(command: Command?): Boolean = command is Command.SearchBar || command is Command.Click && rule("(?:$BAR|$SEARCH|search)$WHERE").matches(normalize(command.label))

    fun parse(text: String): Command? = (if (TIMED.containsMatchIn(normalize(text))) plan(text).singleOrNull()?.command as? Command.Later else null) ?: understand(text)?.takeIf { it != GO_IN && it != IT && it != INSTALL_IT }

    private fun understand(text: String): Command? = quoted(text) ?: read(text) ?: Slips.fix(text)?.let(::read)

    /** « Clique sur « Ma liste » » : entre guillemets, le texte est exact et peut contenir n'importe quoi. */
    private fun quoted(text: String): Command? {
        regex("(?i)^\\s*si besoin,?\\s+(.+)$").find(text)?.let { return (quoted(it.groupValues[1]) as? Command.Click)?.copy(maybe = true) }
        val (order, label) = regex("^\\s*([^«»]+?)\\s*«\\s*([^«»]+?)\\s*»?[\\s.!,;]*$").find(text)?.destructured ?: return null
        val words = normalize(order).split(' ')
        // Plusieurs ordres d'affilée, dont seul le dernier est entre guillemets.
        if (',' in order || ';' in order || words.any { it == "puis" || it == "et" || it == "ensuite" }) return null
        if (words.any { it == "parole" || it == "paroles" }) return Command.Lyrics(label)
        return when (FORMS[words[0]] ?: words[0]) {
            "descends", "defile", "scrolle", "remonte" -> if ("jusqu" in words) Command.ScrollTo(label) else null
            "clique", "appuie", "touche", "selectionne", "choisis" ->
                Command.Click(label, exact = true, nth = regex("^(\\d{1,2})er?$").find(words.last())?.groupValues?.get(1)?.toInt()?.coerceAtLeast(1) ?: 1, long = words.any { it == "longtemps" || it == "longuement" })
            "coche", "active", "allume" -> Command.Click(label, exact = true, on = true)
            "decoche", "desactive", "eteins" -> Command.Click(label, exact = true, on = false)
            "ouvre", "lance" -> Command.OpenApp(label)
            "va", "rentre", "entre" -> Command.OpenApp(label, inside = true)
            "ecris", "tape" -> if (words.getOrNull(1) == "sur") Command.Click(label, exact = true) else Command.TypeText(label, whole = true)
            else -> null
        }
    }

    private fun read(text: String): Command? {
        val u = Utterance(Slips.tidy(text))
        val n = u.norm
        val start = POLITE.find(n)?.value?.length ?: 0
        val end = POLITE_END.find(n)?.range?.first ?: n.length
        if (start >= end) return null
        val s = n.substring(start, end)

        fun group(m: MatchResult, name: Int): String {
            val r = m.groups[name]?.range ?: return ""
            return u.originalOf(r.first + start..r.last + start)
        }
        fun rx(pattern: String) = rule(pattern).find(s)

        // « lancer de la musique », « ouvrit YouTube » : on repart du verbe tel que les règles l'attendent.
        val first = s.substringBefore(' ')
        // « Tu rentres dans le son » : un ordre se raconte aussi. « Tu fais quoi », non.
        if (first == "tu" && s.substringAfter(' ').substringBefore(' ') in VERBS && !regex("\\b(?:quoi|quel(?:le)?s?|comment|pourquoi|combien|qui|ou|quand)\\b").containsMatchIn(s)) return read(u.originalOf(start + first.length + 1 until end))
        FORMS[first]?.let { verb ->
            return read(if (first.length == s.length) verb else "$verb ${u.originalOf(start + first.length + 1 until end)}")
        }

        // Les messages passent avant tout : leur texte peut contenir n'importe quel mot.
        message(s, ::group)?.let { return it }
        searchBar(s)?.let { return it }
        rx("(?:rentre|entre|entree|(?:la )?touche entree)")?.let { return GO_IN }
        rx("(?:rentre|entre|va|clique|appuie|touche|tape|ouvre) (?:dedans|dessus)|(?:ouvre|lance|selectionne|choisis|prends) (?:le|la|l|ca|l appli|l application|l app)|(?:rentre|entre|va|clique|appuie) (?:sur|dans) (?:le|la|l|elle|lui|ca|l appli|l application|l app)")?.let { return IT }
        // « Écris Spotify dans la barre de recherche », dans un ordre ou dans l'autre. « La recherche » tout court peut faire partie d'un message.
        rx("$WRITE (?:le mot |le nom |le texte )?(.+?) (?:dans|sur) (?:la |le |l |ma )?((?:$BAR)$WHERE)|tape (.+?) (?:dans|sur) (?:la )?(?:$SEARCH)")
            ?.let { return Command.TypeText(group(it, 1).ifEmpty { group(it, 3) }, bar = bar(it.groupValues[2])) }
        rx("$WRITE (?:dans|sur) (?:la |le |l |ma )?((?:$BAR)$PLACE) (.+)")?.let { return Command.TypeText(group(it, 2), bar = bar(it.groupValues[1])) }
        rx("(?:cherche|recherche|trouve)(?: moi)? (.+?) (?:dans|sur|avec|depuis) (?:la |le |l |ma )?((?:$BAR)$WHERE)")?.let { return Command.SearchHere(group(it, 1), phone = bar(it.groupValues[2]).phone) }
        rx("(?:cherche|recherche) (?:dans|sur|avec|depuis) (?:la |le |l |ma )?((?:$BAR)$PLACE) (.+)")?.let { return Command.SearchHere(group(it, 2), phone = bar(it.groupValues[1]).phone) }
        rx("$WRITE (?:(?:le mot|le nom|le texte|dedans|dessus) )?(?!un |une |le |a |sur le |sur la |sur l )(.+)")?.takeIf { !s.startsWith("tape sur ") }?.let { return Command.TypeText(group(it, 1)) }

        routine(s, ::group)?.let { return it }
        memory(s, ::group)?.let { return it }
        reminder(s, u, start)?.let { return it }
        install(s, ::group)?.let { return it }

        // « Ma playlist qui s'appelle Akimbo » : ma playlist Akimbo.
        NAMED.find(s)?.let { said -> return read(u.originalOf(start until start + said.groups[1]!!.range.last + 1) + " " + u.originalOf(start + said.range.last + 1 until end)) }

        /** Des mots de la phrase nettoyée, tels qu'ils ont été dits. */
        fun original(words: String): String = s.indexOf(words).takeIf { it >= 0 && words.isNotEmpty() }?.let { u.originalOf(it + start until it + start + words.length) } ?: words

        playing(s, ::group)?.let { return it }
        simple(s)?.let { return it }
        rx("$ASK_AI (?:de |d |ceci |ca )?(.+)")?.let { return Command.AskAi(group(it, 1)) }
        pick(s, ::original)?.let { return it }
        quantities(Numbers.toDigits(s))?.let { return it }

        rx("(?:appelle|appel|appeler|telephone a|telephoner a|passe un appel a|compose le) (?:moi )?(.+)")?.let { return Command.Call(group(it, 1)) }
        rx("(?:mets|met|joue|lance|lis|ecoute|cherche|recherche)(?: moi)? (?:la video |la musique |la chanson |le son |une video de |des videos de |de la musique de )?(.+?) (?:sur|dans) (youtube|spotify|deezer|youtube music)")
            // « Le dernier son de Jul » : chercher Jul donne un meilleur résultat que ces mots-là.
            ?.let { return Command.PlayOn(group(it, 1).let { said -> regex("(?i)^(?:le |la |un |une )?(?:tout )?(?:dernier|dernière|nouveau|nouvelle|premier|première) (?:son|titre|musique|chanson|morceau|clip) (?:de |d['’]|du )(.+)$").find(said)?.groupValues?.get(1) ?: said }, it.groupValues[2]) }
        // « Mets le son Bottega », sans dire où : ce qui est à l'écran, sinon l'appli de musique.
        rx("(?:mets|met|joue|lance|ecoute)(?: moi)? (?:(?:la |le |un |une )(?:musique|chanson|son|sont|titre|morceau)|(de la musique))(?: de | d )? ?(?!(?:plus|moins|a|au|en|du|des|sur|dans|pour|un|trop|tres|et|la|le|l)\\b)(.+)")
            ?.let { return Command.PlayOn(listOf(if (it.groupValues[1].isEmpty()) "" else "musique", group(it, 2)).filter(String::isNotEmpty).joinToString(" "), "") }
        rx("(?:emmene moi|amene moi|en memoire|et mene moi|en mene moi|conduis moi|guide moi|navigue|itineraire|va|on va|l itineraire|donne moi l itineraire)(?: (?:pour aller|vers|jusqu|pour))? (?:a la|a l|a|au|aux|chez|vers|jusqu a) (.+)")
            ?.let { return Command.Navigate(group(it, 1), here = first == "va") }
        rx("(?:cherche|recherche|google|fais une recherche sur|trouve)(?: moi)? (.+?)(?: (?:sur|dans) (?:internet|google|le web|chrome))?")
            ?.let { return Command.WebSearch(group(it, 1)) }
        rx("touche l ecran a (\\d{1,3}) (?:pour 100 |pourcent )?et (\\d{1,3})(?: pour 100| pourcent)?")?.let { return Command.Touch(it.groupValues[1].toInt().coerceAtMost(100), it.groupValues[2].toInt().coerceAtMost(100)) }
        rx("(?:(?:clique|appuie|reste|laisse le doigt) )(?:appuye )?(?:longtemps|longuement|appuye) (?:sur |dans )(?:le bouton |l onglet |le |la |l |les )?(.+)|(?:fais |fait )?(?:un )?appui long sur (?:le bouton |l onglet |le |la |l |les )?(.+)")
            ?.let { return Command.Click(group(it, 1).ifEmpty { group(it, 2) }, long = true) }
        rx("(?:clique|clic|appuie|appui|touche|tape|selectionne|choisis) (?:sur |a |dans )?(?:le bouton |la touche |l onglet |le |la |l |les )?(.+)")
            ?.let { return Command.Click(group(it, 1)) }
        rx("(?:ouvre|ouvrir|ouvres|ouvert|lance|lancer|demarre|affiche|(?:va|rentre|entre|retourne|reviens) (?:sur|dans))(?: moi)? (?:l application |l appli |l app |application |le |la |les |l |mon |ma |mes )?(.+)")
            ?.let { return openApp(group(it, 1), inside = first in ENTER) }
        return look(s, u.original)
    }

    /**
     * Découpe une demande en ordres : « ouvre Discord, scrolle et ouvre mon Gmail » en donne trois.
     * On garde le découpage qui laisse le moins de morceaux incompris, puis le plus détaillé.
     * Des gestes retenus s'écrivent ligne par ligne : chacune se comprend seule.
     */
    fun plan(text: String): List<Step> {
        if ('\n' in text.trim()) return text.lines().filter(String::isNotBlank).flatMap(::plan)
        val clean = Slips.tidy(text).trim()
        if (clean.endsWith('»')) quoted(clean)?.let { return listOf(Step(clean, it)) }
        val words = regex("[\\p{L}\\p{M}\\p{N}]+").findAll(clean).map { Word(normalize(it.value), it.range.first, it.range.last + 1) }.toList()
        if (words.isEmpty()) return listOf(Step(clean, null))
        // « Quand je dis… » se comprend en entier ou pas du tout : la suite n'est pas à faire maintenant.
        if (regex(TEACHING).containsMatchIn(words.joinToString(" ") { it.norm }.replace(POLITE, ""))) return listOf(step(clean))
        later(clean, words)?.let { return it }
        val cuts = cuts(clean, words)
        val best = arrayOfNulls<List<Step>>(words.size)

        /** Ce qui commence au mot [start] s'écrira dans une barre de recherche : c'est ce qui vient d'être demandé. */
        fun searching(start: Int): Boolean {
            val before = words.subList(0, start).map(Word::norm).dropLastWhile { it in LINKS || it in PRONOUNS || it == "ca" }
            return IN_SEARCH.containsMatchIn(before.joinToString(" "))
        }

        fun from(start: Int): List<Step> = best[start] ?: run {
            val after = cuts.filter { it.end > start }
            val candidates = mutableListOf<List<Step>>()
            val searching = searching(start)
            val follows = cuts.any { it.next == start && it.kind == Kind.SAME }
            fun segment(end: Int) = clean.substring(words[start].from, words[end - 1].to).let { said ->
                (if (searching) typed(said) else null) ?: step(said).let { step -> if (follows && step.command == null) carried(said) ?: step else step }
            }

            val whole = segment(words.size)
            // Le texte d'un message peut contenir « et ouvre… » : il va toujours jusqu'au bout. De même pour une routine ou une chose à retenir.
            // « Appuie sur la parole le dernier train est passé » : « passe » est un verbe, mais il ne commande rien tout seul.
            val message = takesTheRest(whole.command)
            if (message || after.none { it.kind == Kind.ORDER } || whole.command is Command.TypeText || (whole.command as? Command.Lyrics)?.line != null) candidates += listOf(whole)
            if (!message) for (cut in after) {
                val head = segment(cut.end)
                val written = head.command as? Command.TypeText
                if (!takesTheRest(head.command) || head.command is Command.Remind && cut.kind == Kind.ORDER) {
                    val tail = from(cut.next)
                    val next = tail.first().command
                    val allowed = when {
                        written != null -> cut.kind != Kind.SAME && !cut.told && ends(written, searching || written.bar != null, cut.kind, tail)
                        cut.kind == Kind.ORDER -> true
                        cut.kind == Kind.SAME -> goesOn(head.command, cut, tail.first(), inside = words[cut.next].norm == "dans")
                        // Un bouton peut porter n'importe quel nom, mais pas « Bottega rentre dans le son », ni « Spotify clique sur bibliothèque ».
                        head.command is Command.Click && (next is Command.OpenPlayer || next is Command.Lyrics || words[cut.next].norm in PRESSES && words.getOrNull(cut.next + 1)?.norm == "sur" && next != null) -> true
                        // « Mes titres téléchargés », « le fichier téléchargé hier » : sans pause ni « et », seul le magasin d'applications mène à un téléchargement.
                        next is Command.Install && cut.kind == Kind.BARE -> isStore(head.command)
                        // « Écris Spotify, rentre dedans choisis l'album… »
                        cut.kind == Kind.TEXT -> head.command in ENTERED && next != null
                        // « Mets les paroles, dès que tu vois …, clique dessus » : voir [inContext].
                        next == null && cut.kind == Kind.PAUSE && tail.getOrNull(1)?.command == IT && sight(tail.first().text) != null -> head.command != null
                        else -> head.command != null && next != null && (!takesAnyText(head.command) || cut.kind == Kind.TOLD && head.command is Command.Click)
                    }
                    if (allowed) candidates += listOf(head) + tail
                }
                if (cut.kind == Kind.ORDER && written == null) break
            }
            candidates.minWith(compareBy({ steps -> steps.count { it.command == null } }, { -it.size })).also { best[start] = it }
        }
        return inContext(from(0))
    }

    /** Dans une barre de recherche, tout s'écrit, même « le roi lion ». */
    private fun typed(text: String): Step? {
        if (understand(text).let { it is Command.TypeText && it.bar != null }) return null
        val u = Utterance(text)
        val said = rule("(?:(?:tu|il|elle) )?(?:ecris|ecrit|ecrire|ecrivez|tapes?|taper|tapez|saisi[srt]?|saisir)(?: dedans| dessus)? (?:(?:le mot|le nom|le texte) )?(?!sur |dedans$|dessus$)(.+)").find(u.norm) ?: return null
        return Step(text, Command.TypeText(u.originalOf(said.groups[1]!!.range)))
    }

    /**
     * Le texte à écrire s'arrête-t-il là, avant [tail] ? On n'écrit pas d'ordres dans une barre de recherche.
     * Un message, lui, peut en contenir : « écris viens vite, ouvre la porte ». Seul compte alors ce qui l'envoie, ou touche l'écran.
     */
    private fun ends(text: Command.TypeText, searching: Boolean, kind: Kind, tail: List<Step>): Boolean {
        if (tail.any { it.command == null }) return false
        val next = tail.first().command
        if (next == Command.Enter || next == SEND) return true
        val touches = next is Command.Click || next is Command.Pick
        val alone = kind == Kind.BARE || kind == Kind.TEXT
        if (searching) return !alone || touches || next == GO_IN || next is Command.OpenApp && normalize(next.name) == normalize(text.text)
        return !alone && touches && next != IT && verbOf(normalize(tail.first().text).substringBefore(' ')) in setOf("clique", "appuie") && !startsWithVerb(text.text)
    }

    private val SEND = Command.Click("Envoyer")
    /** Ce que l'on dit juste après avoir écrit : rien ne peut le compléter. */
    private val ENTERED = setOf(SEND, GO_IN, IT, Command.Enter)

    private class Word(val norm: String, val from: Int, val to: Int)
    /** Après « et » ou une pause, avec un verbe ou sans ; un verbe tout seul ; « tu » et un verbe ; ce qui ne coupe qu'un texte à chercher ; « …, sur bibliothèque », qui garde le verbe d'avant. */
    private enum class Kind { ORDER, PAUSE, BARE, TOLD, TEXT, SAME }

    /**
     * Coupure possible : l'ordre précédent s'arrête avant le mot [end], le suivant commence au mot [next]. [linked] : par « et », « puis », « ensuite » ; [pause] : par une virgule, un point.
     * [told] : « je t'envoie », « ce que j'ouvre » ; dans un texte à écrire, ce verbe-là raconte.
     */
    private class Cut(val end: Int, val next: Int, val kind: Kind, val told: Boolean = false, val linked: Boolean = false, val pause: Boolean = false)

    private fun cuts(text: String, words: List<Word>): List<Cut> = buildList {
        val lead = POLITE.find(words.joinToString(" ") { it.norm })?.value?.count { it == ' ' } ?: 0
        val infinitives = words.getOrNull(lead)?.norm in INFINITIVES
        val quotes = regex("«[^»]*»").findAll(text).map { it.range }.toList()
        fun leaves(i: Int) = words[i].norm in LEAVE && words.getOrNull(i + 1)?.norm in TOWARDS && words.getOrNull(i - 1)?.norm !in SUBJECTS
        fun isVerb(i: Int) = i < words.size && (words[i].norm in VERBS || infinitives && words[i].norm in INFINITIVES || leaves(i))
        /** « La barre de recherche » : ici, ce n'est pas un verbe. */
        fun isNoun(i: Int) = words[i].norm.startsWith("recherch") && words[i - 1].norm in BEFORE_SEARCH
        // « Une seconde, il ouvre la porte » ne commande rien. « Va sur la barre de recherche, il écrit Spotify », si : cela commence par un ordre.
        val ordered = words.getOrNull(lead)?.norm.let { it in VERBS || it in LEAVE }
        fun isPronoun(i: Int) = words.getOrNull(i)?.norm.let { it == "tu" || ordered && it in PRONOUNS } && isVerb(i + 1)
        var i = maxOf(1, lead + 1)
        while (i < words.size) {
            if (quotes.any { words[i - 1].from in it && words[i].from in it }) { i++; continue } // Un texte entre guillemets reste entier.
            val pause = regex("[,;.!?:…]").containsMatchIn(text.substring(words[i - 1].to, words[i].from))
            var next = i
            while (next < words.size && words[next].norm in LINKS) next++
            val linked = next > i
            if (linked && words.getOrNull(next)?.norm == "ca") next++
            if ((linked || pause) && (words.getOrNull(next)?.norm == "tu" || isPronoun(next))) next++
            if (next >= words.size) break
            when {
                (linked || pause) && isVerb(next) -> add(Cut(i, next, Kind.ORDER))
                goesOn(words, next, linked || pause) -> add(Cut(i, next, Kind.SAME, linked = linked, pause = pause))
                linked || pause -> add(Cut(i, next, Kind.PAUSE))
                isPronoun(i) -> { add(Cut(i, i + 1, Kind.TOLD)); next = i + 1 }
                isNoun(i) || words[i].norm.startsWith("appel") && words[i - 1].norm in ITSELF -> Unit
                words[i].norm in BARE || leaves(i) || words[i].norm in WRITES && IN_SEARCH.containsMatchIn(words.subList(0, i).joinToString(" ") { it.norm }) -> add(Cut(i, i, Kind.BARE, told = words[i - 1].norm in SUBJECTS))
                words[i].norm in AFTER_TEXT -> add(Cut(i, i, Kind.TEXT, told = words[i - 1].norm in SUBJECTS))
            }
            i = maxOf(next, i) + 1
        }
    }

    /** « Clique sur Spotify, sur bibliothèque, sur ma playlist Akimbo, ensuite sur le son Bottega » : de plus en plus loin, sans répéter le verbe. */
    private val STAGES = listOf("(?:la |ma )?(?:bibliotheque|biblioteque|bibli)", "(?:la |ma |mes |l |le )?(?:playlists?|play listes?|album|artiste)|(?:mes |les )?$LIKED", "(?:le |la |l )?(?:son|chanson|morceau|titre)", "(?:les |la )?$LYRICS")
    private fun stage(text: String): Int? = STAGES.indexOfFirst { regex("^(?:$it)\\b").containsMatchIn(text) }.takeIf { it >= 0 }

    /** Ce qui commence au mot [at] peut-il se passer de verbe ? Sans [pause] avant, il faut un « sur » et un endroit bien connu. */
    private fun goesOn(words: List<Word>, at: Int, pause: Boolean): Boolean {
        val said = words.subList(at, minOf(at + 5, words.size)).joinToString(" ") { it.norm }
        val place = said.substringAfter(' ', "").takeIf { words[at].norm == "sur" || words[at].norm == "dans" }
        return if (place == null) pause && stage(said) != null else pause || stage(place) != null
    }

    /** « Clique sur Spotify, sur bibliothèque » continue le même ordre. « Baisse le son, sur Spotify » et « ouvre ma playlist Akimbo dans ma bibliothèque », non : ils disent où. */
    private fun goesOn(head: Command?, cut: Cut, next: Step, inside: Boolean): Boolean {
        // « Rentre » tout court attend de savoir où.
        if (head == GO_IN || head == IT) return false
        // « Appuie sur bébé fais-moi plaisir dans les paroles » : une phrase de la chanson.
        if (inside && !cut.linked && !cut.pause && (next.command as? Command.Lyrics)?.let { it.line == null } == true && (head is Command.ScrollTo || head is Command.Click && stage(normalize(head.label)) == null)) return false
        // « Lance Bottega dans ma playlist Akimbo » : la playlist d'abord.
        if (inside && !cut.linked && !cut.pause && head is Command.OpenApp && !isMusic(head)) return false
        val from = when (head) {
            is Command.Click -> stage(normalize(head.label)) ?: -1
            is Command.OpenApp -> stage(normalize(head.name)) ?: -1
            is Command.Pick -> if (head.rank == 0) 1 else 2
            is Command.OpenPlayer -> 2
            is Command.Lyrics -> if (head.line == null && (next.command as? Command.Lyrics)?.line != null) return true else 3
            Command.Home, Command.Back, is Command.Scroll, is Command.ScrollTo, is Command.SearchBar -> -1
            else -> return false
        }
        val command = next.command ?: return false
        val place = normalize(next.text).replace(regex("^(?:(?:clique|va) )?(?:sur|dans) "), "")
        if (head != Command.Home && head != Command.Back && regex("(?:$APPS)").matches(place)) return false
        val to = stage(place) ?: return (cut.linked || cut.pause) && (command is Command.Click || head is Command.OpenApp)
        return to > from || cut.linked
    }

    /** « … sur bibliothèque » : comme si le verbe avait été répété. */
    private fun carried(said: String): Step? {
        val n = normalize(said)
        val place = n.replace(regex("^(?:sur|dans) "), "")
        return step(if (n.startsWith("dans ") && stage(place) == null) "va $said" else "clique sur " + said.replace(regex("(?i)^(?:sur|dans)\\s+"), "")).takeIf { it.command != null }
    }

    /** Ce qui suit « Jarvis » a bien l'air d'une demande. */
    fun looksLikeOrder(text: String): Boolean {
        val n = normalize(text)
        return n.isNotEmpty() && (REQUEST.containsMatchIn(n) || looksLikeQuestion(text) || isOrder(text))
    }

    fun isOrder(text: String): Boolean = plan(text).first().command != null

    /** « Clique sur le troisième son », et non « le troisième son ». */
    internal fun startsWithVerb(text: String): Boolean = normalize(text).substringBefore(' ') in VERBS

    /** La demande sans « s'il te plaît », « tu peux », « je veux que tu »… En minuscules et sans accents. */
    internal fun bare(text: String): String = normalize(text).replace(POLITE, "").replace(POLITE_END, "")

    /** « Ouvrir », « ouvrez » et « ouvre » : le même ordre. */
    internal fun verbOf(word: String): String = FORMS[word] ?: word

    private fun takesTheRest(command: Command?) = command is Command.SendMessage || command is Command.Routine || command is Command.Teach || command is Command.Remember ||
        command is Command.Show && command.name != null || command is Command.Remind && command.at != null

    private fun takesAnyText(command: Command?) = command is Command.WebSearch || command is Command.PlayOn || command is Command.Navigate || command is Command.Call || command is Command.Click && command !in ENTERED

    private fun step(text: String): Step {
        val again = regex("^(.+?) (\\d+|plusieurs|quelques) fois$").find(Numbers.toDigits(normalize(text)))
        if (again != null) {
            val command = understand(again.groupValues[1])
            if (command is Command.Swipe || command is Command.Scroll || command is Command.MediaControl || command == Command.Back)
                return Step(text, command, (again.groupValues[2].toIntOrNull() ?: 3).coerceIn(1, 20))
        }
        return Step(text, understand(text))
    }

    /** Un ordre prend parfois son sens de l'application ouverte juste avant : « ouvre YouTube et cherche… ». */
    private fun inContext(steps: List<Step>): List<Step> {
        val result = mutableListOf<Step>()
        /** Ce qui vient d'être écrit dans une barre de recherche, validé ou non, ou demandé au Web. */
        fun sought(): String? = result.lastOrNull { it.command != Command.Enter }.let { last ->
            when (val command = last?.command) {
                is Command.TypeText -> command.text.takeIf { isSearch(result.getOrNull(result.lastIndexOf(last) - 1)?.command) }
                is Command.SearchHere -> command.query
                is Command.WebSearch -> command.query
                else -> null
            }
        }
        for (said in steps.flatMap(::unfold)) {
            var step = said
            // « Descends jusqu'à Bottega et clique dessus » : en cherchant où cliquer, il descend déjà. « Dès que tu vois Bottega, clique dessus » aussi.
            val sight = result.lastOrNull()?.takeIf { step.command == GO_IN || step.command == IT }?.let { (it.command as? Command.ScrollTo)?.label ?: if (it.command == null) sight(it.text) else null }
            if (sight != null) { result.removeLast(); step = Step("clique sur $sight", Command.Click(sight)) }
            val last = result.lastOrNull()?.command
            val app = ((last as? Command.OpenApp)?.name ?: (last as? Command.Click)?.label?.takeIf { regex("(?:$APPS)").matches(normalize(it)) })?.let(::normalize)
            val command = step.command
            // « Va sur le Play Store, cherche Solo Leveling et installe-le ». Le nom suffit : il sait y aller tout seul.
            if (command is Command.Install) {
                val name = command.app.ifEmpty { (last as? Command.Click)?.label ?: sought().orEmpty() }
                if (name.isEmpty()) { result += step.copy(command = Command.Click(INSTALL_BUTTON)); continue }
                val store = result.indexOfLast { isStore(it.command) }
                if (store >= 0 && result.drop(store + 1).all { it.command is Command.SearchBar || it.command is Command.SearchHere || it.command is Command.TypeText || it.command == Command.Enter || it.command is Command.Click || it.command is Command.WebSearch })
                    while (result.size > store) result.removeLast()
                result += Step(if (command.app.isEmpty()) "télécharge $name" else step.text, Command.Install(name))
                continue
            }
            if (command == GO_IN || command == IT) {
                val sought = sought()
                when {
                    sought != null && command == IT -> result += step.copy(command = Command.Click(sought))
                    sought != null -> if (last != Command.Enter) result += step.copy(command = Command.Enter)
                    // « Descends jusqu'à la phrase … et clique dessus », dans une conversation.
                    last is Command.Lyrics && last.or is Command.ScrollTo -> result[result.lastIndex] = result.last().copy(command = last.copy(or = Command.Click(last.or.label)))
                    // « Clique sur Bottega, rentre dedans » : si c'est un son, il joue, et on l'ouvre en grand.
                    song(result) != null -> result += step.copy(command = song(result))
                    // « Ouvre Spotify, rentre dedans » : on y est déjà.
                    last is Command.OpenPlayer || last is Command.Lyrics || last is Command.OpenApp || last is Command.Click || last is Command.Pick || last is Command.SearchBar -> Unit
                    else -> result += step.copy(command = null)
                }
                continue
            }
            // « Clique sur le son Bottega, rentre dans Bottega » : appuyer encore sur la ligne le ferait repartir du début.
            val named = (command as? Command.Click)?.takeIf { it.on == null && !it.long }?.label ?: (command as? Command.OpenApp)?.takeIf { it.inside }?.name
            song(result, sure = true)?.takeIf { it.song != null && named != null && Labels.namesFor(named).any { name -> normalize(name) == normalize(it.song) } }?.let { result += step.copy(command = it); continue }
            // « Descends jusqu'à Bottega, clique sur Bottega ».
            if (last is Command.ScrollTo && normalize(last.label) == named?.let(::normalize)) result.removeLast()
            // « Valide » envoie un message, mais lance une recherche.
            if (command == SEND && last is Command.TypeText && sought() != null) { result += step.copy(command = Command.Enter); continue }
            // « Va sur la barre de recherche et cherche… »
            if (last is Command.SearchBar && (command is Command.WebSearch || command is Command.SearchHere)) {
                result[result.lastIndex] = step.copy(command = Command.SearchHere((command as? Command.WebSearch)?.query ?: (command as Command.SearchHere).query, last.phone)); continue
            }
            // « Ouvre Spotify et mets le troisième son de ma playlist » : l'appli est déjà choisie. Et la bibliothèque, déjà ouverte.
            if (command == Command.OpenApp(MUSIC) && result.any { it.command is Command.OpenApp || isMusic(it.command) || isLibrary(it.command) }) continue
            if (isLibrary(command) && isLibrary(last)) continue
            // « Mets les paroles, défile jusqu'à … et clique dessus » : c'est une phrase de la chanson.
            if (result.lastOrNull { it.command !is Command.Scroll && it.command !is Command.Volume && it.command !is Command.MediaControl }?.command is Command.Lyrics) {
                val line = when (command) {
                    is Command.ScrollTo -> command.label
                    is Command.Click -> command.label.takeIf { command.on == null && !command.long && Labels.kindOf(it) == null && Labels.isTitle(it, exact = true) }
                    is Command.WebSearch -> command.query
                    is Command.SearchHere -> command.query.takeIf { !command.phone }
                    is Command.Navigate -> command.destination.takeIf { command.here }
                    else -> null
                }?.let { said -> rule(PHRASE).find(normalize(said))?.let { Utterance(said).originalOf(it.groups[1]!!.range) } ?: said }
                if (line != null) { if (result.last().command != Command.Lyrics(line)) result += step.copy(command = Command.Lyrics(line)); continue }
            }
            // « Ouvre Spotify et va à la bibliothèque » : pas besoin du GPS.
            if (command is Command.Navigate && command.here && result.any { it.command is Command.OpenApp && !regex("maps|waze|plans").containsMatchIn(normalize(it.command.name)) }) { result += step.copy(command = Command.Click(command.destination)); continue }
            if (command is Command.PlayOn && command.service.isEmpty() && app in SERVICES) { result[result.lastIndex] = Step(step.text, Command.PlayOn(command.query, app!!)); continue }
            val query = (step.command as? Command.WebSearch)?.query
            val music = if (step.command == null) regex("^(?:mets|met|joue|lance|ecoute) (?:moi )?(?:la musique |la chanson |le son |du |de la )?(.+)$").find(normalize(step.text))?.groupValues?.get(1) else null
            when {
                app in SERVICES && (query ?: music) != null -> result[result.lastIndex] = Step(step.text, Command.PlayOn((query ?: music)!!, app!!))
                app != null && app !in BROWSERS && similarity(app, "chrome") < 0.75 && query != null -> result += step.copy(command = Command.SearchHere(query))
                else -> result += step
            }
        }
        return result
    }

    private fun sight(text: String): String? = Utterance(text).let { u -> rule(SIGHT).find(u.norm)?.let { u.originalOf(it.groups[1]!!.range) } }

    /** « Clique sur bibliothèque », ou « va dans la bibliothèque ». */
    private fun isLibrary(command: Command?) = ((command as? Command.Click)?.label ?: (command as? Command.OpenApp)?.takeIf { it.inside }?.name).let { it != null && regex("(?:la |ma )?bibliotheque").matches(normalize(it)) }
    private fun isMusic(command: Command?) = when (command) {
        is Command.Click -> command.label
        is Command.OpenApp -> command.name
        else -> null
    }.let { it != null && (it == MUSIC || regex("$PLAYERS(?: music)?|(?:samsung )?music|musique").matches(normalize(it))) }

    /** Le son que la dernière étape vient peut-être de lancer. Null si c'était autre chose : une playlist est une page, on y est déjà. [sure] : c'est bien de la musique. */
    private fun song(steps: List<Step>, sure: Boolean = false): Command.OpenPlayer? {
        val last = steps.lastOrNull()?.command
        val app = steps.lastOrNull { (it.command as? Command.OpenApp)?.inside == false }?.command
        if (app != null && !isMusic(app)) return null
        return when (last) {
            is Command.Click -> when (Labels.kindOf(last.label)) {
                Thing.SONG -> Command.OpenPlayer(song = Labels.namesFor(last.label).getOrElse(1) { last.label })
                null -> if ((!sure && app == null || steps.any { isMusic(it.command) || isLibrary(it.command) }) && !isMusic(last) && Labels.isTitle(last.label, exact = true)) Command.OpenPlayer(song = last.label) else null
                else -> null
            }
            is Command.Pick -> if (last.thing == Thing.SONG && last.rank != 0) Command.OpenPlayer() else null
            is Command.PlayOn -> if (last.service == "youtube") null else Command.OpenPlayer()
            else -> null
        }
    }

    /** « Le troisième son de ma playlist Akimbo » : chaque étape du chemin devient un ordre. */
    private fun unfold(step: Step): List<Step> {
        // « Écris Spotify dans la barre de recherche » : aller dans la barre, puis écrire.
        (step.command as? Command.TypeText)?.bar?.let { return listOf(Step("va sur la barre de recherche", it), Step("écris ${step.command.text}", step.command.copy(bar = null))) }
        val pick = step.command as? Command.Pick ?: return listOf(step)
        if (pick.path.isEmpty()) return listOf(step)
        return pick.path.map { Step(describe(it), it) } + if (pick.rank == 0) emptyList() else listOf(Step("clique sur le ${Ranks.describe(pick.rank, pick.thing)}", pick.copy(path = emptyList())))
    }

    // --- À une heure donnée ---

    /** De quoi une heure peut être faite : inutile de la chercher ailleurs. */
    private val TIMED = Regex("\\d|\\b(?:heures?|midi|minuit|minutes?|secondes?|quarts?|demi)\\b")
    /** Ce que l'on demande déjà à une heure précise, avec ses propres règles. */
    private val RINGS = Regex("^(?:(?:reveille|rappelle|rappel|rappelles|previens|avertis) moi|(?:fais|fait) moi penser|n oublie pas|(?:mets|met|programme|active|regle|cree|ajoute|lance|demarre)(?: moi)? (?:un |une |le |la |mon |1 )?(?:reveil|alarme|rappel|minuteur|minuterie|timer|chrono|compte a rebours)|reveil|alarme|minuteur|minuterie|timer)\\b")
    private val WISH = Regex("^(?:(?:je (?:veux|voudrais)|j aimerais|il faut|il faudrait) qu)$")

    /**
     * « À 6 h 30, va sur le Play Store et télécharge… », « ouvre Spotify demain à 7 heures », « ouvre Spotify et à 7 heures monte le son ».
     * Null si la phrase ne donne pas d'heure, ou si cette heure fait partie d'autre chose : un message, un réveil, une recherche.
     */
    private fun later(clean: String, words: List<Word>): List<Step>? {
        val all = words.joinToString(" ") { it.norm }
        if (!TIMED.containsMatchIn(all) || Schedule.repeats(all)) return null
        val found = Schedule.find(words.map(Word::norm)) ?: return null
        fun said(from: Int, to: Int) = if (from >= to) "" else clean.substring(words[from].from, words[to - 1].to)
        fun norm(from: Int, to: Int) = words.subList(minOf(from, to), to).joinToString(" ") { it.norm }
        val lead = POLITE.find("$all ")?.value?.trim()?.split(' ')?.count { it.isNotEmpty() } ?: 0
        var end = words.size
        while (end > found.to && regex("(?:s il te plait|s il vous plait|stp|merci|jarvis|exactement)").matches(norm(maxOf(found.to, end - if (norm(0, end).endsWith(" plait")) 4 else 1), end))) end -= if (words[end - 1].norm == "plait") 4 else 1
        val before = norm(minOf(lead, found.from), found.from)
        if (found.to == end) {
            // « Ouvre Spotify à 7 heures ». Dans un message ou une recherche, l'heure fait partie du texte.
            if (before.isEmpty() || RINGS.containsMatchIn(before)) return null
            val orders = said(minOf(lead, found.from), found.from)
            val steps = plan(orders)
            return if (steps.all { it.command != null } && timely(steps.last().command!!)) listOf(Step(clean, Command.Later(found.at, orders))) else null
        }
        var next = found.to
        while (next < end && Schedule.links(words[next].norm)) next++
        if (next >= end) return null
        val orders = said(next, words.size)
        if (before.isEmpty() || WISH.matches(before)) {
            // « À 8 heures, rappelle-moi d'appeler le médecin » : comme « rappelle-moi… à 8 heures ».
            if (RINGS.containsMatchIn(bare(orders))) return if (understand(clean) != null) null else plan("$orders ${said(found.from, found.to)}")
            val steps = plan(orders)
            val verb = bare(orders).removePrefix("tu ").substringBefore(' ')
            // Une question sur cette heure-là, « à 18 heures il fera quel temps », n'est pas un ordre.
            return if (steps.all { it.command != null && it.command !is Command.Later } || steps.none { it.command is Command.Later } && verb in VERBS && !looksLikeQuestion(orders)) listOf(Step(clean, Command.Later(found.at, orders))) else null
        }
        // L'heure est au milieu. « Rappelle-moi à 8 heures d'appeler… » a ses propres règles.
        var last = found.from
        while (last > 0 && Schedule.links(words[last - 1].norm)) last--
        if (last <= lead || RINGS.containsMatchIn(before) || RINGS.containsMatchIn(bare(orders))) return null
        val now = plan(said(lead, last))
        val then = plan(orders)
        if (now.any { it.command == null || it.command is Command.Later } || !timely(now.last().command!!) || then.any { it.command == null || it.command is Command.Later }) return null
        // « Ouvre Spotify et à 7 heures monte le son » : la première partie tout de suite. « Va sur le Play Store à 6 h 30 et télécharge… » : tout à 6 h 30.
        if (last < found.from) return now + Step(said(found.from, words.size), Command.Later(found.at, orders))
        return listOf(Step(clean, Command.Later(found.at, "${said(lead, last)}, $orders")))
    }

    /** « À 6 h 30 », et plus rien : il manque ce qu'il faudra faire. */
    fun onlyTime(step: Step): Boolean = step.command == null && Schedule.moment(bare(step.text)) != null

    /** « À 6 h 30… », « demain matin… », « à 6 h 30, va sur le Play Store… » : il reprend son souffle, le plus important reste à dire. */
    internal fun begins(step: Step): Boolean = when (val command = step.command) {
        null -> Schedule.alone(bare(step.text))
        is Command.Later -> isStore(plan(command.orders).last().command)
        else -> false
    }

    /** Après cet ordre-là, une heure dit quand le faire. Un bouton, une recherche ou un message peuvent en contenir une. */
    private fun timely(command: Command): Boolean = when (command) {
        is Command.OpenApp, is Command.Install, is Command.Volume, is Command.Torch, is Command.MediaControl, is Command.PlayOn, is Command.OpenSettings, is Command.Call, is Command.Gestures, Command.CameraOff,
        Command.Home, Command.Lock, Command.TakePhoto, Command.Screenshot, Command.Sleep, Command.ReadNotifications -> true
        else -> false
    }

    // --- Le magasin d'applications ---

    /** Comme on le dit, et comme la petite oreille l'écrit. */
    private const val STORE = "(?:google |android )?(?:play|plaie?s?|plait|ple|plus|place|pl|plaire|plein|plage) ?(?:stores?|stor|store?y|storm|stone|score|sport|sort)|google play|(?:le )?store"
    /** Ce qui se télécharge ailleurs que dans le magasin d'applications. */
    private val NOT_APPS = Regex("^(?:(?:la|le|les|l|ma|mon|mes|cette|ce|cet|ces|une|un|des|sa|son|ses|ta|ton|tes|toutes?|tous|tout) )*(?:videos?|photos?|images?|fichiers?|documents?|pdf|pieces?|playlists?|albums?|chansons?|sons?|musiques?|titres?|morceaux?|podcasts?|episodes?|films?|series?|saisons?|mises? a jour|maj|themes?|polices?|fonds?|sonneries?|pages?|livres?|cours|factures?|reponses?|paroles?|cartes?|langues?|voix|donnees|ca|cela|tout|truc)(?: .*)?$")
    private const val INSTALL_BUTTON = "Installer"
    internal fun isStore(command: Command?): Boolean = ((command as? Command.OpenApp)?.name ?: (command as? Command.Click)?.label ?: (command as? Command.Navigate)?.destination)?.let { rule(STORE).matches(normalize(it)) } == true

    /** « Télécharge Solo Leveling », « installe l'appli Discord depuis le Play Store ». */
    private fun install(s: String, group: (MatchResult, Int) -> String): Command? {
        if (!regex("^(?:telecharge|installe)\\b").containsMatchIn(s)) return null
        if (has(s, "(?:telecharge|installe)(?: moi)?(?: (?:le|la|l|les|ca|cela|(?:cette |le |la |l |ce )?(?:appli(?:cation)?|app|jeu)))?")) return INSTALL_IT
        val said = rule("(?:telecharge|installe)(?: moi)? (?:(?:l |une |cette )?(?:application|appli|app) |(?:le |un |ce )?jeu )?(?:(?:qui s |s )?(?:appelle|nommee?|appelee?) )?(.+?)(?: (?:sur|dans|depuis|via|avec|a partir) (?:le |l |du |de )?(?:$STORE))?(?: (?:sur|dans) (?:mon |le |ce )?(?:tel|telephone|portable|samsung))?").find(s) ?: return null
        val name = group(said, 1).trim(',', ':', ' ', '.')
        if (name.isBlank() || NOT_APPS.matches(normalize(name))) return null
        return Command.Install(name)
    }

    private fun describe(command: Command): String = when (command) {
        is Command.OpenApp -> if (command.name == MUSIC) "ouvre ta musique" else "ouvre ${command.name}"
        is Command.Click -> "clique sur « ${command.label} »"
        is Command.PlayOn -> "cherche ${command.query} sur YouTube"
        is Command.OpenPlayer -> "rentre dans le son"
        else -> command.toString()
    }

    private val SERVICES = setOf("youtube", "spotify", "deezer", "youtube music")
    private val BROWSERS = setOf("chrome", "google", "google chrome", "internet", "navigateur", "firefox", "opera", "edge", "brave", "samsung internet")

    /** « Va dans… » mène à un endroit de l'application ouverte autant qu'à une application. */
    private val ENTER = setOf("va", "rentre", "entre", "retourne", "reviens")

    private fun openApp(name: String, inside: Boolean): Command? {
        val n = normalize(name)
        if (regex("(?:ta |de |application de |appli de )?musique").matches(n)) return Command.OpenApp(MUSIC, inside)
        // « ouvre WhatsApp dans la conversation de Paul » demande de l'IA.
        return if (n.split(' ').size > 4) null else Command.OpenApp(name, inside)
    }

    private fun message(s: String, group: (MatchResult, Int) -> String): Command? {
        val whatsapp = regex("\\b(?:whatsapp|what s app|whats app|watsapp|wat sap|ouate sap)\\b").containsMatchIn(s)
        val app = "(?:(?:whatsapp|what s app|whats app|watsapp|sms) )?"
        val via = "(?:(?:sur|par|de|en) (?:whatsapp|what s app|whats app|watsapp|sms|message) )?"
        val send = "(?:envoie|envoi|envoyer|envoies|ecris|ecrit|ecrire)(?: moi)?"
        val patterns = listOf(
            "^$send (?:un |une |le )?(?:message |texto |sms |mot )?$via$app$via(?:a|au) (.+?) $via(?:pour (?:lui )?dire (?:que |qu )?|en disant (?:que |qu )?|disant (?:que |qu )?|et dis lui (?:que |qu )?|et dis (?:que |qu )?|avec le texte |le message )(.+)$",
            "^(?:dis|dit|dire|previens|previent) (?:a |au )?(.+?) $via(?:que |qu )(.+)$",
            "^$send (?:un |une )?(?:message |texto |sms |mot )$via$app$via(?:a|au) ((?:mon |ma )?[a-z0-9]+) $via(.+)$",
            "^$send $app$via(?:a|au) ((?:mon |ma )?[a-z0-9]+) $via(.+)$",
        )
        // « Écris à Karim sur Insta que j'arrive » : ni un SMS, ni WhatsApp. Il faut passer par l'application.
        if (regex("^$send(?: (?:un |une |le )?(?:message|texto|mot|mp|dm))?(?: (?:a|au) (?:\\S+ ){1,3}?| )(?:sur|par|via|dans|en) (?:$OTHER_CHATS)\\b").containsMatchIn(s)) return null
        // « un message route up à Karim » : entre « message » et « à », ce ne peut être que WhatsApp, et Jarvis relit avant d'envoyer.
        val odd = regex("^$send (?:un |une )?message ((?!sms |a |au |pour |sur |par |de |vocal )[a-z0-9]+(?: (?!a |au |pour )[a-z0-9]+)?) (?:a|au) (.+?) (?:pour (?:lui )?dire (?:que |qu )?|disant (?:que |qu )?)(.+)$").find(s)
        if (odd != null && !whatsapp) return Command.SendMessage(Channel.WHATSAPP, group(odd, 2).trim(',', ':', ' '), group(odd, 3).trim(',', ':', ' '))
        for (p in patterns) {
            val m = regex(p).find(s) ?: continue
            val contact = group(m, 1).trim(',', ':', ' ')
            if (normalize(contact) in setOf("moi", "lui", "elle", "eux")) return null
            return Command.SendMessage(if (whatsapp) Channel.WHATSAPP else Channel.SMS, contact, group(m, 2).trim(',', ':', ' '))
        }
        return null
    }

    private const val OTHER_CHATS = "insta|instagram|snap|snapchat|messenger|discord|telegram|tiktok|tik tok|facebook|signal|teams|slack|twitter|vinted|leboncoin|gmail|mail|outlook"

    /** « … qui s'appelle », après ce que l'on peut nommer. */
    private val NAMED = Regex("\\b(${Thing.WORDS}|page|serveur)(?: a moi)? (?:qui (?:s |sa )?(?:appel[a-z]*|pel[a-z]*|intitul[a-z]*|nomm[a-z]*)|qui se nomme|qui a pour nom|(?:que j ai )?(?:appelee?s?|nommee?s?|intitulee?s?)|du nom (?:de|d)) ")

    // --- Le son en cours, et ses paroles ---

    private const val PLAYERS = "(?:spotif[a-z]*|deezer|soundcloud|apple music|amazon music|youtube music|you ?tube)"
    /** « Le son », comme la petite oreille l'écrit parfois. */
    private const val SONG = "(?:sons?|sont|sang|cent|chanson|morceau|titre)"
    private const val PLAYER = "(?:(?:petit |mini |grand )?(?:lecteur|player)(?: (?:de |du |d )?(?:musique|son|audio))?|(?:petite )?(?:barre|page|fenetre) (?:de (?:la )?(?:lecture|musique|chanson)|du (?:son|lecteur|morceau|titre)))"
    /** Avec « le » ou « ce », c'est celui qui passe. « Titres » tout seul est plutôt un bouton. */
    private const val THIS = "(?:le |la |l |ce |cette |mon |ma )"
    private const val THE = "(?:la |le |les |l |une? |cette |ces |mon |ma |mes )?"
    private const val BOTTOM = "(?:(?:tout )?en bas|tout au bas|le plus en bas|du bas)(?: de (?:l ecran|la page))?|(?:au|le) bas de (?:l ecran|la page)"
    private const val LARGE = "en (?:(?:plus |tres )?grand(?: ecran)?|plein ecran|entier|large)"
    private const val NOW = "en cours(?: de lecture)?|en (?:lecture|train de (?:passer|jouer))|qui (?:passe|joue|tourne|est (?:en cours|en train de (?:passer|jouer)|lance|mis|affiche))|(?:qui est )?(?:$BOTTOM)|" +
        "(?:la )?ou (?:il )?y a les paroles(?: (?:etc|et cetera|et tout(?: ca)?))?|(?:de|sur|dans) $PLAYERS|$LARGE"
    private const val INTO = "(?:(?:(?:rentre|entre|va|retourne|reviens|clique|appuie|touche|tape) (?:dans |sur |a |vers )|(?:ouvre|affiche|montre|agrandis|touche|selectionne|choisis) )(?:moi )?)"
    /** Verbes qui touchent ce que l'on nomme, là où il n'y a pas de musique : « clique sur le son » d'une vidéo. */
    private val PRESSES = setOf("clique", "appuie", "touche", "tape", "selectionne", "choisis")
    /** La barre du bas, pour qui ne sait pas comment l'appeler. */
    private const val BAR_BELOW = "(?:petite? )?(?:(?:barre|bande|bandeau|rectangle)(?: (?:noire?|verte?|grise?|rouge|bleue?|marron|de couleur))?(?: (?:qui (?:est|se trouve) )?(?:$BOTTOM))?|(?:truc|partie|zone|chose) (?:qui (?:est|se trouve) )?(?:$BOTTOM))|qui (?:est|se trouve) (?:affichee? )?(?:$BOTTOM)"

    private const val LYRICS = "(?:paroles?|lyrics?)"
    private const val TO_LYRICS = "(?:(?:(?:rentre|entre|va|retourne|clique|appuie|touche|tape|descends|defile|scrolle|passe)(?: (?:sur|dans|a|aux?|vers|voir|jusqu (?:a|aux?)))?|ouvre|affiche|montre|mets|remets|lance|active|agrandis|selectionne|choisis|fais voir|fais moi voir|donne|je veux(?: voir)?)(?: moi)? " +
        "(?:(?:le bouton|l onglet|la carte|la page|la partie|la section|la case) (?:des |de |d )?)?)"
    /** « … où il dit », avant les mots de la chanson. */
    private const val SAYS = "(?:(?:(?:la )?ou|quand|qui|lorsque|des que) (?:(?:il|elle|ca|on|ils|elles|tu|le mec|le gars|la meuf|l artiste) )?(?:dit|dis|disent|chante|chantent|rappe|rappent|fait|commence par|c est)(?: que| qu)?|c est|de|du|d)"
    private const val SEEN = "(?:vois|voit|voie|voies|voir|trouves?|trouver|tombes? sur|tomber sur|arrives? (?:a|au|sur)|arriver (?:a|au|sur)|lis|lise|lises)"
    /** « Jusqu'à », « jusqu'à ce que tu voies », « jusqu'à qu'il voit ». */
    private const val UNTIL = "jusqu (?:a|aux?)(?: ce)?(?: (?:que|qu))?(?: (?:tu|t|il|elle|on))?(?: $SEEN)?"
    private const val ROLL = "(?:defile|fais defiler|scrolle|descends|remonte|monte)(?: (?:la page|l ecran|la liste|(?:dans )?les paroles|vers le (?:bas|haut)|en (?:bas|haut)|plus (?:bas|haut)))*"
    private const val FIND = "(?:cherche|recherche|trouve|retrouve)(?: moi)?"
    private const val START_AT = "(?:va|retourne|avance|saute|passe|mets|remets|lance|relance|demarre|joue|commence|reprends|place)(?: (?:(?:le |la |ce |cette |ma )?(?:$SONG|musique|lecture)))?(?: directement| pile)?"
    private const val AT = "(?:a|aux?|sur|jusqu (?:a|aux?)|a partir (?:de|du)|depuis)"

    /** « Clique sur la parole … » : une phrase de la chanson, et rien d'autre. */
    private val LINE = "(?:$ROLL|va|regarde) $UNTIL $THE$LYRICS (?:$SAYS )?(.+)|$FIND (?:dans les paroles )?(?:la |cette |une )?parole (?:$SAYS )?(.+)|$FIND (.+) dans les paroles|$FIND dans les paroles (.+)|(?:$START_AT|clique|appuie|touche|tape|selectionne|choisis|$ROLL $UNTIL)(?: $AT)? (?:$THE(?:phrase|passage|ligne) )?(.+) dans $THE$LYRICS|$START_AT $AT $THE$LYRICS (?:$SAYS )?(.+)|" +
        "(?:va|mets|remets|lance|relance|demarre|joue|commence|reprends) $THIS(?:$SONG|musique|lecture) a partir (?:de|du) (?!$THE(?:debut|milieu|fin|refrain|\\d+|${Thing.WORDS}|bibliotheque|$PLAYERS)\\b)(.+)|" +
        "(?:$START_AT|clique|appuie|touche)(?: $AT)? $THE(?:(?:moment|passage|partie|endroit|bout|couplet|phrase|ligne|$LYRICS) )?(?:la )?(?:ou|quand) (?:il|elle|ca|on|ils|elles|[a-z]{3,}) (?:dit|dis|disent|chante|chantent|rappe|rappent)(?: que| qu)? (.+)|" +
        "(?:clique|appuie|touche|tape|selectionne|choisis|mets|joue) (?:sur |dans )?$THE(?:parole|(?:paroles|lyrics?)(?! (?:de|du|d) )) (?!(?:des que|quand|lorsque) (?:tu|il|on) (?:le |la |les |l )?$SEEN )(?:$SAYS )?(.+)"
    /** « La phrase … » peut aussi être dans une conversation. */
    private const val PHRASE = "$THE(?:phrase|passage|ligne) (?:$SAYS )?(?!suivante?$|precedente?$|d apres$|d avant$|(?:du |d en )?(?:dessous|dessus|bas|haut|milieu)$|\\d+$)(.+)"
    /** « Dès que tu vois Bottega », avant « clique dessus ». */
    private const val SIGHT = "(?:quand|lorsque|des que|une fois que) (?:tu|il|on) (?:le |la |les |l )?$SEEN $THE(.+)"

    /** « Rentre dans le son », « mets les paroles », « clique sur la parole … ». [s] : toute la phrase. */
    private fun playing(s: String, group: (MatchResult, Int) -> String): Command? {
        val verb = s.substringBefore(' ')
        fun rx(pattern: String) = rule(pattern).find(s)
        /** Le même ordre là où il n'y a pas de musique : un bouton qui porte ces mots. */
        fun button(label: String) = if (verb in PRESSES) Command.Click(label) else null

        // Les paroles du son en cours.
        if (has(s, "(?:$TO_LYRICS|$ROLL $UNTIL )?$THE$LYRICS(?: (?:$NOW|completes?|a l ecran|(?:du|de la|de l|de ce|de cette|de mon|de ma) (?:$SONG|musique)))*|(?:$INTO|(?:mets|lance|joue) )$THIS(?:$SONG|musique)(?: (?:$NOW))* (?:avec|pour (?:voir|avoir|lire)) (?:les |ses )?$LYRICS|(?:rentre|entre|va|clique|appuie) (?:la )?ou (?:il )?y a les paroles"))
            return Command.Lyrics(or = button("paroles"))
        // « Ferme les paroles » : la page d'avant, et non l'écran d'accueil.
        if (has(s, "sors (?:du |des |de (?:la |l |ce |cette )?)(?:$SONG|$PLAYER|$LYRICS)|quitte $THIS$SONG|(?:quitte|ferme|referme|enleve|retire|cache|reduis) $THE(?:$PLAYER|(?:(?:page|carte) des )?$LYRICS)")) return Command.Back
        // Le son en cours, en grand.
        rx("$INTO($THIS)?((?:$SONG|$PLAYER)(?: (?:$NOW))*)")?.takeIf { it.groupValues[1].isNotEmpty() || " " in it.groupValues[2] || regex("lecteur|player").matches(it.groupValues[2]) }
            ?.let { return Command.OpenPlayer(or = button(group(it, 2))) }
        // « Ouvre la musique » ouvre l'application, « rentre dans la musique » plutôt ce qui passe, s'il y en a une.
        rx("$INTO$THIS(musique(?: (?:$NOW))*)")?.let { found ->
            val alone = " " !in found.groupValues[1]
            if (!alone || verb !in setOf("ouvre", "affiche", "montre")) return Command.OpenPlayer(or = button(group(found, 1)) ?: if (alone) Command.OpenApp(MUSIC, inside = true) else null)
        }
        if (has(s, "(?:mets|remets|passe|lance) (?:moi )?$THIS(?:$SONG|musique|$PLAYER) $LARGE")) return Command.OpenPlayer()
        rx("(?:clique|appuie|touche) (?:sur |a )?((?:$BOTTOM))|(?:clique|appuie|touche|tape) sur (?:la |le |ce |l )?($BAR_BELOW)")?.let { return Command.OpenPlayer(or = Command.Click(group(it, 1).ifEmpty { group(it, 2) })) }

        // « Rentre dans le son Bottega » : le lancer, puis l'ouvrir en grand.
        rx("(?:rentre|entre) (?:dans|sur) (?:le |la |l )?((?:son|chanson|morceau|titre|musique) (?:de |d )?(?!de |du |des )(.+))")
            ?.let { return Command.Pick(0, Thing.SONG, listOf(Command.Click(group(it, 1)), Command.OpenPlayer(song = group(it, 2)))) }

        // Une phrase précise de la chanson.
        rx(LINE)?.let { return Command.Lyrics((1 until it.groups.size).firstNotNullOf { i -> group(it, i).ifEmpty { null } }) }
        rx("(?:clique|appuie|touche|tape|selectionne|choisis) (?:sur |dans )?$PHRASE")?.let { return Command.Lyrics(group(it, 1), or = Command.Click(group(it, 1))) }
        rx("(?:(?:$ROLL|va|regarde) $UNTIL|$START_AT $AT) $PHRASE")?.let { return Command.Lyrics(group(it, 1), or = Command.ScrollTo(group(it, 1))) }

        // « Descends jusqu'à … », dans n'importe quelle application.
        rx("(?:$ROLL|va) (?:(?:jusqu(?: en| au| a la| a| tout en)?|tout (?:en|au)) (bas|haut|fin|debut|bout|fond)(?: (?:de|du|d) (?:la |l )?(?:page|liste|ecran))?|jusqu (?:au|a la) (?:tout |toute )?(?:dernier|premier)e?(?: [a-z]+)?)")?.let {
            val up = it.groupValues[1] in setOf("haut", "debut") || it.groupValues[1] !in setOf("bas", "fin", "fond") && verb in setOf("remonte", "monte")
            return Command.Scroll(if (up) Direction.UP else Direction.DOWN, end = true)
        }
        return rx("$ROLL $UNTIL $THE(?:bouton |mot |texte )?(?!y a|il y)(.+)")?.let { Command.ScrollTo(group(it, 1)) }
    }

    // --- « Le troisième son », et le chemin pour y arriver ---

    /** L'appli de musique de l'utilisateur, quand il ne l'a pas nommée. */
    const val MUSIC = "application de musique"
    /** Le libellé de l'onglet qui mène aux playlists. */
    const val LIBRARY = "bibliothèque"

    /** Les applications que l'on nomme volontiers au bout d'une phrase : « … de ma bibliothèque Spotify ». */
    internal const val APPS = "spotif[a-z]*|deezer|soundcloud|apple music|amazon music|youtube music|youtube|you tube|tiktok|tik tok|instagram|insta|facebook|messenger|whatsapp|snapchat|snap|twitter|telegram|discord|netflix|prime video|twitch|gmail|outlook|chrome|pinterest|reddit|vinted|leboncoin|amazon"

    /** « Regarde-moi faire » : il retient les gestes. */
    private const val SHOW = "(?:regarde|observe)(?: moi)?(?: bien)?(?: (?:faire|ce que je fais|comment (?:je fais|je fait|on fait|faire|je m y prends)|et apprends))|observe moi|(?:je (?:vais )?(?:te |t )(?:montre|montrer)|laisse moi te montrer)(?: (?:comment (?:faire|on fait|je fais|ca marche|ca se fait)|une fois|ca))?|apprends (?:de moi|en me regardant|a le faire|ce que je fais)|(?:enregistre|retiens|note) (?:ce que je fais|mes gestes)|fais comme moi"

    private const val ASK_AI = "(?:re)?demande (?:le |la |ca |plutot )?a (?:l ia|lia|l i a|l y a|ia|l intelligence(?: artificielle)?|gemini|claude|google)"

    /** Il s'est trompé : la même demande, cette fois avec l'IA. */
    private const val WRONG = "(?:(?:non|mais non|mais) )*(?:(?:c est|ce n est|c etait|ce n etait) (?:pas (?:du tout )?(?:ca|cela|celui la|celle la|la bonne(?: reponse)?|le bon|bon|juste|exact|correct|vrai|ce que je (?:veux|voulais|t ai demande|demandais))|faux|n importe quoi)|(?:mauvaise|fausse) reponse|tu (?:te trompes|t es trompe|as (?:tout )?faux)|t as (?:tout )?faux|(?:$ASK_AI|reessaie avec l ia|refais le avec l ia|utilise l ia)(?: cette fois| plutot| maintenant)?)"

    private const val PICK_VERB = "(?:clique|clic|appuie|appui|touche|tape|selectionne|choisis|ouvre|lance|joue|mets|met|ecoute|va|passe|regarde|montre|affiche|demarre|rentre|entre|retourne|reviens|prends|essaie)"
    private const val PLACES = "playlist|album|dossier|chaine|conversation|discussion|groupe|salon|serveur|categorie|rubrique|page|onglet"
    /** Verbes qui touchent l'écran. « Mets le premier son de Jul » cherche un artiste, « clique sur le premier son de Jul » non. */
    private val TOUCHES = setOf("clique", "clic", "appuie", "appui", "touche", "tape", "selectionne", "choisis", "ouvre", "va", "rentre", "entre")
    private val MUSICAL = setOf(Thing.SONG, Thing.PLAYLIST, Thing.ALBUM, Thing.ARTIST)

    private fun pick(said: String, original: (String) -> String): Command? {
        val s = said.replace(regex("\\b(?:play|ple|plai|plaie|plait|pre) ?listes?\\b|\\bplay lists?\\b"), "playlist")
        // « Mets ma playlist Akimbo », « ouvre mes titres likés » : on y va, et le premier son lance la suite.
        regex("^($PICK_VERB)(?: moi)?(?: sur| dans)? (?:(ma|la|mes) )?(?:playlists? (?!(?:$APPS)$)(.+)|($LIKED)( .+)?)$").find(s)?.let { found ->
            val (verb, whose, playlist, liked, where) = found.destructured
            val rest = playlist.ifEmpty { liked + where }
            val named = regex("^(.+?)(?: (?:sur|dans|de) (?:$APPS))?$").find(rest)!!.groupValues[1]
            val mine = whose == "ma" || whose == "mes"
            // « La playlist … sur Spotify » peut être celle d'un autre : Spotify la cherchera.
            if ((mine || verb !in TOUCHES && named == rest) && named !in setOf("au hasard", "aleatoire", "en aleatoire"))
                return place("de ma playlist $rest", Thing.SONG, verb, original)?.let { Command.Pick(if (verb in TOUCHES) 0 else 1, Thing.SONG, it.steps) }
        }
        // « Lance le son Bottega de ma playlist Akimbo » : y aller, puis appuyer dessus. « Mets Bottega dans ma playlist », c'est l'y ajouter.
        regex("^($PICK_VERB)(?: moi)?(?: sur| dans)? (?:(?:le |la )?$SONG )?(?!(?:le |la |les |l )?#|(?:le|la|les|mon|ma|mes)\\b)(.+?) (de|qui est dans|dans|sur) ((?:ma playlist|mes $LIKED)\\b.*)$").find(s)?.let { found ->
            val (verb, title, link, where) = found.destructured
            if (Ranks.toDigits(found.value).contains('#') || link == "dans" && verb in setOf("mets", "met", "passe")) return@let
            val steps = place("de $where", Thing.SONG, verb, original)?.steps?.takeIf { it.isNotEmpty() } ?: return@let
            // « Un son de ma playlist Akimbo » : le premier.
            return if (regex("(?:un|une|des|n importe quel(?:le)?)(?: autre)?(?: $SONG)?").matches(title)) Command.Pick(1, Thing.SONG, steps) else Command.Pick(0, Thing.SONG, steps + Command.Click("son " + original(title)))
        }
        val ranked = Ranks.toDigits(s)
        val lead = "(?:($PICK_VERB)(?: moi)?(?: directement)? (?:sur |a |au |dans )?)?(?:(?:le|la|l|les|mon|ma|ton|ta|ce|cette|au) )?"
        val ordinal = regex("^$lead(?:tout |toute )?#(-?\\d+)(?: (${Thing.WORDS}))?(?: (.+))?$").find(ranked)
        val numbered = if (ordinal == null && regex("\\b(?:numero|no)\\b").containsMatchIn(ranked)) regex("^$lead(${Thing.WORDS}) (?:numero|no) (\\d+)(?: (.+))?$").find(Numbers.toDigits(ranked)) else null
        // « Clique sur le son 3 ». « Mets le son 3 », c'est plutôt le volume.
        val counted = if (ordinal == null && numbered == null) regex("^$lead(sons?|chansons?|morceau|titre|musique|video|piste) (\\d{1,2})()$").find(Numbers.toDigits(ranked))?.takeIf { it.groupValues[1].isNotEmpty() && !(it.groupValues[2] == "son" && it.groupValues[1] in setOf("mets", "met", "passe")) } else null
        val found = ordinal ?: numbered ?: counted ?: return null
        val verb = found.groupValues[1]
        val number = found.groupValues[if (ordinal != null) 2 else 3].toIntOrNull() ?: return null
        val thing = Thing.ALL[found.groupValues[if (ordinal != null) 3 else 2]]
        var rest = found.groupValues[4]
        // Il faut au moins savoir quoi compter, ou qu'on demande clairement de toucher quelque chose : « ouvre le troisième ».
        if (thing == null && (verb.isEmpty() || !regex("\\b(?:le|la|l|au) (?:tout |toute )?#").containsMatchIn(ranked))) return null
        val fromEnd = regex("(?:^| )(?:en (?:partant|commencant) (?:du bas|de la fin|par la fin|par le bas)|a partir (?:du bas|de la fin)|en bas)$")
        val rank = if (fromEnd.containsMatchIn(rest)) { rest = rest.replace(fromEnd, ""); -kotlin.math.abs(number) } else number
        if (rank == 0 || rank > MAX_RANK) return null
        // « La première vidéo de Squeezie sur YouTube » : une recherche, puis un clic.
        regex("^(?:de |d )(.+) (?:sur|dans) (youtube|you tube)$").find(rest)?.takeIf { thing == Thing.VIDEO }?.let {
            return Command.Pick(rank, thing, listOf(Command.PlayOn(original(it.groupValues[1]), "youtube")))
        }
        val place = place(rest, thing, verb, original) ?: return null
        return Command.Pick(rank, thing, place.steps, place.of)
    }

    private const val MAX_RANK = 500
    private const val LIKED = "(?:titres?|sons?|musiques?|chansons?|morceaux) (?:que j ai )?(?:likes?|aimes?|aimees?|favoris|favorites|preferes|preferees)"

    /** Où compter : les étapes pour y aller, et [of], ce que les lignes doivent dire. */
    private class Place(val steps: List<Command>, val of: String?)

    /** « De ma playlist Akimbo sur Spotify » : ouvrir Spotify, puis la bibliothèque, puis Akimbo. Null si ce n'est pas un endroit. */
    private fun place(rest: String, thing: Thing?, verb: String, original: (String) -> String): Place? {
        var left = " $rest "
        var app: String? = null
        var library = false
        // « Le dernier mail d'Amazon » vient d'Amazon, « le premier son de Spotify » est dans Spotify.
        val inside = if (thing == Thing.MAIL || thing == Thing.NOTIFICATION) "sur|dans" else "sur|dans|de|d"
        left = left.replace(regex("(?: (?:$inside)(?: (?:(?:l |mon |ma )?(?:application|appli|app)|le|la))?)${if (inside.endsWith("d")) "?" else ""} ($APPS)(?= )")) { app = it.groupValues[1]; "" }
        left = left.replace(regex("(?: (?:de|dans|sur|a|en))?(?: (?:la|ma|ta|sa|cette|mes))? (?:bibliotheque|biblioteque|bibli)(?= )")) { library = true; "" }
        // « De la liste », « à l'écran » : là où l'on est déjà.
        left = left.replace(regex("(?: (?:de|dans|sur|a|d)(?: (?:la|le|l|ma|mon|cette|cet|ce))? (?:liste|page|ecran|playlist|album|appli|application|conversation|discussion)| (?:qui est )?affichee?| (?:que (?:tu vois|je vois|j ai)|qui s affiche|en haut|en partant du haut)) $"), " ")
        val name = left.trim().replace(regex(" +"), " ")
        var goal: String? = null
        var of: String? = null
        var playlist = false
        if (name.isNotEmpty()) {
            val (link, kind, said) = regex("^(de|d|dans|sur) (?:(?:la|le|l|ma|mon|mes|les|ta|ton|cette|ce) )?(?:($PLACES) )?(.+)$").find(name)?.destructured ?: return null
            when {
                regex(LIKED).matches(said) || said == "favoris" || said == "coups de coeur" -> { playlist = true; goal = "titres likés" }
                kind.isNotEmpty() || library || link == "dans" || link == "sur" -> { playlist = kind == "playlist"; goal = original(said) }
                // « Mets le dernier son de Jul » : à l'IA ou à Spotify de savoir lequel c'est. « Clique sur le deuxième son de Jul » : il est à l'écran.
                thing in MUSICAL && verb !in TOUCHES -> return null
                else -> of = original(said)
            }
        }
        val service = app?.let { if (it.startsWith("spotif")) "Spotify" else original(it) }
        val steps = buildList {
            if (service != null) add(Command.OpenApp(service)) else if (playlist || library && thing in MUSICAL) add(Command.OpenApp(MUSIC))
            if (library || playlist && (service == null || service == "Spotify")) add(Command.Click(LIBRARY))
            goal?.let { add(Command.Click(it)) }
        }
        return Place(steps, of)
    }

    private const val TEACHING = "^(?:apprends que |retiens que )?(?:quand|lorsque|si|des que) je (?:te )?dis "

    /** « Quand je dis la zique, ouvre Spotify » apprend un mot ; avec d'autres ordres, c'est une routine. */
    private fun routine(s: String, group: (MatchResult, Int) -> String): Command? {
        val start = TEACHING
        rule("(?:$SHOW) (?:(?:ce qu il faut faire |quoi faire )?(?:quand|lorsque|si|des que) je (?:te )?(?:dis|dirai)|pour la phrase) (.+)").find(s)?.let { return Command.Show(group(it, 1).trim(',', ':', ' ')) }
        val taught = regex("$start(.+?) (?:tu (?:dois |vas )?(?:ouvres?|ouvrir|lances?|lancer)|ca veut dire|c est|je veux dire|ouvre|lance|je parle de) (?:l application |l appli |l app )?(.+)$").find(s)
        // Le premier mot qui ressemble à un ordre commence la liste : « quand je dis bonne nuit, coupe le son » ou « … bonne nuit, volume à zéro ».
        val words = regex(start).find(s)?.let { s.substring(it.value.length).split(' ') } ?: return null
        fun lost(from: Int) = plan(words.drop(from).joinToString(" ")).count { it.command == null }
        fun understood(from: Int) = lost(from) == 0
        fun begins(at: Int) = words[at] in VERBS || words[at] in INFINITIVES || words[at] in NOUNS && understood(at) || words[at] in LEAVE && words.getOrNull(at + 1) in TOWARDS && words[at - 1] !in SUBJECTS
        var first = (1 until words.size).firstOrNull(::begins)
        // « … bonne nuit lampe éteinte et coupe le son » : la liste a commencé plus tôt, par un ordre que Jarvis ne comprend pas.
        if (first != null && words[first - 1] in LINKS) return null
        // « Quand je dis bébé fais-moi plaisir, mets… » : une courte expression incomprise fait encore partie de la phrase à dire.
        if (first != null && !understood(first)) first = (listOf(first) + (first + 2..minOf(first + 4, words.lastIndex)).filter { begins(it) && words[it - 1] !in LINKS }).minBy(::lost)
        if (first != null) {
            val split = regex("$start((?:\\S+ ){${first - 1}}\\S+) (.+)$").find(s)!!
            val name = group(split, 1).trim(',', ':', ' ').replace(regex("(?i)(?:[ ,:]+(?:tu|il|elle|(?:tu|il|elle) (?:doi[st]|va|vas)|alors|ou|où|il faut que tu|je veux que tu|il faut qu['’]il|je veux qu['’]il|jarvis))+$"), "").trim(',', ':', ' ')
            val orders = group(split, 2)
            if (regex("^(?:fais|dis|reponds) (?:quoi|comment)\\b").containsMatchIn(normalize(orders))) return null // Une question, pas une consigne.
            val steps = plan(orders)
            if (name.isNotBlank() && steps.singleOrNull()?.command is Command.Show) return Command.Show(name)
            if (name.isNotBlank() && (steps.size > 1 || steps.single().command !is Command.OpenApp)) return Command.Routine(name, orders)
        }
        return taught?.let { Command.Teach(group(it, 1).trim(',', ' '), group(it, 2)) }
    }

    private fun memory(s: String, group: (MatchResult, Int) -> String): Command? {
        if (has(s, "(?:qu est ce que|que) tu (?:sais|as retenu|te rappelles)(?: (?:sur|de) (?:moi|ma vie))?|que sais tu (?:sur|de) moi|(?:(?:dis |rappelle )?moi )?(?:tout )?ce que tu (?:sais|as retenu)(?: (?:sur|de) moi)?|de quoi tu te (?:souviens|rappelles)|qu est ce que je t ai (?:dit|demande) de retenir")) return Command.Recall
        if (has(s, "oublie (?:absolument )?tout(?: ce que (?:tu sais|tu as retenu|je t ai dit)(?: (?:sur|de) moi)?)?|efface (?:ta |toute ta )memoire")) return Command.Forget(null)
        if (has(s, "(?:retiens|memorise|note|garde|souviens toi)(?: bien)?(?: de)? (?:ca|cela|(?:ta|cette|la) reponse|ce que tu (?:viens de|as) dire?|ce que tu m as (?:dit|repondu))(?: en memoire)?")) return Command.Keep
        regex("^(?:supprime|efface|enleve|oublie|retire) (?:la |ma |cette )?routine (.+)$").find(s)?.let { return Command.Forget(group(it, 1), routine = true) }
        regex("^oublie (?!ca$|cela$|laisse|c est)(?:ce que (?:je t ai dit|tu sais) (?:sur|de|a propos de) |que |qu |l info(?:rmation)? (?:sur|que) )?(.+)$").find(s)?.let { return Command.Forget(group(it, 1)) }
        regex("^(?:retiens|retient|memorise|souviens toi|souvient toi|rappelle toi|n oublie (?:pas|jamais)|note bien)(?: bien)? (?:que |qu |ceci |ca )?(?!de |d )(.+)$").find(s)?.let { return Command.Remember(group(it, 1)) }
        regex("^note que (.+)$").find(s)?.let { return Command.Remember(group(it, 1)) }
        return null
    }

    /** « Rappelle-moi dans dix minutes de sortir le plat », dans un ordre ou dans l'autre. */
    private fun reminder(s: String, u: Utterance, offset: Int): Command? {
        if (has(s, "(?:lis|dis|donne|montre|affiche)?(?: moi)? ?(?:quels sont |j ai quoi comme |c est quoi )?(?:mes |les )rappels|j ai (?:des |quels |quoi comme )?rappels?")) return Command.ReadReminders
        if (has(s, "(?:annule|supprime|efface|enleve|oublie)(?: moi)? (?:tous )?(?:mes |les |le |mon |ce )(?:derniers? )?rappels?")) return Command.CancelReminders
        if (has(s, "(?:qu est ce que |qu |que |quoi que )?tu (?:dois|as|vas)(?: encore)? (?:a )?(?:faire|prevu|de prevu)(?: (?:pour moi|plus tard|tout a l heure|aujourd hui|demain(?: matin| soir)?|ce soir|ce matin|cette nuit))*|(?:qu est ce qui|quoi) (?:est|c est) prevu|qu est ce que tu as (?:de |a )?(?:prevu|faire)(?: .{0,20})?|(?:lis|dis|donne|montre|affiche)(?: moi)? ce (?:que tu (?:dois|as a) faire|qui est prevu)|que dois tu faire(?: .{0,20})?")) return Command.ReadReminders
        regex("^(?:annule|supprime|efface|enleve|oublie|arrete|ne fais (?:pas|plus))(?: moi)? (?:tout )?(?:ce que tu (?:dois|as a|devais|avais a|vas) faire|ce que (?:je t ai|j ai) (?:demande|programme|prevu)|ce qui est (?:prevu|programme)|(?:l |la |le |les |mes |mon |ma |ton |tes )?(?:actions?|ordres?|telechargements?|taches?|programmes?|programmation|demandes?)(?: (?:prevue?s?|programmee?s?))?)(?: (?:de |pour )?(.+))?$").find(s)?.let { said ->
            val time = said.groupValues[1]
            if (time.isEmpty()) return Command.CancelLater()
            (Schedule.moment(time) ?: Schedule.moment("a $time") ?: Schedule.moment(time.replaceFirst(regex("^(demain|ce matin|ce soir) "), "$1 a ")))?.let { return Command.CancelLater(it) }
        }
        val ask = "(?:rappelle moi|rappel moi|rappelles moi|(?:fais|fait) moi penser|previens moi|(?:mets|met|cree|ajoute)(?: moi)? (?:un|1) rappel)"
        if (!regex("^$ask\\b").containsMatchIn(s)) return null
        val digits = Numbers.toDigits(s)
        val unit = "(?:secondes?|minutes?|heures?|h|min)"
        val delay = "dans (?:(?:une |1 )?demi heure|(?:un |1 |3 )?quarts? d heure|\\d+ ?$unit(?: ?(?:et )?(?:\\d+(?: $unit)?|demi(?:es?)?|quart))?)"
        val hour = "(?:(?:ce soir|cet apres midi|ce midi|(?:apres )?demain(?: matin| soir| midi| apres midi)?) )?(?:a|vers) (?:\\d{1,2} ?(?:heures?|h)(?: ?(?:et )?(?:\\d{1,2}|demi(?:es?)?|quart)| moins (?:le quart|\\d+))?|midi|minuit)(?: (?:du soir|du matin|ce soir|(?:apres )?demain(?: matin| soir)?))?"
        val time = "($delay|$hour)"
        val link = "(?:de |d |que |qu |a |pour )"
        val found = regex("^$ask $time(?: $link?(.+))?$").find(digits)?.let { it.groupValues[1] to it.groupValues[2] }
            ?: regex("^$ask $link?(.+?) $time$").find(digits)?.let { it.groupValues[2] to it.groupValues[1] }
        val (at, what) = found ?: ((null as String?) to (regex("^$ask (?:de |d |d avoir a )(.+)$").find(digits)?.groupValues?.get(1) ?: return null))
        // On reprend les mots d'origine, avec leurs accents, quand les chiffres n'y ont rien changé.
        val label = s.indexOf(what).takeIf { it >= 0 && what.isNotBlank() }?.let { u.originalOf(it + offset until it + offset + what.length) } ?: what
        val moment = when {
            at == null -> null
            at.startsWith("dans ") -> Moment.In(duration(at) ?: return null)
            else -> clock(at)?.let { Moment.At(it.hour, it.minute, if ("apres demain" in at) 2 else if ("demain" in at) 1 else 0, sure = regex("matin|soir|midi").containsMatchIn(at)) } ?: return null
        }
        return Command.Remind(label.trim(',', ':', ' '), moment)
    }

    /** La règle doit correspondre à toute la phrase. */
    private fun rule(pattern: String) = rules.getOrPut(pattern) { regex("^(?:$pattern)$") }
    private val rules = java.util.concurrent.ConcurrentHashMap<String, Regex>()
    private fun has(s: String, pattern: String) = rule(pattern).containsMatchIn(s)

    private fun simple(s: String): Command? = when {
        has(s, "stop|arrete|arrete toi|arrete tout|annule|laisse tomber|oublie(?: ca)?|tais toi|silence|chut|c est bon arrete") -> Command.Stop
        has(s, "encore(?: une fois| un peu| plus)?|refais(?: le| la| ca)?|recommence|la meme chose") -> Command.Again
        has(s, "arrete (?:de m ecouter|d ecouter|l ecoute)|dors|va dormir|mets toi en veille|desactive toi|eteins toi|au revoir|bonne nuit") -> Command.Sleep
        has(s, "aide|aide moi|que (?:sais|peux) tu faire|qu est ce que tu (?:sais|peux) faire|tu (?:sais|peux) faire quoi") -> Command.Help
        has(s, "bonjour|salut|coucou|bonsoir|ca va|comment ca va|tu es la|t es la|merci") -> Command.Greeting
        has(s, "(?:allume|active|mets)(?: moi)? (?:la |ma |a )?(?:lampe(?: de poche| du telephone| [a-z]+)?|lente torche|torche|lumiere|flash)") -> Command.Torch(true)
        has(s, "(?:eteins|eteint|etends|coupe|desactive|arrete)(?: moi)? (?:la |ma )?(?:lampe(?: de poche| du telephone| [a-z]+)?|lente torche|torche|lumiere|flash)") -> Command.Torch(false)
        has(s, "(?:monte|augmente|hausse)(?: (?:un peu))?(?: le)? (?:volumet?|son)(?: un peu)?|(?:mets )?plus forte?|(?:mets )?(?:le |la )(?:son|volume|musique) (?:un peu )?plus (?:fort|haut)e?") -> Command.Volume(delta = 2)
        has(s, "(?:baisse|diminue|reduis)(?: (?:un peu))?(?: le)? (?:volumet?|son)(?: un peu)?|(?:mets )?moins forte?|(?:mets )?(?:le |la )(?:son|volume|musique) (?:un peu )?(?:moins (?:fort|haut)e?|plus bas(?:se)?)") -> Command.Volume(delta = -2)
        has(s, "(?:coupe|enleve|desactive)(?: le)? (?:volume|son)|(?:mets(?: toi)?|passe)(?: le telephone| mon telephone)? en (?:silencieux|muet|mode silencieux)|(?:active |mets )?(?:le )?(?:mo[nd]+es? )?silencieux") -> Command.Volume(percent = 0)
        has(s, "(?:(?:mets|monte|augmente|hausse) )?(?:le )?(?:volume|son) (?:a fond|au maximum|au max)") -> Command.Volume(percent = 100)
        has(s, "(?:mets |met )?(?:en )?pause|(?:mets |met )?(?:la musique |la video |le son )?en $PAUSE|(?:arrete|coupe|stoppe)(?: la)? (?:musique|video|chanson|lecture)") -> Command.MediaControl(Media.PAUSE)
        has(s, "(?:reprends|relance|continue|remets|lance|mets|joue)(?: la| de la)? (?:musique|lecture|video|chanson)|lecture|play|reprends") -> Command.MediaControl(Media.PLAY)
        has(s, "(?:passe )?(?:a )?(?:la |le )?(?:chanson|musique|piste|morceau|titre|son)s? suivante?s?|next") -> Command.MediaControl(Media.NEXT)
        has(s, "(?:remets |passe a |mets )?(?:la |le )?(?:chanson|musique|piste|morceau|titre)s? precedente?s?") -> Command.MediaControl(Media.PREVIOUS)
        has(s, "(?:quelle heure|quel heure|qu elle heure|donne moi l heure|il est quelle heure|l heure)(?: (?:est ?(?:ce )?(?:t )?il|il est))?(?: s il te plait)?") -> Command.Time
        has(s, "(?:on est |nous sommes )?(?:quel jour|quelle date|quel jour on est|quel jour sommes nous|quelle est la date|quelle date on est|on est quel jour|donne moi la date)(?: (?:sommes nous|on est|est on))?(?: aujourd hui| ici)?") -> Command.Date
        has(s, "(?:combien|quel est|donne moi|il me reste|il reste).*\\bbatteries?|(?:niveau de )?(?:la )?batterie") -> Command.Battery
        has(s, "(?:va |retourne |retour |reviens )?(?:a |sur )?(?:l )?(?:ecran d )?accueil(?:s|le|les|lir|li|lent)?(?: et)?|ferme (?:l appli|l application|l app|tout)|home") -> Command.Home
        has(s, "retour|reviens|(?:fais |va |reviens |retourne |(?:le )?tourne )(?:en arriere|retour)|page precedente|precedent") -> Command.Back
        has(s, "(?:montre |affiche |ouvre )?(?:moi )?(?:les )?(?:applis|applications|apps) (?:recentes|ouvertes)|multitache") -> Command.Recents
        has(s, "(?:lis|lit|montre|affiche|ouvre|donne)(?: moi)? (?:mes |les )?(?:notifications?|notifs?)|(?:j ai|est ce que j ai) (?:des )?(?:notifications?|notifs?)|(?:mes )?notifications") -> Command.ReadNotifications
        has(s, "(?:ouvre |affiche )?(?:les )?(?:reglages|parametres) rapides") -> Command.QuickSettings
        has(s, "(?:fais |prends |fait )?(?:une )?(?:capture(?: d ecr[a-z]+)?|screenshot|capture de l ecran|screen)") -> Command.Screenshot
        has(s, "(?:verrouille|bloque|eteins)(?: (?:le telephone|l ecran|mon telephone|le tel|mon tel))?") -> Command.Lock
        has(s, "(?:lis|lit|lise|ni)(?: moi)? (?:l ecran|ce qu il y a (?:sur l ecran|a l ecran)|la page|ce qui est ecrit|ca)|qu est ce qu il y a (?:sur l ecran|a l ecran)") -> Command.ReadScreen
        has(s, "(?:prends|prend|fais)(?: moi)? (?:une |la )?photo|prends moi en photo|photo") -> Command.TakePhoto
        has(s, "decroche|des croches?|reponds|repond|(?:reponds|repond) (?:a l appel|au telephone)|accepte l appel") -> Command.AnswerCall
        has(s, "raccroche|raccrocher|a l accroche|refuse l appel|rejette l appel|termine l appel") -> Command.HangUp
        has(s, "(?:active|allume|lance|ouvre|demarre|mets)(?: moi)? (?:la |les |le |ma )?(?:camera|gestes?|controle par gestes?|mode gestes?|commandes? par gestes?|camera pour les gestes)|active les gestes a la camera") -> Command.Gestures(true)
        has(s, "(?:desactive|eteins|eteint|coupe|arrete|ferme)(?: moi)? (?:la |ma )?camera") -> Command.CameraOff
        has(s, "(?:desactive|eteins|eteint|coupe|arrete|ferme)(?: moi)? (?:les |le )?(?:gestes?|controle par gestes?|mode gestes?)") -> Command.Gestures(false)
        has(s, "(?:scrolle|swipe)(?: (?:la page|l ecran|un peu))* (?:vers le haut|en haut|plus haut)") -> Command.Scroll(Direction.UP)
        has(s, "(?:(?:une )?(?:videos?|ideo|l idee|page) )?suivante?s?|(?:passe |mets )?(?:a )?la (?:videos? )?suivante?s?|(?:scrolle|swipe)$SCROLL_END|fais defiler les videos") -> Command.Swipe(Direction.UP)
        has(s, "video precedente|remets la video (?:precedente|d avant)") -> Command.Swipe(Direction.DOWN)
        has(s, "(?:descends?|defile|fais defiler|va|descendre)(?: (?:la page|l ecran))?(?: (?:vers le bas|en bas|plus bas|un peu))?|plus bas|en bas") && s != "va" -> Command.Scroll(Direction.DOWN)
        has(s, "(?:monte|remonte|defile|fais defiler|va|remonter)(?: (?:la page|l ecran))?(?: (?:vers le haut|en haut|plus haut|un peu))?|plus haut|en haut") && s != "va" -> Command.Scroll(Direction.UP)
        has(s, "(?:glisse|balaie|balaye) (?:vers le |en )(?:haut|bas)") -> Command.Swipe(if (s.endsWith("haut")) Direction.UP else Direction.DOWN)
        has(s, "(?:glisse|balaie|balaye|swipe|va) (?:a |vers la )(?:gauche|droite)(?: a hauteur \\d{1,2})?") ->
            Command.Swipe(if ("gauche" in s) Direction.LEFT else Direction.RIGHT, s.substringAfter("hauteur ", "").toIntOrNull())
        has(s, "envoie(?: le| la| le message| ca)?|valide|appuie sur envoyer") -> Command.Click("Envoyer")
        has(s, "(?:(?:appuie|clique|tape) (?:sur )?(?:la touche )?entree|(?:valide|lance) (?:la |ma )?recherche)") -> Command.Enter
        has(s, SHOW) -> Command.Show(null)
        has(s, WRONG) -> Command.AskAi(null)
        else -> settings(s) ?: if (has(s, "(?:ferme|quitte)(?: [a-z0-9]+){0,3}")) Command.Home else null
    }

    private fun settings(s: String): Command? {
        val verb = "(?:ouvre|affiche|active|allume|desactive|eteins|coupe|mets|va dans|va sur|connecte|connecte moi au|lance)(?: moi)? (?:le |la |les |l |en |mes |mon )?(?:reglages?(?: du| de la| de l| de| d)? |parametres?(?: du| de la| de l| de| d)? |mode )?"
        return when {
            has(s, "$verb(?:wifi|wi fi|wiki)") -> Command.OpenSettings(SettingsPage.WIFI)
            has(s, "$verb(?:bluetooth|blue tooth|blou?tou?[a-z]*|blues?|but(?:o|eau| haut[es]?))") -> Command.OpenSettings(SettingsPage.BLUETOOTH)
            has(s, "$verb(?:mode )?avion") -> Command.OpenSettings(SettingsPage.AIRPLANE)
            has(s, "$verb(?:gps|localisation|position)") -> Command.OpenSettings(SettingsPage.LOCATION)
            has(s, "$verb(?:donnees(?: mobiles)?|4g|5g|internet)") -> Command.OpenSettings(SettingsPage.DATA)
            has(s, "(?:$verb)(?:batterie|economie d energie|economiseur de batterie)") -> Command.OpenSettings(SettingsPage.BATTERY)
            has(s, "(?:$verb)(?:luminosite|ecran|affichage)|(?:monte|baisse|augmente|diminue) (?:la |sa |ma )?luminosite") -> Command.OpenSettings(SettingsPage.DISPLAY)
            has(s, "(?:ouvre|affiche|va dans|lance)(?: moi)? (?:les |mes )?(?:reglages|parametres)") -> Command.OpenSettings(SettingsPage.MAIN)
            else -> null
        }
    }

    /** [s] a déjà ses nombres en chiffres. */
    private fun quantities(s: String): Command? {
        // « Monte le son de 20 pour cent » : par rapport à maintenant, en crans d'Android. Un petit nombre compte déjà des crans.
        regex("^(monte|augmente|hausse|baisse|diminue|reduis) (?:un peu )?(?:le )?(?:volume|son) (?:de |d )(\\d+)(?: (?:pour 100|pourcent|crans?))?$").find(s)?.let {
            val many = it.groupValues[2].toInt().coerceIn(1, 100)
            val steps = if (many <= 5) many else (many * 15 + 50) / 100
            return Command.Volume(delta = if (it.groupValues[1] in setOf("baisse", "diminue", "reduis")) -steps else steps)
        }
        // « La chanson 3 », « la saison 2 », « clique sur le son 3 » : rien à voir avec le volume.
        regex("^(?!(?:clique|clic|appuie|touche|tape|selectionne|choisis|ouvre|va|rentre|entre|joue|ecoute|lance|regarde)\\b)(?:.* )?(?:volume|son)(?: \\w+)? (?:a |de )?(\\d+)(?: (?:pour 100|pourcent))?$").find(s)
            ?.let { return Command.Volume(percent = it.groupValues[1].toInt().coerceIn(0, 100)) }

        if (regex("\\b(?:minuteurs?|(?:min|un|men|mun)[ie]teurs?|minute heure|minuterie|compte a rebours|timer|chrono)\\b").containsMatchIn(s)) return duration(s)?.let { Command.Timer(it) }
        val wantsAlarm = regex("\\b(?:reveil|reveille|alarme|reveiller)\\b").containsMatchIn(s)
        if (wantsAlarm) {
            regex("\\bdans \\d").find(s)?.let { return duration(s)?.let { d -> Command.Timer(d) } }
            return clock(s.replace(regex("\\ba (?:cette?|ces) heures?\\b"), "a 7 heures")) // « Sept heures » s'écrit souvent « cette heure ».
        }
        return null
    }

    fun duration(s: String): Int? {
        val hours = regex("(\\d+) ?(?:heures?|h)\\b").find(s)?.groupValues?.get(1)?.toInt() ?: 0
        val minutes = regex("(\\d+) ?(?:minutes?|minut|min|mn)\\b").find(s)?.groupValues?.get(1)?.toInt() ?: 0
        val seconds = regex("(\\d+) ?(?:secondes?|sec)\\b").find(s)?.groupValues?.get(1)?.toInt() ?: 0
        val half = when {
            regex("heures? et demi(?:es?)?").containsMatchIn(s) -> 1800
            regex("minutes? et demi(?:es?)?").containsMatchIn(s) -> 30
            regex("heures? et quart").containsMatchIn(s) -> 900
            regex("(?:une |1 )?demi heure").containsMatchIn(s) -> return 1800
            regex("(?:3|trois) quarts? d heure").containsMatchIn(s) -> return 2700
            regex("quarts? d heure").containsMatchIn(s) -> return 900
            else -> 0
        }
        return (hours * 3600 + minutes * 60 + seconds + half).takeIf { it > 0 }
    }

    internal fun clock(s: String): Command.Alarm? {
        var hour: Int
        var minute = 0
        val m = regex("(\\d{1,2}) ?(?:heures?|h)(?: ?(\\d{1,2}))?\\b").find(s)
        when {
            m != null -> { hour = m.groupValues[1].toInt(); minute = m.groupValues[2].toIntOrNull() ?: 0 }
            regex("\\bmidi\\b").containsMatchIn(s) -> { hour = 12; minute = regex("midi (\\d+)").find(s)?.groupValues?.get(1)?.toInt() ?: 0 }
            regex("\\bminuit\\b").containsMatchIn(s) -> { hour = 0; minute = regex("minuit (\\d+)").find(s)?.groupValues?.get(1)?.toInt() ?: 0 }
            else -> return null
        }
        if (regex("(?:du soir|l apres midi|cet apres midi|ce soir|demain soir|demain apres midi)").containsMatchIn(s) && hour in 1..11) hour += 12
        when {
            regex("moins le quart|moins 1 quart").containsMatchIn(s) -> { hour = (hour + 23) % 24; minute = 45 }
            regex("moins (\\d+)").containsMatchIn(s) -> {
                val less = regex("moins (\\d+)").find(s)!!.groupValues[1].toInt()
                if (less !in 1..59) return null
                hour = (hour + 23) % 24; minute = 60 - less
            }
            regex("et quart").containsMatchIn(s) -> minute = 15
            regex("et demi(?:es?)?").containsMatchIn(s) -> minute = 30
        }
        return if (hour in 0..23 && minute in 0..59) Command.Alarm(hour, minute) else null
    }

    private fun look(s: String, original: String): Command? {
        val sees = regex("(?:qu est ce que tu (?:vois|voit|voix|bois)$|qu est ce que tu vois|que vois tu|tu vois quoi|regarde (?:ca|ce|cette|devant|autour|avec la camera)|c est quoi (?:ca|cet objet|ce truc)|qu est ce que c est (?:que )?(?:ca)?$|decris ce que tu vois|lis ce (?:texte|papier|document|panneau)|qu est ce que je tiens|qu est ce que j ai dans la main)")
        if (!sees.containsMatchIn(s)) return null
        val front = regex("(?:regarde moi|j ai dans la main|je tiens|camera avant|mon visage)").containsMatchIn(s)
        return Command.Look(original, front)
    }

    /** Ce que l'utilisateur veut faire de ce qu'il est en train de montrer. */
    enum class Verdict { DONE, AGAIN, DROP }

    /** « C'est bon, j'ai fini », pendant que Jarvis regarde faire. [called] : on a dit « Jarvis » avant, alors un seul mot suffit. Null pour toute autre phrase. */
    fun verdict(text: String, called: Boolean = false): Verdict? {
        val s = normalize(text).replace(POLITE_END, "")
        val small = "(?:voila|ok|okay|bon|et|euh|ben|bah|alors|oui|la|maintenant|merci|parfait|super)"
        fun said(pattern: String) = has(s, "(?:$small )*(?:$pattern)(?: $small)*")
        return when {
            said("c est (?:bon|fini|termine|tout|ok)(?: (?:c est (?:bon|fini|tout)|j ai fini|pour moi|arrete(?: de regarder)?))?|j ai (?:fini|termine)|fini[st]?|terminee?|terminer|ca y est|arrete de (?:me )?regarder") -> Verdict.DONE
            // Une chanson peut dire « laisse tomber » : tout effacer demande de dire « Jarvis ».
            !called -> null
            said("(?:non )?(?:annule(?: tout| ca)?|laisse tomber|oublie(?: ca| tout))") -> Verdict.DROP
            said("voila|stop|arrete(?: toi| tout)?|ok|fin|(?:enregistre|retiens|garde|sauvegarde|memorise)(?: ca| tout| tout ca)?") -> Verdict.DONE
            said("(?:non )?(?:on )?(?:recommence|reprend|reprends)(?: (?:tout|depuis le debut|au debut|a zero))?|efface(?: tout)?|je me suis trompe") -> Verdict.AGAIN
            else -> null
        }
    }

    /** La phrase choisie pour déclencher quelque chose, telle que l'utilisateur vient de la dire. Null s'il renonce, ou si elle est trop courte. */
    fun trigger(text: String): String? {
        (parse(text) as? Command.Show)?.name?.let { return it }
        val u = Utterance(text)
        val lead = regex("^(?:(?:euh|bah|ben|alors|bon|ok|oui|d accord) )*(?:(?:ce sera |c est )?(?:quand|lorsque|si|des que) je (?:te )?(?:dis|dirai) |(?:la|ma) phrase (?:c est |ce sera |sera |est )?|(?:ce sera|disons|je (?:te )?dirai|je vais (?:te )?dire) )?").find(u.norm)!!.value.length
        val name = if (lead >= u.norm.length) "" else u.originalOf(lead until u.norm.length).trim(',', ':', '.', '!', ' ')
        return name.takeIf { normalize(it).length >= 3 && canTrigger(it) }
    }

    /** Une phrase qui a déjà un sens pendant qu'il travaille ou qu'il pose une question ne peut pas en prendre un autre. */
    fun canTrigger(text: String): Boolean {
        val command = parse(text)
        return !has(normalize(text), "oui|ouais|yes|non|nan|d accord|vas y|confirme|jarvis|euh|bah|ben|alors|bon") && verdict(text, called = true) == null &&
            command != Command.Stop && command != Command.Again && command != Command.Keep && command !is Command.Show && !(command is Command.AskAi && command.question == null)
    }

    /** « oui » → true, « non » → false, autre chose → null. */
    fun yesNo(text: String): Boolean? {
        val s = normalize(text)
        return when {
            regex("\\b(?:non|nan|annule|stop|arrete|pas|surtout pas|laisse tomber|jamais)\\b").containsMatchIn(s) -> false
            regex("^(?:oui|ouais|ouai|yes|ok|okay|d accord|vas y|envoie|envoi|confirme|je confirme|c est bon|valide|bien sur|parfait|exactement|absolument)\\b").containsMatchIn(s) -> true
            else -> null
        }
    }

    /** Sans IA, une question part au moins sur Internet. */
    fun looksLikeQuestion(text: String): Boolean =
        regex("^(?:c est quoi|qui|que|quoi|quel|quelle|quels|quelles|comment|pourquoi|combien|ou est|quand|qu est ce|est ce|donne moi|quelle est|la meteo|meteo|il fait|parle moi|raconte)\\b")
            .containsMatchIn(normalize(text).replace(POLITE, ""))
}
