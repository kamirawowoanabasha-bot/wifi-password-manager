package com.jarvis.perso.core

/** Un geste que l'IA a réussi. [moved] : il a changé de page. [row] : la ligne de liste qu'il a touchée, s'il y en avait une. */
class Act(val order: String, val moved: Boolean = false, val row: String? = null)

/** Ce que l'IA a trouvé comment faire, gardé en ordres simples : Jarvis le refait ensuite sans elle. */
object Recipes {
    private const val MAX_STEPS = 15
    private const val MAX_WORDS = 45

    /** Demain, la même demande ne voudra plus dire la même chose. */
    private val MOVING = Regex(
        "\\b(?:(?:avant )?dernier(?:e|s|es)?|nouve(?:au|aux|lle|lles)|recent(?:e|s|es)?|prochaine?s?|suivante?s?|aujourd hui|hier|demain|ce (?:soir|matin|midi|week end|mois)|cet(?:te)? (?:apres midi|semaine|nuit|annee)|" +
            "du (?:jour|moment)|non lue?s?|au hasard|aleatoire|n importe (?:quel(?:le)?|quoi|lequel|laquelle)|une? autre|d autres?)\\b",
    )

    /** On attend une réponse, pas seulement des gestes. */
    private val TELLING = Regex(
        "\\b(?:li[st]|lire|lisez|dis moi|dire si|resume[rz]?|raconte[rz]?|explique[rz]?|combien|quel(?:le)?s?|quoi|qui|pourquoi|comment|est ce que|verifie[rz]?|compare[rz]?|tradui(?:s|re|sez)|decri(?:s|re)|calcule[rz]?|" +
            "ou (?:est|sont|se trouve)|(?:y a t il|il y a)|donne moi|regarde[rz]? s(?:i|il|ils)?|propose[rz]?|conseille[rz]?|recommande[rz]?)\\b",
    )

    /** Chercher dans une application, c'est écrire puis valider. Sinon, on attend une réponse. */
    private val SEEKING = Regex("\\b(?:trouve[rz]?|cherche[rz]?|recherche[rz]?)\\b")

    /** L'IA n'y est pas arrivée, ou pas tout à fait. */
    private val FAILED = Regex("\\b(?:pas|impossible|aucune?|rien|introuvable|refusee?|desolee?|malheureusement|erreur|echoue|echec|sans (?:finir|succes)|n ai pu|bloquee?)\\b")

    /** C'est une réponse que l'on attend, pas des gestes. */
    fun asks(request: String): Boolean = ASKING.containsMatchIn(normalize(request))
    private val ASKING = Regex(
        "^(?:(?:et|puis|alors) )*(?:(?:dis|dites|donne|donnez) moi|li[st]|lisez|resume[rz]?|raconte[rz]?|explique[rz]?|tradui(?:s|re|sez)|decri(?:s|re)|calcule[rz]?|compare[rz]?|combien|quel(?:le)?s?|quoi|qui|quand|pourquoi|comment|" +
            "est ce qu|est ce que|qu est ce|c est quoi|ou (?:est|sont|se trouve)|y a t il|il y a|a quelle)\\b",
    )

    /** L'IA dit elle-même qu'elle n'a pas pu faire [request]. « Il ne pleut pas » répond pourtant bien à une question. */
    fun failed(answer: String, request: String = ""): Boolean = (if (asks(request)) GAVE_UP else FAILED).containsMatchIn(normalize(answer))
    private val GAVE_UP = Regex("^(?:je suis )?(?:desolee?|malheureusement|impossible|je n (?:ai (?:pas|rien) (?:pu|reussi|trouve)|y arrive|arrive)|je ne (?:peux|trouve|vois|parviens|sais|reussis)|j ai fait beaucoup d etapes)\\b")

    /** « Une vidéo », « de la musique », « le mail de la banque » : à l'IA de choisir la ligne, et ce ne sera pas la même la fois d'après. */
    private val VAGUE = Regex("\\b(?:une?|des|du|de la|quelques?|quelque chose|mails?|emails?|messages?|sms|notifications?|commentaires?|photos?|images?|videos?|publications?|posts?|articles?|storys?|stories)\\b")

    /** « La vidéo de Squeezie ». */
    private val OWNER = Regex("\\b(?:de|d|du) (?!(?:la|l|les|mon|ma|mes|son|sa|ses|sur|plus|suite) )(\\w{3,})")

