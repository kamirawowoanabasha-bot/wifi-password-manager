package com.jarvis.perso.core

/** Reconnaît une question déjà posée, même dite un peu autrement, et sait lesquelles méritent qu'on garde la réponse. */
object Questions {
    private val LEAD = Regex(
        "^(?:(?:dis moi|dit moi|moi|est ce que tu (?:sais|connais|peux me dire)|tu (?:sais|connais|peux me dire)|peux tu me dire|sais tu|je (?:veux|voudrais) savoir|j aimerais savoir|j ai une question|rappelle moi|donne moi|et|euh|alors|au fait) )+",
    )

    /** Ce que l'on veut savoir. « C'est quoi », « explique-moi » et « parle-moi de » demandent la même chose. */
    private val KINDS = listOf(
        "pourquoi" to Regex("\\bpourquoi\\b|\\bpour quelles? raisons?\\b|\\bcomment ca se fait\\b"),
        "quand" to Regex("\\bquand\\b|\\b(?:quelle|quel) (?:annee|date|jour|siecle|epoque)\\b"),
        "combien" to Regex("\\bcombien\\b"),
        "comment" to Regex("\\bcomment\\b"),
        "qui" to Regex("^(?:c est |c etait )?qui\\b|\\b(?:c est|c etait) qui$"),
        "ou" to Regex("^(?:c est )?ou (?:est|sont|se|c est|j|on|vit|habite|il|elle)\\b|\\bc est ou$|\\bdans quel(?:le)? (?:pays|ville|region|continent|ocean|mer)\\b"),
        "quoi" to Regex("\\b(?:quoi|quel|quelle|quels|quelles|lequel|laquelle|definition|definis)\\b|\\bqu (?:est ce|appelle|signifie)|\\bque (?:signifie|veut dire|veulent dire|sont|font)\\b|^(?:explique|parle)\\b"),
        "si" to Regex("^est ce qu(?:e)?\\b|\\b(?:est|sont|ont|peut|peuvent|existe|faut|y a|a) (?:t )?(?:il|elle|ils|elles|on)\\b"),
    )

    /** La réponse serait fausse demain, ou ailleurs. */
    private val PASSING = Regex(
        "\\b(?:meteo|(?:quel )?temps (?:fait|fera|qu il|va)|(?:il )?(?:fait|fera) (?:chaud|froid|beau|combien)|temperature|pluie|pleut|pleuvoir|neige|heure|aujourd hui|demain|hier|ce (?:soir|matin|midi|week end|mois)|cet(?:te)? (?:semaine|annee|nuit|apres midi|ete|hiver)|" +
            "maintenant|en ce moment|actuel(?:s|le|les|lement)?|en direct|scores?|matchs?|resultats?|actus?|actualites?|infos?|news|trafic|bouchons?|embouteillages?|bourse|bitcoin|taux|cours (?:de|du|d)|ouvert(?:e|s|es)?|ferme(?:e|s|es)?|horaires?|" +
            "prochaine?s?|recent(?:e|s|es)?|batterie|notifications?|messages?|mails?|sms|rappels?|ecran|photos?|camera|ici|autour|pres (?:de|d ici)|a cote|programme|tele|grevess?|alertes?)\\b",
    )

    /** Vrai aujourd'hui, sans doute plus l'an prochain. */
    private val DATED = Regex(
        "\\b(?:prix|coute|coutent|cout|vaut|valent|dernier(?:e|s|es)?|nouve(?:au|aux|lle|lles)|meilleure?s?|record|president|presidente|ministre|roi|reine|maire|pape|champion(?:ne|s)?|entraineur|pdg|patron|age|salaire|fortune|" +
            "population|habitants|abonnes|sorti(?:e|s|es)?|sort|sortira|version|classement|top|celebre|populaire|connu|joue|joueurs?|equipe|telephone|iphone|galaxy|application|appli|loi|smic|retraite|impots?)\\b",
    )

    /** À lui d'inventer ou de choisir, chaque fois autrement. */
    private val CREATIVE = Regex("\\b(?:raconte|blague|devinette|histoires? (?:drole|pour)|idees?|invente|ecris|redige|propose|conseille|conseils?|recommande|chante|poeme|rap|imagine|surprends|recette|joue avec|jouer)\\b")

    /** Ne se comprend qu'avec ce qui a été dit juste avant, ou ne concerne que l'utilisateur. */
    private val TIED = Regex("\\b(?:il|elle|ils|elles|ca|cela|celui|celle|ceux|celles|lui|leur|leurs|sa|ses|autre|aussi|encore|mon|ma|mes|moi|je|j|me|m|mien|mienne|notre|nos|nous|on|tu|toi|ton|ta|tes|te|t|vous)\\b")

