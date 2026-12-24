package com.jarvis.perso.core

/** Comprend les ordres courants en français. Renvoie null quand il faut passer la main à l'IA. */
object CommandParser {
    private val POLITE = Regex("^(?:(?:s il te plait|s il vous plait|stp|est ce que tu peux|est ce que tu pourrais|tu peux|peux tu|tu pourrais|pourrais tu|je veux que tu|je voudrais que tu|j aimerais que tu|alors|et|euh|bon|ok|(?:dis|dit)(?! (?:a|au) )|hey|he|maintenant|vas y) )+")
    private val REQUEST = Regex("^(?:est ce que tu (?:peux|pourrais)|tu (?:peux|pourrais)|peux tu|pourrais tu|je (?:veux|voudrais) que tu) ")
    private val POLITE_END = Regex("(?: (?:s il te plait|s il vous plait|stp|merci|jarvis|jarvi|jarvie))+$")

    /** Pour chaque verbe d'ordre, les formes que l'on dit ou que la transcription écrit à sa place. */
    private val INFINITIVES = mapOf(
        "ouvrir" to "ouvre", "lancer" to "lance", "mettre" to "mets", "envoyer" to "envoie", "appeler" to "appelle", "cliquer" to "clique", "appuyer" to "appuie",
        "chercher" to "cherche", "rechercher" to "recherche", "ecrire" to "ecris", "lire" to "lis", "allumer" to "allume", "eteindre" to "eteins", "aller" to "va",
        "repondre" to "reponds", "activer" to "active", "desactiver" to "desactive", "baisser" to "baisse", "monter" to "monte", "remonter" to "remonte",
        "augmenter" to "augmente", "diminuer" to "diminue", "descendre" to "descends", "regarder" to "regarde", "prendre" to "prends", "scroller" to "scrolle",
        "passer" to "passe", "retourner" to "retourne", "revenir" to "reviens", "fermer" to "ferme", "couper" to "coupe", "jouer" to "joue", "montrer" to "montre",
        "afficher" to "affiche", "verrouiller" to "verrouille", "raccrocher" to "raccroche", "decrocher" to "decroche", "arreter" to "arrete", "faire" to "fais",
        "swiper" to "swipe", "quitter" to "quitte", "reprendre" to "reprends", "ecouter" to "ecoute", "supprimer" to "supprime", "ajouter" to "ajoute", "valider" to "valide",
    )
    private val SCROLL_FORMS = listOf("scroll", "scrolls", "scrol", "scrole", "scroles", "scrolles", "scrollez", "sroll", "skroll", "skrol", "scrool", "scrollait", "scrolla", "swroll", "srolle", "scoll", "scrolling")
    /** « Réveillez-moi », « amenez-moi » : la petite oreille vouvoie souvent. */
    private val POLITE_FORMS = mapOf(
        "reveillez" to "reveille", "rappelez" to "rappelle", "emmenez" to "emmene", "amenez" to "amene", "raccrochez" to "raccroche", "decrochez" to "decroche", "verrouillez" to "verrouille",
        "retenez" to "retiens", "arretez" to "arrete", "regardez" to "regarde", "faites" to "fais", "remettez" to "remets", "augmentez" to "augmente", "diminuez" to "diminue",
        "remontez" to "remonte", "revenez" to "reviens", "validez" to "valide", "affichez" to "affiche", "montrez" to "montre", "desactivez" to "desactive", "ecrivez" to "ecris",
        "raccrochait" to "raccroche", "raccroches" to "raccroche", "decroches" to "decroche", "decrochait" to "decroche",
    )
    private val OTHER_FORMS = mapOf(
        "ouvres" to "ouvre", "ouvrez" to "ouvre", "ouvrit" to "ouvre", "ouvrira" to "ouvre", "ouvrirait" to "ouvre", "lances" to "lance", "lancez" to "lance",
        "met" to "mets", "mettez" to "mets", "mais" to "mets", "envoies" to "envoie", "envoi" to "envoie", "envoyez" to "envoie", "appelles" to "appelle", "appelez" to "appelle",
        "cliques" to "clique", "cliquez" to "clique", "appuies" to "appuie", "appuyez" to "appuie", "cherches" to "cherche", "cherchez" to "cherche",
        "lit" to "lis", "lisez" to "lis", "allumes" to "allume", "allumez" to "allume", "eteint" to "eteins", "etait" to "eteins", "etais" to "eteins", "etend" to "eteins", "etends" to "eteins", "eteignez" to "eteins", "vas" to "va", "allez" to "va",
        "besse" to "baisse", "couvre" to "ouvre", "couvres" to "ouvre", "couvrir" to "ouvre", "baisses" to "baisse", "baissez" to "baisse", "montes" to "monte", "montez" to "monte", "descend" to "descends", "descendez" to "descends",
        "prend" to "prends", "prenez" to "prends", "passes" to "passe", "passez" to "passe", "retournes" to "retourne", "retournez" to "retourne",
        "fermes" to "ferme", "coupes" to "coupe", "joues" to "joue", "actives" to "active", "activez" to "active", "fait" to "fais", "quittes" to "quitte",
    ) + SCROLL_FORMS.associateWith { "scrolle" } + POLITE_FORMS
    private val VERBS = INFINITIVES.values.toSet() + OTHER_FORMS.keys - setOf("mais", "fait") + setOf("dis", "defile", "swipe", "emmene", "navigue", "trouve", "tape")