    /** Dépend de ce qui est à l'écran au moment où on le dit. */
    private val HERE = Regex("\\b(?:lui|leur|eux|ca|cela|ce|cet|cette|ces|celui|celle|ceux|celles|ici|la dessus|dessus|dedans)\\b")

    /**
     * Les ordres à garder pour refaire [request] sans l'IA, ou null s'il vaut mieux la lui redemander.
     * [answer] : ce qu'elle a dit en finissant.
     */
    fun learn(request: String, answer: String, acts: List<Act>): String? {
        val asked = CommandParser.bare(request)
        val steps = tidy(acts)
        if (steps.isEmpty() || steps.size > MAX_STEPS || asked.isEmpty() || asked.count { it == ' ' } >= MAX_WORDS) return null
        // « On se voit demain ? » est un message : ses mots ne disent rien de ce qu'il faut faire.
        val frame = steps.mapNotNull { written(it.order) }.map(::normalize).fold(asked) { text, message -> if (message.length > 2) text.replace(message, "") else text }
        if (MOVING.containsMatchIn(frame) || TELLING.containsMatchIn(frame) || SEEKING.containsMatchIn(frame) && steps.last().order != ENTER) return null
        if (answer.length > 240 || answer.trimEnd().endsWith("?") || FAILED.containsMatchIn(normalize(answer))) return null
        if (HERE.containsMatchIn(frame) && (steps.size > 3 || steps.any { it.order.startsWith("ouvre") })) return null
        // Une ligne que la demande ne nomme pas : c'est l'IA qui l'a choisie, sauf si ce n'était qu'un menu sur le chemin.
        val vague = VAGUE.containsMatchIn(frame) || '#' in Ranks.toDigits(frame)
        // « Karim Benali » suffit pour Karim, mais « 24 h avec Squeezie » n'est qu'une de ses vidéos.
        val chosen = steps.filter { act -> act.row != null && !names(asked, act.row, if (vague && normalize(act.row).count { it == ' ' } > 2) 0.75 else 0.0) }
        if (chosen.isNotEmpty() && (vague || steps.last { TOUCH.containsMatchIn(it.order) || it.row != null } in chosen)) return null
        // Un message qu'elle a rédigé elle-même ne se répète pas.
        if (steps.any { act -> written(act.order)?.let { !names(asked, it, 0.7) } == true }) return null
        val orders = steps.joinToString("\n") { it.order }
        // Son nom n'est dans aucun geste : c'est l'IA qui a reconnu la bonne vidéo.
        if (vague && OWNER.findAll(frame).any { !names(normalize(orders), it.groupValues[1], 1.0) }) return null
        if (steps.all { normalize(it.order) == asked } || CommandParser.plan(orders).any { it.command == null }) return null
        return orders
    }

    /** [asked] contient-il les mots de [label] ? Tous, ou au moins cette [part] d'entre eux ; zéro : un seul suffit. */
    private fun names(asked: String, label: String, part: Double): Boolean {
        val said = asked.split(' ').map(::plural)
        val words = normalize(label).split(' ').filter { it.length > 1 && it !in EMPTY && it !in LINKS && it !in WEAK }.map(::plural).distinct()
        val found = words.count { word -> said.any { it == word || word.length > 4 && levenshtein(it, word) <= 1 } }
        return found > 0 && found >= words.size * part
    }

    private fun written(order: String): String? = QUOTED.find(order)?.takeIf { it.groupValues[1].startsWith("écris") }?.groupValues?.get(2)

    /**
     * Sans les détours : une page ouverte puis refermée, une application quittée aussitôt, un défilement qui ne servait qu'à trouver le bouton.
     * [shown] : ces gestes viennent de l'utilisateur, qui a pu vouloir finir en faisant défiler.
     */
    internal fun tidy(acts: List<Act>, shown: Boolean = false): List<Act> {
        val kept = mutableListOf<Act>()
        for (act in acts) {
            val touch = TOUCH.containsMatchIn(act.order)
            val opens = act.order.startsWith("ouvre")
            // Les paroles et leurs phrases se retrouvent sans l'aide de ces glissements, même quand la page du son défile d'un bloc.
            val sung = act.order == LYRICS || act.order.startsWith(LINE)
            if (touch || opens) while (kept.lastOrNull()?.order.let { it in SCROLLS || sung && it in SLIDES }) kept.removeLast()
            val last = kept.lastOrNull()
            when {
                act.order == BACK && last != null && last.moved && opensPage(last.order) -> kept.removeLast()
                // Une autre application aussitôt, ou un texte corrigé.
                opens && last?.order?.startsWith("ouvre") == true || act.order.startsWith("écris") && last?.order?.startsWith("écris") == true -> kept[kept.lastIndex] = act
                // Il s'est perdu, et a rouvert l'application pour recommencer : ce qui n'était que navigation ne compte plus.
                opens && shown && lost(kept, act) -> { while (kept.last().order != act.order) kept.removeLast() }
                else -> kept += act
            }
        }
        val end = kept.takeLastWhile { it.order in SCROLLS }
        if (!shown || end.size > MAX_SCROLLS) repeat(end.size) { kept.removeLast() }
        return kept
    }