    /** « Y a-t-il », « est-ce qu'il y a », « ça veut dire » : ces mots-là ne renvoient à rien. */
    private val EMPTY_TURNS = Regex("^(?:explique|parle) moi\\b|\\b(?:il y a|y a t il|y a il|faut il|il faut|existe t il|il existe|est il vrai|pleut il|(?:est ce que )?ca (?:veut dire|signifie|sert|marche|existe)|comment ca|on (?:dit|appelle|ecrit|prononce|fait|peut|doit)|dit on|appelle t on|s il te plait)\\b")

    private val SMALL = setOf(
        "le", "la", "les", "l", "un", "une", "des", "du", "de", "d", "au", "aux", "a", "en", "et", "ou", "y", "s", "se", "c", "ce", "cet", "cette", "ces", "qu", "que", "qui", "quoi", "quel", "quelle", "quels", "quelles", "lequel", "laquelle",
        "est", "sont", "etait", "etaient", "etre", "ete", "ont", "avait", "fait", "font", "pourquoi", "comment", "combien", "quand", "t", "il", "elle", "ils", "elles", "on", "ca", "dit", "dire", "veut", "veulent", "signifie", "signification", "definition",
        "definis", "explique", "expliquer", "parle", "parler", "moi", "exactement", "vraiment", "donc", "alors", "annee", "date", "bien", "sur", "dans", "avec", "pour", "par", "quelle", "raison", "appelle", "nom", "chose", "truc", "peux", "tu", "me", "m", "phrase", "phrases",
    )

    private fun bare(text: String) = CommandParser.bare(text).replace(LEAD, "")

    /** Les mots qui comptent, dans l'ordre, précédés de ce qu'on veut savoir. Null si ce n'est pas une question, ou si elle ne se suffit pas. */
    fun key(text: String): String? {
        val asked = bare(text)
        val kind = KINDS.firstOrNull { it.second.containsMatchIn(asked) }?.first ?: return null
        if (CREATIVE.containsMatchIn(asked) || TIED.containsMatchIn(asked.replace(EMPTY_TURNS, ""))) return null
        val words = asked.split(' ').filter { it !in SMALL }.map { if (it.length > 3) it.trimEnd('s', 'x') else it }
        return if (words.isEmpty() || words.size > 14) null else "$kind ${words.joinToString(" ")}"
    }

    /** La météo, l'heure, un score : inutile de s'en souvenir. */
    fun passing(text: String): Boolean = PASSING.containsMatchIn(bare(text))

    /** « Qui était le premier président ? » : le passé ne change plus. */
    private val PAST = Regex("\\b(?:etai(?:t|ent)|a ete|ont ete|fut|furent|avai(?:t|ent)|premier|premiere|siecle|en \\d{3,4}|(?:a|ont) (?:invente|decouvert|cree|fonde|ecrit|peint|gagne|construit))\\b")

    /** Une question de culture générale, dont la réponse ne bougera pas. */
    fun lasting(text: String): Boolean = !passing(text) && bare(text).let { !DATED.containsMatchIn(it) || PAST.containsMatchIn(it) }

    /** « Je ne sais pas », « aujourd'hui, il fait beau » : rien à garder. */
    private val UNSURE = Regex(
        "\\b(?:je ne (?:sais|peux|trouve|connais|comprends|vois|suis) pas|je n (?:ai|arrive) pas|desolee?|aujourd hui|en ce moment|actuellement|hier|demain|cette semaine|ce (?:soir|matin)|dis moi|dis m en|precise)\\b",
    )

    /** Ce qu'il faut garder d'une réponse, sans la question qui la termine parfois. Null si elle n'apprend rien. */
    fun worth(answer: String): String? = answer.trim().replace(regex("(?<=[.!…])\\s+[^.!?…]*\\?$"), "")
        .takeIf { it.length in 1..700 && !it.endsWith("?") && !UNSURE.containsMatchIn(normalize(it)) }
}