    /** Verbes assez clairs pour commencer un nouvel ordre sans « et » ni pause : « ouvre Discord scrolle ». */
    private val BARE = VERBS - setOf("dis", "fais", "faites", "tape", "ajoute", "supprime", "regarde", "regardez", "trouve", "passe", "passes", "passez", "montes", "joues", "coupes")
    private val LINKS = setOf("et", "puis", "ensuite", "apres")
    /** Ordres sans verbe : « volume à fond ». */
    private val NOUNS = setOf("volume", "son", "minuteur", "minuterie", "timer", "reveil", "alarme", "capture", "screenshot", "pause", "accueil", "musique", "chanson", "video")
    private const val PAUSE = "(?:pau[a-z]*|peaux?|pots?|poux|pose|poste?|prose|brose)"
    private const val SCROLL_END = "(?: (?:la page|l ecran|le fil|un peu|un coup|vers le bas|en bas|plus bas|dedans|dessus))*"

    /** « WhatsApp à » est souvent transcrit d'une drôle de façon par le modèle de voix. */
    private val HEARD_WHATSAPP = Regex("(?:\\b(?:de |sur )?(?:whatsappa|watsappa|ouate ?sapa|où happe à|ou happe à|au[ -]dessap{1,2}a|au tsap{1,2}a))\\b", RegexOption.IGNORE_CASE)

    fun parse(text: String): Command? = read(text) ?: Slips.fix(text)?.let(::read)