    private fun lost(kept: List<Act>, open: Act): Boolean = kept.indexOfLast { it.order == open.order }.let { at ->
        at >= 0 && kept.drop(at + 1).all { it.order in SCROLLS || it.order == BACK || it.moved && opensPage(it.order) }
    }

    /** Les ordres qui refont ce que l'utilisateur vient de montrer, ou null s'il n'y a rien à refaire. */
    fun shown(acts: List<Act>): String? {
        val steps = tidy(acts, shown = true)
        val orders = steps.joinToString("\n") { it.order }
        return orders.takeIf { steps.isNotEmpty() && steps.size <= MAX_SHOWN && CommandParser.plan(orders).none { it.command == null } }
    }

    /** Combien de gestes seraient retenus. */
    fun steps(acts: List<Act>): Int = tidy(acts, shown = true).size

    /** Au-delà, il cherchait quelque chose. */
    private const val MAX_SCROLLS = 3
    const val MAX_SHOWN = 40

    private val TOUCH = Regex("^(?:si besoin, )?(?:clique|coche|décoche|appuie longtemps|$SONG|$LYRICS|$LINE)\\b")
    /** Ce qui ne fait qu'ouvrir une page. */
    private fun opensPage(order: String) = (order.startsWith("clique") || order == SONG || order == LYRICS) && !Safety.needsConfirmation(order)

    /** Les ordres écrits par Jarvis lui-même. */
    const val DOWN = "descends"
    const val UP = "remonte"
    const val BACK = "retour"
    const val HOME = "accueil"
    const val ENTER = "appuie sur entrée"
    const val SONG = "rentre dans le son"
    const val LYRICS = "mets les paroles"
    const val LINE = "appuie sur la parole"
    private val SCROLLS = setOf(DOWN, UP)
    private val SLIDES = setOf("vidéo suivante", "vidéo précédente", "glisse vers le haut", "glisse vers le bas")