/** Ce que l'utilisateur a dit de lui, et que Jarvis retrouve sans l'IA. */
object Facts {
    private val PERSONAL = Regex("\\b(?:mon|ma|mes|je|j|moi|notre|nos|m)\\b")
    private val ASKING = Regex("\\b(?:ou|quand|comment|combien|qui|quoi|quel|quelle|quels|quelles|que|qu|rappelle|dis|sais|souviens|connais|retenu)\\b")
    private val WHERE = Regex("\\bou\\b|\\bquel(?:le)? (?:endroit|etage|rue|parking|place|ville|adresse)\\b")
    private val PLACE = Regex("\\b(?:a|au|aux|dans|sur|sous|chez|devant|derriere|pres|rue|avenue|parking|place|garee?|numero|etage)\\b")
    private val NAME = Regex("\\bcomment (?:il |elle )?s appelle|\\b(?:nom|prenom)\\b|\\bqui (?:est|c est)\\b")
    private val NAMED = Regex("\\b(?:appelle|nom|prenom|est|c est)\\b")
    private val WHEN = Regex("\\bquand\\b|\\bquel(?:le)? (?:jour|heure|date)\\b")
    private val TIME = Regex("\\d|\\b(?:lundi|mardi|mercredi|jeudi|vendredi|samedi|dimanche|janvier|fevrier|mars|avril|mai|juin|juillet|aout|septembre|octobre|novembre|decembre|matin|soir|midi|minuit|heures?|demain|semaine|mois)\\b")
    private val COUNT = Regex("\\bcombien\\b|\\bquel age\\b")
    private val NUMBER = Regex("\\d|\\b(?:deux|trois|quatre|cinq|six|sept|huit|neuf|dix|onze|douze|vingt|trente|quarante|cinquante|soixante|cent)\\b")
    private val SMALL = setOf(
        "que", "qui", "quoi", "mon", "mes", "ton", "tes", "son", "ses", "les", "des", "une", "est", "sont", "suis", "etait", "pour", "dans", "avec", "sur", "elle", "lui", "nos", "notre", "ete", "ai", "as", "deja",
        "quand", "comment", "combien", "quel", "quelle", "quels", "quelles", "appelle", "appelles", "appellent", "nom", "prenom", "dis", "moi", "dit", "sais", "souviens", "souvient", "rappelle", "rappelles", "retenu", "connais", "deja", "heure", "jour", "date", "age",
        "mis", "mise", "gare", "garee", "garer", "range", "rangee", "laisse", "laissee", "pose", "posee", "trouve", "trouvent", "situe", "endroit", "place", "c", "ce", "adresse", "fait", "faire", "avais", "avait", "donne", "parle", "truc", "chose",
    )

    private fun plural(word: String) = if (word.length > 3) word.trimEnd('s', 'x') else word
    private fun words(text: String) = normalize(text).split(' ').filter { it.length > 2 && it !in SMALL }.map(::plural)

    /** Les souvenirs qui répondent à [question], ou rien si ce n'est pas certain. */
    fun answering(question: String, facts: List<String>): List<String> {
        val asked = CommandParser.bare(question)
        if (!ASKING.containsMatchIn(asked) || asked.count { it == ' ' } > 14) return emptyList()
        val wanted = words(asked)
        if (wanted.isEmpty()) return emptyList()
        fun names(text: String) = regex("(?<=.)\\b\\p{Lu}\\p{L}+").findAll(text).map { plural(normalize(it.value)) }
        return facts.filter { fact ->
            val said = words(fact)
            val told = normalize(fact)
            wanted.all { w -> said.any { it == w || w.length > 4 && levenshtein(it, w) <= 1 } } &&
                // « C'est quoi une voiture ? » ne parle pas de la sienne ; « qui est Karim ? », si.
                (PERSONAL.containsMatchIn(asked) || (names(question) + names(fact)).any { it in wanted }) &&
                (!WHERE.containsMatchIn(asked) || PLACE.containsMatchIn(told)) && (!NAME.containsMatchIn(asked) || NAMED.containsMatchIn(told)) &&
                (!WHEN.containsMatchIn(asked) || TIME.containsMatchIn(told)) && (!COUNT.containsMatchIn(asked) || NUMBER.containsMatchIn(told))
        }.takeIf { it.size <= 3 }.orEmpty()
    }

    /** Ce que l'IA veut noter vient-il bien de l'utilisateur ? Un texte piégé, lu à l'écran, ne doit pas s'inviter dans la mémoire. */
    fun told(request: String, fact: String): Boolean {
        val said = normalize(request).split(' ').map(::plural)
        val noted = words(fact).distinct()
        return noted.isNotEmpty() && noted.count { w -> said.any { it == w || w.length > 4 && levenshtein(it, w) <= 2 } } * 4 >= noted.size * 3
    }

    /** « Ma voiture est au troisième sous-sol » remplace « ma voiture est au deuxième sous-sol », mais pas « ma voiture est une Clio ». */
    fun replaces(new: String, old: String): Boolean {
        val (a, b) = subject(new) to subject(old)
        if (a == null || b == null || a.first != b.first) return false
        val place = { rest: String -> regex("^(?:garee? |rangee?s? |restee? )?(?:a|au|aux|dans|sur|sous|chez|devant|derriere|pres|niveau|place|parking|rue|avenue|boulevard|impasse|chemin|en face|en bas|en haut)\\b").containsMatchIn(rest) }
        return place(a.second) && place(b.second) || regex("^(?:j habite|je travaille|je vis)$").matches(a.first) || !place(a.second) && !place(b.second) && similarity(new, old) >= 0.75
    }