    private fun read(text: String): Command? {
        val u = Utterance(text.replace(HEARD_WHATSAPP, "WhatsApp à"))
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
        (INFINITIVES[first] ?: OTHER_FORMS[first])?.let { verb ->
            return read(if (first.length == s.length) verb else "$verb ${u.originalOf(start + first.length + 1 until end)}")
        }

        // Les messages passent avant tout : leur texte peut contenir n'importe quel mot.
        message(s, ::group)?.let { return it }
        rx("(?:ecris|ecrit|tape|saisis|saisi) (?!un |une |le |a )(.+)")?.let { return Command.TypeText(group(it, 1)) }

        routine(s, ::group)?.let { return it }
        memory(s, ::group)?.let { return it }
        reminder(s, u, start)?.let { return it }

        simple(s)?.let { return it }
        quantities(Numbers.toDigits(s))?.let { return it }

        rx("(?:appelle|appel|appeler|telephone a|telephoner a|passe un appel a|compose le) (?:moi )?(.+)")?.let { return Command.Call(group(it, 1)) }
        rx("(?:mets|met|joue|lance|lis|ecoute|cherche|recherche)(?: moi)? (?:la video |la musique |la chanson |le son |une video de |des videos de |de la musique de )?(.+?) (?:sur|dans) (youtube|spotify|deezer|youtube music)")
            ?.let { return Command.PlayOn(group(it, 1), it.groupValues[2]) }
        rx("(?:emmene moi|amene moi|en memoire|et mene moi|en mene moi|conduis moi|guide moi|navigue|itineraire|va|on va|l itineraire|donne moi l itineraire)(?: (?:pour aller|vers|jusqu|pour))? (?:a la|a l|a|au|aux|chez|vers|jusqu a) (.+)")
            ?.let { return Command.Navigate(group(it, 1)) }
        rx("(?:cherche|recherche|google|fais une recherche sur|trouve)(?: moi)? (.+?)(?: (?:sur|dans) (?:internet|google|le web|chrome))?")
            ?.let { return Command.WebSearch(group(it, 1)) }
        rx("(?:clique|clic|appuie|appui|touche|tape|selectionne|choisis) (?:sur |a )?(?:le bouton |la touche |l onglet |le |la |l |les )?(.+)")
            ?.let { return Command.Click(group(it, 1)) }
        rx("(?:ouvre|ouvrir|ouvres|ouvert|lance|lancer|demarre|va sur|va dans|affiche)(?: moi)? (?:l application |l appli |l app |application |le |la |les |l |mon |ma |mes )?(.+)")
            ?.let { return openApp(group(it, 1)) }
        return look(s, u.original)
    }

    /**
     * Découpe une demande en ordres : « ouvre Discord, scrolle et ouvre mon Gmail » en donne trois.
     * On garde le découpage qui laisse le moins de morceaux incompris, puis le plus détaillé.
     */
    fun plan(text: String): List<Step> {
        val clean = text.replace(HEARD_WHATSAPP, "WhatsApp à").trim()
        val words = regex("[\\p{L}\\p{M}\\p{N}]+").findAll(clean).map { Word(normalize(it.value), it.range.first, it.range.last + 1) }.toList()
        if (words.isEmpty()) return listOf(Step(clean, null))
        // « Quand je dis… » se comprend en entier ou pas du tout : la suite n'est pas à faire maintenant.
        if (regex(TEACHING).containsMatchIn(words.joinToString(" ") { it.norm }.replace(POLITE, ""))) return listOf(step(clean))
        val cuts = cuts(clean, words)
        val best = arrayOfNulls<List<Step>>(words.size)

        fun from(start: Int): List<Step> = best[start] ?: run {
            val after = cuts.filter { it.end > start }
            val candidates = mutableListOf<List<Step>>()
            fun segment(end: Int) = step(clean.substring(words[start].from, words[end - 1].to))

            val whole = segment(words.size)
            // Le texte d'un message peut contenir « et ouvre… » : il va toujours jusqu'au bout. De même pour une routine ou une chose à retenir.
            val message = takesTheRest(whole.command)
            if (message || after.none { it.kind == Kind.ORDER } || whole.command is Command.TypeText) candidates += listOf(whole)
            if (!message) for (cut in after) {
                val head = segment(cut.end)
                val sendsText = head.command is Command.TypeText
                if (!takesTheRest(head.command) || head.command is Command.Remind && cut.kind == Kind.ORDER) {
                    val tail = from(cut.next)
                    val follows = tail.first().command
                    val allowed = when {
                        sendsText -> tail.size == 1 && follows == Command.Click("Envoyer")
                        cut.kind == Kind.ORDER -> true
                        else -> head.command != null && !takesAnyText(head.command) && follows != null
                    }
                    if (allowed) candidates += listOf(head) + tail
                }
                if (cut.kind == Kind.ORDER) break
            }
            candidates.minWith(compareBy({ steps -> steps.count { it.command == null } }, { -it.size })).also { best[start] = it }
        }
        return inContext(from(0))
    }