    /** Écrit [order] « [label] », en un texte que l'on saura relire. */
    fun quote(order: String, label: String) = "$order « ${label.replace(regex("«[\\s\\h]*|[\\s\\h]*»"), "\"").replace('\n', ' ').trim()} »"

    /**
     * Sous quels noms retrouver un bouton plus tard, du plus simple au plus complet.
     * « Karim Benali, 2 nouveaux messages · il y a 5 min » reste « Karim Benali » : le reste aura changé.
     */
    fun names(label: String): List<String> {
        val parts = label.split(" · ").map(String::trim).filter(String::isNotEmpty)
        val title = (parts.firstOrNull { !PASSING.matches(normalize(it)) } ?: label).replace(COUNT, "")
        val ends = regex("[,.] ").findAll(title).toList()
        val changing = ends.indices.firstOrNull { i -> CHANGES.containsMatchIn(normalize(title.substring(ends[i].range.last + 1, ends.getOrNull(i + 1)?.range?.first ?: title.length))) }
        val stable = if (changing == null) title else title.take(ends[changing].range.first)
        return listOf(stable, title, parts.joinToString(" · ")).map { it.take(80).trim() }.filter(String::isNotEmpty).distinct()
    }

    private val PASSING = Regex("[\\d ]+|\\d+ ?(?:s|sec|min|h|j|sem|mn|k|m)(?: \\d+)?|(?:il y a|a l instant|hier|aujourd hui|vue?|en ligne|non lue?|nouve(?:au|lle)|actife?|epinglee?|telecharge|explicite?)(?: .*)?")
    private val CHANGES = Regex("\\d|\\b(?:il y a|a l instant|hier|aujourd hui|non lue?s?|nouve(?:au|aux|lle|lles)|en ligne|actife?|selectionnee?|onglet|vues?|epinglee?|active|desactive)\\b")
    /** « 1 234 J'aime ». */
    private val COUNT = Regex("(?i)^[\\d\\s\\h.,]+(?:k|m|mille|millions? de)?\\s+(?=(?:j['’]aime|commentaires?|réponses?|partages?|vues?|abonnés?|messages?|notifications?|likes?)\\b)")

    // --- Reconnaître une demande déjà faite ---

    /** Un mot qui compte : son sens, et sa place dans la phrase. */
    private class Token(val sense: String, val range: IntRange)

    private val ALIASES = mapOf("insta" to "instagram", "snap" to "snapchat", "fb" to "facebook", "wathsapp" to "whatsapp", "watsapp" to "whatsapp", "yt" to "youtube", "tel" to "telephone")
    private val LINKS = mapOf("au" to "a", "aux" to "a", "du" to "de", "des" to "de", "d" to "de", "avec" to "de", "dans" to "sur", "en" to "sur")
    private val EMPTY = setOf("le", "la", "les", "l", "un", "une", "mon", "ma", "mes", "ton", "ta", "tes", "moi", "et", "puis", "ensuite", "bien", "juste", "application", "appli", "app")
    private val WEAK = setOf("a", "de", "sur")

    /** Des verbes que l'on dit l'un pour l'autre. */
    private val VERBS = listOf(
        setOf("ouvre", "va", "rentre", "entre", "affiche", "montre", "retourne"), setOf("mets", "joue", "lance", "ecoute", "demarre"), setOf("active", "allume", "mets"),
        setOf("desactive", "eteins", "coupe", "enleve", "arrete"), setOf("supprime", "efface", "enleve"), setOf("envoie", "ecris"), setOf("baisse", "diminue", "reduis"), setOf("monte", "augmente"),
    )

    private fun plural(word: String) = if (word.length > 3) word.trimEnd('s', 'x') else word

    private fun tokens(u: Utterance, bare: String = u.norm, order: Boolean = false): List<Token> {
        var at = u.norm.indexOf(bare).coerceAtLeast(0)
        return bare.split(' ').mapIndexedNotNull { i, word ->
            val range = at until at + word.length
            at += word.length + 1
            // « Va dans la conversation » et « ouvre la conversation ».
            if (word in EMPTY || order && i == 1 && (LINKS[word] ?: word) in WEAK) null
            else Token(if (order && i == 0) CommandParser.verbOf(word) else (LINKS[word] ?: ALIASES[word] ?: word).let(::plural), range)
        }
    }

    private fun request(text: String) = Asked(text).words

    /** Ce que veut dire [text], mot à mot, sans ce qui ne compte pas : à comparer avec [same]. */
    fun sense(text: String): List<String> = request(text).map { it.sense }

    private fun sameVerb(a: String, b: String) = a == b || VERBS.any { a in it && b in it }

    /** La même demande, à quelques mots sans importance près. */
    fun same(a: String, b: String): Boolean = same(sense(a), sense(b))
    fun same(a: List<String>, b: List<String>): Boolean = a.isNotEmpty() && a.size == b.size && sameVerb(a[0], b[0]) && (1 until a.size).all { a[it] == b[it] }

    /** Deux façons de demander la même chose : au moins la moitié des mots qui comptent sont dans les deux. */
    fun alike(a: String, b: String): Boolean {
        fun words(text: String) = request(text).drop(1).map { it.sense }.filterTo(HashSet()) { it !in WEAK }
        val (x, y) = words(a) to words(b)
        return x.isNotEmpty() && y.isNotEmpty() && x.intersect(y).size * 2 >= maxOf(x.size, y.size)
    }

    /**
     * [orders] fait [known]. Et [asked], qui n'en diffère que par un nom ou un message : « écris à Inès sur Insta que je suis en retard » ?
     * Renvoie les ordres avec les nouveaux mots, ou null si la différence n'est pas simplement un nom touché ou un texte écrit.
     */
    fun adapt(known: String, orders: String, asked: String): String? {
        val (first, second) = Asked(known) to Asked(asked)
        val (a, b) = first.words to second.words
        if (a.size < 3 || b.size < 3 || !sameVerb(a[0].sense, b[0].sense)) return null
        // Un message se remplace en entier, même si les deux ont des mots en commun.
        val message = orders.lines().mapNotNull(::written).flatMapTo(HashSet()) { text ->
            val words = tokens(Utterance(text)).map(Token::sense)
            val at = if (words.isEmpty()) -1 else a.map(Token::sense).windowed(words.size).indexOf(words)
            if (at < 0) emptyList() else (at until at + words.size).toList()
        }
        val kept = common(a.mapIndexed { i, word -> if (i in message) "« $i »" else word.sense }, b.map { it.sense })
        // Il faut assez de mots communs pour que ce soit bien la même demande.
        if (kept.drop(1).none { (i, _) -> a[i].sense !in WEAK }) return null
        var lines = orders.lines()
        var changed = 0
        for ((from, to) in kept.zip(kept.drop(1) + (a.size to b.size))) {
            val (old, new) = a.subList(from.first + 1, to.first) to b.subList(from.second + 1, to.second)
            if (old.map(Token::sense) == new.map(Token::sense)) continue
            if (old.isEmpty() || new.isEmpty() || new.first().sense in WEAK && new.size == 1) return null
            val swap = Swap(old.map(Token::sense), first.between(from.first, to.first), second.u.originalOf(new.first().range.first..new.last().range.last), second.between(from.second, to.second), new.size)
            if (from.first + 1 !in message && MOVING.containsMatchIn(normalize(swap.text))) return null
            val next = lines.map { replace(it, swap) ?: return null }
            if (next == lines) return null
            lines = next
            changed++
        }
        return if (changed in 1..3) lines.joinToString("\n") else null
    }

    /** Une demande, et ses mots qui comptent. */
    private class Asked(text: String) {
        val u = Utterance(text)
        private val bare = CommandParser.bare(text)
        val words = tokens(u, bare, order = true)
        /** Tout ce qui est dit entre deux de ses mots, ou jusqu'à la fin. */
        fun between(from: Int, to: Int) = u.originalOf(words[from].range.last + 1..(words.getOrNull(to)?.range?.first ?: (u.norm.indexOf(bare).coerceAtLeast(0) + bare.length)) - 1)
    }

    /** Des mots de la demande connue, [old], dits [was], à changer : [text], tel qu'il a été dit, pour un message ; [name], sans « le » ni « ma », pour un bouton. */
    private class Swap(val old: List<String>, val was: String, val name: String, val text: String, val size: Int)

    /** Les mots communs aux deux demandes, dans l'ordre. Les verbes, déjà comparés, ouvrent la marche. */
    private fun common(a: List<String>, b: List<String>): List<Pair<Int, Int>> {
        val best = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed())
            best[i][j] = if (a[i] == b[j]) best[i + 1][j + 1] + 1 else maxOf(best[i + 1][j], best[i][j + 1])
        val pairs = mutableListOf(0 to 0)
        var (i, j) = 1 to 1
        while (i < a.size && j < b.size) when {
            a[i] == b[j] -> { pairs += i to j; i++; j++ }
            best[i + 1][j] >= best[i][j + 1] -> i++
            else -> j++
        }
        // Un « de » ou un « sur » isolé entre deux différences n'est un point commun que par hasard.
        return pairs.filterIndexed { n, (x, y) -> n == 0 || a[x] !in WEAK || pairs[n - 1] == (x - 1 to y - 1) || pairs.getOrNull(n + 1) == (x + 1 to y + 1) }
    }

    private val QUOTED = Regex("^([^«»]+?)\\s*«\\s*([^«»]+?)\\s*»$")

    /** [line], une fois ces mots changés. Telle quelle si elle n'en parle pas, null si elle ne peut pas servir pour un autre. */
    private fun replace(line: String, swap: Swap): String? {
        val (order, label) = QUOTED.find(line)?.destructured ?: return within(line, swap.old, swap.name) ?: line
        val said = tokens(Utterance(label)).map(Token::sense)
        val at = said.windowed(swap.old.size).indexOf(swap.old)
        return when {
            at < 0 -> line
            // Une autre application n'a pas les mêmes boutons.
            order.startsWith("ouvre") -> null
            order.startsWith("écris") -> if (normalize(swap.was) == normalize(label)) quote(order, swap.text) else within(label, swap.old, swap.name)?.let { quote(order, it) }
            // Un bouton porte un nom court.
            swap.size > 6 -> null
            // « Karim Benali » était son nom complet : pour l'autre, on n'a que ce qui vient d'être dit.
            at == 0 -> quote(order, swap.name)
            else -> within(label, swap.old, swap.name)?.let { quote(order, it) }
        }
    }

    private fun within(text: String, old: List<String>, new: String): String? {
        val u = Utterance(text)
        val words = tokens(u)
        val at = words.map(Token::sense).windowed(old.size).indexOf(old).takeIf { it >= 0 } ?: return null
        return u.original.replaceFirst(u.originalOf(words[at].range.first..words[at + old.size - 1].range.last), new)
    }
}