    /** « Ma voiture », puis ce qu'on en dit. */
    private fun subject(fact: String): Pair<String, String>? = normalize(fact).let { text ->
        regex("^(j habite|je travaille|je vis) (.+)$").find(text) ?: regex("^(.{2,40}?) (?:est|sont|s appelle(?:nt)?|c est|se trouve(?:nt)?) (.+)$").find(text)
    }?.let { it.groupValues[1] to it.groupValues[2] }

    /** « Ma voiture est au deuxième sous-sol » devient « ta voiture est au deuxième sous-sol », pour le lui redire. */
    fun toYou(fact: String): String {
        var text = fact.trim().trimEnd('.')
        fun swap(from: String, to: String) { text = text.replace(regex("(?i)(?<![\\p{L}\\p{N}])$from"), to) }
        swap("je m['’]", "tu t'"); swap("je me ", "tu te ")
        text = text.replace(regex("(?i)(?<![\\p{L}\\p{N}])(?:j['’]|je )(n['’]|ne )?(\\p{L}+)")) { found ->
            val (no, verb) = found.destructured
            val yours = when (val v = verb.lowercase()) { "ai" -> "as"; "suis" -> "es"; "vais" -> "vas"; else -> if (v.endsWith("e")) "${v}s" else v }
            "tu $no$yours"
        }
        text = text.replace(regex("tu t['’](\\p{L}+e)(?!\\p{L})"), "tu t'$1s")
        for ((mine, yours) in YOURS) swap("$mine(?![\\p{L}\\p{N}])", yours)
        return text.replaceFirstChar { if (regex("^(?:\\p{Lu}\\p{Ll}+)").find(text)?.value?.lowercase() in STARTS) it.lowercase() else it.toString() }
    }

    private val YOURS = listOf("mon" to "ton", "ma" to "ta", "mes" to "tes", "moi" to "toi", "me" to "te", "notre" to "votre", "nos" to "vos", "mien" to "tien", "mienne" to "tienne")
    private val STARTS = setOf("ta", "ton", "tes", "votre", "vos", "tu", "le", "la", "les", "un", "une", "il", "elle", "ils", "elles", "mon", "ma", "mes")
}

/**
 * Une réponse de l'IA, avec ce qu'elle y a glissé pour Jarvis.
 * [question] : sa réponse vaudra toujours. [request] : la demande corrigée, si l'oreille l'avait mal écrite. [facts] : ce qu'elle a appris de l'utilisateur.
 */
class Reply(val said: String, val question: String? = null, val request: String? = null, val facts: List<String> = emptyList()) {
    companion object {
        /** À ajouter aux consignes de l'IA. */
        val RULES = """
            Tout à la fin de ta réponse, tu peux ajouter une ligne pour la mémoire de Jarvis. Elle n'est pas lue à voix haute, et le plus souvent il n'en faut pas :
            « RETENIR : » suivi de la question complète telle que tu l'as comprise, seulement si c'est une question de culture générale dont la réponse sera encore juste dans plusieurs années.
            « NOTER : » suivi d'une phrase courte à la première personne, seulement si l'utilisateur vient lui-même de t'apprendre quelque chose de durable sur lui (un proche, un goût, une allergie, une habitude). Jamais un code, un mot de passe, ni ce que tu as lu à l'écran.
            « COMPRIS : » suivi de la demande corrigée, seulement si sa transcription était fausse.
        """.trimIndent()

        private val MARK = Regex("(?:^|(?<=\\s))[\\p{Ps}\\p{Pi}\"*-]*\\s*(RETENIR|NOTER|COMPRIS)\\s*:\\s*")

        fun read(text: String): Reply {
            val marks = MARK.findAll(text).toList()
            if (marks.isEmpty()) return Reply(text.trim())
            var question: String? = null
            var request: String? = null
            val facts = mutableListOf<String>()
            marks.forEachIndexed { i, mark ->
                val body = text.substring(mark.range.last + 1, marks.getOrNull(i + 1)?.range?.first ?: text.length).lines().first().trim().trim('«', '»', '"', '*', ')', ']', ' ').take(300)
                if (body.isNotEmpty()) when (mark.groupValues[1]) { "RETENIR" -> question = body; "COMPRIS" -> request = body; else -> facts += body }
            }
            return Reply(text.substring(0, marks.first().range.first).trim().ifEmpty { if (facts.isEmpty()) "C'est fait." else "C'est noté." }, question, request, facts)
        }
    }
}