    private class Word(val norm: String, val from: Int, val to: Int)
    private enum class Kind { ORDER, PAUSE, BARE }

    /** Coupure possible : l'ordre précédent s'arrête avant le mot [end], le suivant commence au mot [next]. */
    private class Cut(val end: Int, val next: Int, val kind: Kind)

    private fun cuts(text: String, words: List<Word>): List<Cut> = buildList {
        val lead = POLITE.find(words.joinToString(" ") { it.norm })?.value?.count { it == ' ' } ?: 0
        val infinitives = words.getOrNull(lead)?.norm in INFINITIVES
        fun isVerb(i: Int) = words[i].norm in VERBS || infinitives && words[i].norm in INFINITIVES
        var i = maxOf(1, lead + 1)
        while (i < words.size) {
            val pause = regex("[,;.!?:…]").containsMatchIn(text.substring(words[i - 1].to, words[i].from))
            var next = i
            while (next < words.size && words[next].norm in LINKS) next++
            val linked = next > i
            if (linked && words.getOrNull(next)?.norm == "ca") next++
            if ((linked || pause) && words.getOrNull(next)?.norm == "tu") next++
            if (next >= words.size) break
            when {
                (linked || pause) && isVerb(next) -> add(Cut(i, next, Kind.ORDER))
                linked || pause -> add(Cut(i, next, Kind.PAUSE))
                words[i].norm in BARE -> add(Cut(i, i, Kind.BARE))
            }
            i = maxOf(next, i) + 1
        }
    }

    /** Ce qui suit « Jarvis » a bien l'air d'une demande. */
    fun looksLikeOrder(text: String): Boolean {
        val n = normalize(text)
        return n.isNotEmpty() && (REQUEST.containsMatchIn(n) || looksLikeQuestion(text) || isOrder(text))
    }

    fun isOrder(text: String): Boolean = plan(text).first().command != null

    private fun takesTheRest(command: Command?) = command is Command.SendMessage || command is Command.Routine || command is Command.Teach || command is Command.Remember ||
        command is Command.Remind && command.at != null

    private fun takesAnyText(command: Command?) = command is Command.WebSearch || command is Command.PlayOn || command is Command.Navigate || command is Command.Call || command is Command.Click

    private fun step(text: String): Step {
        val again = regex("^(.+?) (\\d+|plusieurs|quelques) fois$").find(Numbers.toDigits(normalize(text)))
        if (again != null) {
            val command = parse(again.groupValues[1])
            if (command is Command.Swipe || command is Command.Scroll || command is Command.MediaControl || command == Command.Back)
                return Step(text, command, (again.groupValues[2].toIntOrNull() ?: 3).coerceIn(1, 20))
        }
        return Step(text, parse(text))
    }

