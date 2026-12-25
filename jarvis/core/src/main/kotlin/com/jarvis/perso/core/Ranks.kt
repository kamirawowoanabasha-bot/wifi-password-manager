package com.jarvis.perso.core

/**
 * Ce que l'on compte à l'écran : « le troisième son », « la dernière vidéo ». Le premier mot est celui que Jarvis emploie.
 * [mark] : ce que ces lignes disent souvent d'elles-mêmes, comme « Playlist » sous un nom.
 * [newestFirst] : le plus récent est en haut, donc « le dernier mail » est le premier de la liste.
 */
enum class Thing(words: String, mark: String? = null, val newestFirst: Boolean = false) {
    SONG("son sons sont song songs titre titres musique musiques chanson chansons morceau morceaux piste pistes track tracks", "titre|chanson|song|track"),
    PLAYLIST("playlist playlists", "playlist"),
    ALBUM("album albums", "album"),
    ARTIST("artiste artistes chanteur chanteuse rappeur rappeuse", "artiste|artist"),
    PODCAST("podcast podcasts episode episodes emission emissions", "podcast|episode"),
    VIDEO("video videos short shorts reel reels film films serie series clip clips live lives", "vues|views|en direct", newestFirst = true),
    MAIL("mail mails email emails courriel courriels", newestFirst = true),
    MESSAGE("message messages conversation conversations discussion discussions sms texto textos chat chats", newestFirst = true),
    NOTIFICATION("notification notifications notif notifs", newestFirst = true),
    PHOTO("photo photos image images selfie selfies capture captures", newestFirst = true),
    POST("publication publications post posts tweet tweets article articles actualite actualites", newestFirst = true),
    COMMENT("commentaire commentaires reponse reponses"),
    PERSON("contact contacts personne personnes ami amis amie amies profil profils compte comptes"),
    RESULT("resultat resultats lien liens site sites"),
    TAB("onglet onglets"),
    ITEM(
        "element elements ligne lignes option options choix truc trucs chose choses produit produits objet objets case cases bouton boutons reglage reglages proposition propositions " +
            "suggestion suggestions application applications appli applis fichier fichiers dossier dossiers document documents chaine chaines salon salons serveur serveurs groupe groupes",
    ),
    ;

    val words: List<String> = words.split(' ')
    internal val mark: Regex? = mark?.let { Regex("\\b(?:$it)\\b") }
    val word: String get() = this.words.first()

    companion object {
        internal val ALL: Map<String, Thing> = entries.flatMap { thing -> thing.words.map { it to thing } }.toMap()

        /** Tous ces mots, en une alternative d'expression régulière. */
        internal val WORDS = ALL.keys.sortedByDescending { it.length }.joinToString("|")
    }
}

/** Sous quels noms un bouton peut être écrit à l'écran. */
object Labels {
    /** Les icônes que l'on décrit au lieu de les nommer. Leur description, écrite pour les lecteurs d'écran, dit autre chose. */
    private val ICONS = listOf(
        "(?:petit )?coeurs?|bouton (?:j aime|like)|like" to "J'aime|Aimer|Like|Ajouter aux favoris|Ajouter aux titres likés",
        "(?:trois |3 )(?:petits )?points|petits points|points de suspension" to "Plus d'options|Autres options|Options|More options|Plus|Menu",
        "(?:petite )?loupe" to "Rechercher|Recherche|Search",
        "(?:petite )?croix" to "Fermer|Close|Ignorer|Effacer",
        "(?:petite )?fleche(?: de retour| en arriere| a gauche| en haut a gauche)?" to "Retour|Revenir en arrière|Précédent|Navigate up|Back",
        "(?:roue(?: crantee| dentee)?|engrenage|rouage)" to "Paramètres|Réglages|Settings",
        "(?:petite )?cloche" to "Notifications|Activité",
        "(?:petit )?micro(?:phone)?" to "Recherche vocale|Message vocal|Micro|Voice search",
        "(?:petit )?avion(?: en papier)?" to "Envoyer|Partager|Messages|Send",
        "(?:petite )?bulle(?: de commentaires?)?" to "Commentaires|Commenter|Comments",
        "bouton (?:play|lecture)|play|triangle|bouton vert" to "Lecture|Lire|Play",
        "(?:lecture |mode )?aleatoire|shuffle|melange" to "Lecture aléatoire|Activer la lecture aléatoire|Aléatoire|Shuffle",
        "(?:petit |bouton )?plus" to "Ajouter|Créer|Nouveau|Plus",
        "(?:petite )?(?:poubelle|corbeille)" to "Supprimer|Corbeille|Delete",
    ).map { (said, shown) -> Regex(said) to shown.split('|') }

    private val KINDS = "^(?:l |le |la |les )?(${Thing.WORDS}|menu|rubrique|page|icone|logo|bouton|texte|application|appli) (?:de |d |du |des )?(.+)$"

    /** « Le son Bottega » peut être écrit « Bottega », et « le cœur », « J'aime » : du plus fidèle au plus lointain. */
    fun namesFor(label: String): List<String> {
        val said = normalize(label)
        val short = regex(KINDS).find(said)?.groupValues?.get(2)
        val icon = ICONS.firstOrNull { (words, _) -> words.matches(said) || short != null && words.matches(short) }?.second.orEmpty()
        return listOfNotNull(label, short?.let { rest -> Utterance(label).let { u -> u.norm.indexOf(rest).takeIf { it >= 0 }?.let { u.originalOf(it until it + rest.length) } } ?: rest }) + icon
    }

    /** Ce qui s'écoute, et se retrouve dans une bibliothèque ou avec une recherche. */
    private val PLAYED = setOf(Thing.SONG, Thing.PLAYLIST, Thing.ALBUM, Thing.ARTIST, Thing.PODCAST)

    private fun thingOf(label: String): Thing? = regex(KINDS).find(normalize(label))?.let { Thing.ALL[it.groupValues[1]] }

    /** « Album Destin » : un album. Null si ce qu'on demande ne s'écoute pas. */
    fun kindOf(label: String): Thing? = thingOf(label)?.takeIf { it in PLAYED }

    /** Ce qu'est la ligne [line], d'après ce qui suit son titre : « Destin · Album · Ninho » est un album. */
    fun kindOf(title: String, line: String): Thing? {
        val rest = normalize(line).substringAfter(normalize(title), "")
        return PLAYED.mapNotNull { thing -> thing.mark?.find(rest)?.let { thing to it.range.first } }.minByOrNull { it.second }?.first
    }

    /** Des boutons que toutes les applications de musique ont. */
    private val COMMON = Regex(
        "(?!titres (?:likes|aimes))(?:mettre |activer |desactiver |voir |tout |toute |la |le |les |l |en |ma |mon |mes |votre |vos )*(?:lecture|lire|play|pause|aleatoire|shuffle|repeter|repetition|suivante?|precedente?|file d attente|paroles|parametres|reglages|profil|compte|historique|" +
            "notifications?|nouveautes|accueil|recherche|rechercher|bibliotheque|favoris|premium|telechargements?|aimer|j aime|menu|options?|plus d options|retour|fermer|annuler|ok|continuer|" +
            "albums?|playlists?|artistes?|titres?|sons?|musiques?|podcasts?|episodes?|minuteur|connexion|appareils?)(?: .{0,12})?|" +
            "(?:ajouter|retirer|supprimer|enlever|telecharger|partager|creer|masquer|afficher|modifier|signaler|activer|desactiver|mettre)(?: .*)?",
    )

    /** Un bouton que l'on trouve dans toutes les applications de musique : la pause, le cœur, les trois points… */
    fun isButton(label: String): Boolean = kindOf(label) == null && namesFor(label).any { COMMON.matches(normalize(it)) }

    /** Le nom d'un son, d'un album, d'une playlist… et non un bouton. [exact] : ce nom a été relevé à l'écran, sans dire de quoi il s'agit. */
    fun isTitle(label: String, exact: Boolean): Boolean = thingOf(label).let { if (it == null) exact && !COMMON.matches(normalize(label)) else it in PLAYED }
}

/** « Troisième », « 3e », « dernier » : un rang, compté depuis la fin s'il est négatif. */
object Ranks {
    private val STEMS = mapOf(
        "unieme" to "un", "deuxieme" to "deux", "troisieme" to "trois", "quatrieme" to "quatre", "cinquieme" to "cinq", "sixieme" to "six", "septieme" to "sept", "huitieme" to "huit",
        "neuvieme" to "neuf", "dixieme" to "dix", "onzieme" to "onze", "douzieme" to "douze", "treizieme" to "treize", "quatorzieme" to "quatorze", "quinzieme" to "quinze", "seizieme" to "seize",
        "vingtieme" to "vingt", "trentieme" to "trente", "quarantieme" to "quarante", "cinquantieme" to "cinquante", "soixantieme" to "soixante", "centieme" to "cent",
    )
    private val FIRST = setOf("premier", "premiere")
    private val SECOND = setOf("second", "seconde")
    private val LAST = setOf("dernier", "derniere")
    private val NUMBERS = setOf("vingt", "vingts", "trente", "quarante", "cinquante", "soixante", "quatre", "cent", "dix")
    private const val SUFFIX = "(?:e|er|ere|re|eme|ieme|nd|nde)"

    /** Écrit les rangs en chiffres : « le vingt et unième son » devient « le #21 son », et « l'avant-dernier » « l #-2 ». */
    fun toDigits(s: String): String {
        val words = s.split(' ')
        val out = mutableListOf<String>()
        var i = 0
        while (i < words.size) {
            val word = words[i]
            val next = words.getOrNull(i + 1)
            when {
                word == "avant" && next in LAST -> { out += "#-2"; i++ }
                word in LAST -> out += "#-1"
                word in FIRST -> out += "#1"
                word in SECOND -> out += "#2"
                regex("\\d+$SUFFIX").matches(word) -> out += "#" + word.takeWhile(Char::isDigit)
                word.all(Char::isDigit) && next != null && regex(SUFFIX).matches(next) -> { out += "#$word"; i++ }
                word in STEMS -> {
                    // « Vingt et unième », « quatre-vingt-dixième » : les mots d'avant font partie du rang.
                    var from = out.size
                    while (from > 0 && (out[from - 1] in NUMBERS || out[from - 1] == "et" && from > 1 && out[from - 2] in NUMBERS)) from--
                    val stem = STEMS.getValue(word)
                    val whole = Numbers.toDigits((out.drop(from) + stem).joinToString(" "))
                    if (whole.all(Char::isDigit)) while (out.size > from) out.removeLast()
                    out += "#" + if (whole.all(Char::isDigit)) whole else Numbers.toDigits(stem)
                }
                else -> out += word
            }
            i++
        }
        return out.joinToString(" ")
    }

    /** « 3ᵉ son », « dernière vidéo »… pour l'afficher. */
    fun describe(rank: Int, thing: Thing?): String {
        val number = when (rank) { 1 -> "1er"; -1 -> "dernier"; -2 -> "avant-dernier"; else -> if (rank > 0) "${rank}e" else "${-rank}e en partant de la fin" }
        val word = thing?.word.orEmpty()
        return "$number ${SHOWN[word] ?: word}".trim()
    }

    private val SHOWN = mapOf("episode" to "épisode", "video" to "vidéo", "resultat" to "résultat", "element" to "élément")
}