    /** Un ordre prend parfois son sens de l'application ouverte juste avant : « ouvre YouTube et cherche… ». */
    private fun inContext(steps: List<Step>): List<Step> {
        val result = mutableListOf<Step>()
        for (step in steps) {
            val app = (result.lastOrNull()?.command as? Command.OpenApp)?.name?.let(::normalize)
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

    private val SERVICES = setOf("youtube", "spotify", "deezer", "youtube music")
    private val BROWSERS = setOf("chrome", "google", "google chrome", "internet", "navigateur", "firefox", "opera", "edge", "brave", "samsung internet")

    private fun openApp(name: String): Command? {
        val n = normalize(name)
        // « ouvre WhatsApp dans la conversation de Paul » demande de l'IA.
        return if (n.split(' ').size > 4) null else Command.OpenApp(name)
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

    private const val TEACHING = "^(?:apprends que |retiens que )?(?:quand|lorsque|si|des que) je (?:te )?dis "

    /** « Quand je dis la zique, ouvre Spotify » apprend un mot ; avec d'autres ordres, c'est une routine. */
    private fun routine(s: String, group: (MatchResult, Int) -> String): Command? {
        val start = TEACHING
        val taught = regex("$start(.+?) (?:tu (?:dois |vas )?(?:ouvres?|ouvrir|lances?|lancer)|ca veut dire|c est|je veux dire|ouvre|lance|je parle de) (?:l application |l appli |l app )?(.+)$").find(s)
        // Le premier mot qui ressemble à un ordre commence la liste : « quand je dis bonne nuit, coupe le son » ou « … bonne nuit, volume à zéro ».
        val words = regex(start).find(s)?.let { s.substring(it.value.length).split(' ') } ?: return null
        fun understood(from: Int) = plan(words.drop(from).joinToString(" ")).all { it.command != null }
        val first = (1 until words.size).firstOrNull { words[it] in VERBS || words[it] in INFINITIVES || words[it] in NOUNS && understood(it) }
        // « … bonne nuit lampe éteinte et coupe le son » : la liste a commencé plus tôt, par un ordre que Jarvis ne comprend pas.
        if (first != null && words[first - 1] in LINKS) return null
        if (first != null) {
            val split = regex("$start((?:\\S+ ){${first - 1}}\\S+) (.+)$").find(s)!!
            val name = group(split, 1).trim(',', ':', ' ').replace(regex("(?i) (?:tu|tu dois|tu vas|alors|il faut que tu|je veux que tu)$"), "").trim(',', ':', ' ')
            val orders = group(split, 2)
            if (regex("^(?:fais|dis|reponds) (?:quoi|comment)\\b").containsMatchIn(normalize(orders))) return null // Une question, pas une consigne.
            val steps = plan(orders)
            if (name.isNotBlank() && (steps.size > 1 || steps.single().command !is Command.OpenApp)) return Command.Routine(name, orders)
        }
        return taught?.let { Command.Teach(group(it, 1).trim(',', ' '), group(it, 2)) }
    }

    private fun memory(s: String, group: (MatchResult, Int) -> String): Command? {
        if (has(s, "(?:qu est ce que|que) tu (?:sais|as retenu|te rappelles)(?: (?:sur|de) (?:moi|ma vie))?|que sais tu (?:sur|de) moi|(?:(?:dis |rappelle )?moi )?(?:tout )?ce que tu (?:sais|as retenu)(?: (?:sur|de) moi)?|de quoi tu te (?:souviens|rappelles)|qu est ce que je t ai (?:dit|demande) de retenir")) return Command.Recall
        if (has(s, "oublie (?:absolument )?tout(?: ce que (?:tu sais|tu as retenu|je t ai dit)(?: (?:sur|de) moi)?)?|efface (?:ta |toute ta )memoire")) return Command.Forget(null)
        regex("^oublie (?!ca$|cela$|laisse|c est)(?:ce que (?:je t ai dit|tu sais) (?:sur|de|a propos de) |que |qu |l info(?:rmation)? (?:sur|que) )?(.+)$").find(s)?.let { return Command.Forget(group(it, 1)) }
        regex("^(?:retiens|retient|memorise|souviens toi|souvient toi|rappelle toi|n oublie (?:pas|jamais)|note bien)(?: bien)? (?:que |qu |ceci |ca )?(?!de |d )(.+)$").find(s)?.let { return Command.Remember(group(it, 1)) }
        regex("^note que (.+)$").find(s)?.let { return Command.Remember(group(it, 1)) }
        return null
    }

    /** « Rappelle-moi dans dix minutes de sortir le plat », dans un ordre ou dans l'autre. */
    private fun reminder(s: String, u: Utterance, offset: Int): Command? {
        if (has(s, "(?:lis|dis|donne|montre|affiche)?(?: moi)? ?(?:quels sont |j ai quoi comme |c est quoi )?(?:mes |les )rappels|j ai (?:des |quels |quoi comme )?rappels?")) return Command.ReadReminders
        if (has(s, "(?:annule|supprime|efface|enleve|oublie)(?: moi)? (?:tous )?(?:mes |les |le |mon |ce )(?:derniers? )?rappels?")) return Command.CancelReminders
        val ask = "(?:rappelle moi|rappel moi|rappelles moi|(?:fais|fait) moi penser|previens moi|(?:mets|met|cree|ajoute)(?: moi)? (?:un|1) rappel)"
        if (!regex("^$ask\\b").containsMatchIn(s)) return null
        val digits = Numbers.toDigits(s)
        val unit = "(?:secondes?|minutes?|heures?|h|min)"
        val delay = "dans (?:(?:une |1 )?demi heure|(?:un |1 |3 )?quarts? d heure|\\d+ $unit(?: (?:et )?(?:\\d+(?: $unit)?|demie?|quart))?)"
        val hour = "(?:(?:ce soir|cet apres midi|ce midi|(?:apres )?demain(?: matin| soir| midi| apres midi)?) )?(?:a|vers) (?:\\d{1,2} ?(?:heures?|h)(?: (?:et )?(?:\\d{1,2}|demie?|quart)| moins (?:le quart|\\d+))?|midi|minuit)(?: (?:du soir|du matin|ce soir|(?:apres )?demain(?: matin| soir)?))?"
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
        has(s, "(?:monte|augmente|hausse)(?: (?:un peu))?(?: le)? (?:volumet?|son)(?: un peu)?|plus fort|mets plus fort") -> Command.Volume(delta = 2)
        has(s, "(?:baisse|diminue|reduis)(?: (?:un peu))?(?: le)? (?:volumet?|son)(?: un peu)?|moins fort|mets moins fort") -> Command.Volume(delta = -2)
        has(s, "(?:coupe|enleve|desactive)(?: le)? (?:volume|son)|(?:mets(?: toi)?|passe)(?: le telephone| mon telephone)? en (?:silencieux|muet|mode silencieux)|(?:active |mets )?(?:le )?(?:mo[nd]+es? )?silencieux") -> Command.Volume(percent = 0)
        has(s, "(?:mets )?(?:le )?(?:volume|son) (?:a fond|au maximum|au max)") -> Command.Volume(percent = 100)
        has(s, "(?:mets |met )?(?:en )?pause|(?:mets |met )?(?:la musique |la video |le son )?en $PAUSE|(?:arrete|coupe|stoppe)(?: la)? (?:musique|video|chanson|lecture)") -> Command.MediaControl(Media.PAUSE)
        has(s, "(?:reprends|relance|continue|remets|lance|mets|joue)(?: la| de la)? (?:musique|lecture|video|chanson)|lecture|play|reprends") -> Command.MediaControl(Media.PLAY)
        has(s, "(?:chanson|musique|piste|morceau|titre|son) suivante?|(?:passe )?(?:a )?(?:la |le )?(?:chanson|musique|piste|morceau|titre) suivante?|next") -> Command.MediaControl(Media.NEXT)
        has(s, "(?:remets |passe a |mets )?(?:la |le )?(?:chanson|musique|piste|morceau|titre) precedente?") -> Command.MediaControl(Media.PREVIOUS)
        has(s, "(?:quelle heure|quel heure|qu elle heure|donne moi l heure|il est quelle heure|l heure)(?: (?:est ?(?:ce )?(?:t )?il|il est))?(?: s il te plait)?") -> Command.Time
        has(s, "(?:on est |nous sommes )?(?:quel jour|quelle date|quel jour on est|quel jour sommes nous|quelle est la date|quelle date on est|on est quel jour|donne moi la date)(?: (?:sommes nous|on est|est on))?(?: aujourd hui| ici)?") -> Command.Date
        has(s, "(?:combien|quel est|donne moi|il me reste|il reste).*\\bbatteries?|(?:niveau de )?(?:la )?batterie") -> Command.Battery
        has(s, "(?:va |retourne |retour |reviens )?(?:a |sur )?(?:l )?(?:ecran d )?accueil|ferme (?:l appli|l application|l app|tout)|home") -> Command.Home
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
        has(s, "(?:video |page )?suivante?|(?:passe |mets )?(?:a )?la (?:video )?suivante|(?:scrolle|swipe)$SCROLL_END|fais defiler les videos") -> Command.Swipe(Direction.UP)
        has(s, "video precedente|remets la video (?:precedente|d avant)") -> Command.Swipe(Direction.DOWN)
        has(s, "(?:descends?|defile|fais defiler|va|descendre)(?: (?:la page|l ecran))?(?: (?:vers le bas|en bas|plus bas|un peu))?|plus bas|en bas") && s != "va" -> Command.Scroll(Direction.DOWN)
        has(s, "(?:monte|remonte|defile|fais defiler|va|remonter)(?: (?:la page|l ecran))?(?: (?:vers le haut|en haut|plus haut|un peu))?|plus haut|en haut") && s != "va" -> Command.Scroll(Direction.UP)
        has(s, "(?:glisse|balaie|balaye|swipe|va) (?:a |vers la )gauche") -> Command.Swipe(Direction.LEFT)
        has(s, "(?:glisse|balaie|balaye|swipe|va) (?:a |vers la )droite") -> Command.Swipe(Direction.RIGHT)
        has(s, "envoie(?: le| la| le message| ca)?|valide|appuie sur envoyer") -> Command.Click("Envoyer")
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
        regex("(?:volume|son)(?: \\w+)? (?:a |de )?(\\d+)(?: (?:pour 100|pourcent))?$").find(s)
            ?.let { return Command.Volume(percent = it.groupValues[1].toInt().coerceIn(0, 100)) }

        if (regex("\\b(?:minuteurs?|uniteur|minute heure|minuterie|compte a rebours|timer|chrono)\\b").containsMatchIn(s)) return duration(s)?.let { Command.Timer(it) }
        val wantsAlarm = regex("\\b(?:reveil|reveille|alarme|reveiller)\\b").containsMatchIn(s)
        if (wantsAlarm) {
            regex("\\bdans \\d").find(s)?.let { return duration(s)?.let { d -> Command.Timer(d) } }
            return clock(s)
        }
        return null
    }

    fun duration(s: String): Int? {
        val hours = regex("(\\d+) ?(?:heures?|h)\\b").find(s)?.groupValues?.get(1)?.toInt() ?: 0
        val minutes = regex("(\\d+) ?(?:minutes?|minut|min|mn)\\b").find(s)?.groupValues?.get(1)?.toInt() ?: 0
        val seconds = regex("(\\d+) ?(?:secondes?|sec)\\b").find(s)?.groupValues?.get(1)?.toInt() ?: 0
        val half = when {
            regex("heures? et demie?").containsMatchIn(s) -> 1800
            regex("minutes? et demie?").containsMatchIn(s) -> 30
            regex("heures? et quart").containsMatchIn(s) -> 900
            regex("(?:une |1 )?demi heure").containsMatchIn(s) -> return 1800
            regex("(?:3|trois) quarts? d heure").containsMatchIn(s) -> return 2700
            regex("quarts? d heure").containsMatchIn(s) -> return 900
            else -> 0
        }
        return (hours * 3600 + minutes * 60 + seconds + half).takeIf { it > 0 }
    }

    private fun clock(s: String): Command.Alarm? {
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
            regex("et demie?").containsMatchIn(s) -> minute = 30
        }
        return if (hour in 0..23 && minute in 0..59) Command.Alarm(hour, minute) else null
    }

    private fun look(s: String, original: String): Command? {
        val sees = regex("(?:qu est ce que tu vois|que vois tu|tu vois quoi|regarde (?:ca|ce|cette|devant|autour|avec la camera)|c est quoi (?:ca|cet objet|ce truc)|qu est ce que c est (?:que )?(?:ca)?$|decris ce que tu vois|lis ce (?:texte|papier|document|panneau)|qu est ce que je tiens|qu est ce que j ai dans la main)")
        if (!sees.containsMatchIn(s)) return null
        val front = regex("(?:regarde moi|j ai dans la main|je tiens|camera avant|mon visage)").containsMatchIn(s)
        return Command.Look(original, front)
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
