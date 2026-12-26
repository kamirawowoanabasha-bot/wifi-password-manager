package com.jarvis.perso.core

/** Ce que montre une page du Play Store, d'après ses textes et ses boutons, en français ou en anglais. */
object Market {
    enum class Page {
        /** Le bouton « Installer » est là. */
        READY,
        /** Elle est déjà sur le téléphone. */
        OWNED,
        /** Le téléchargement a commencé, ou attend son tour. */
        COMING,
        /** Le bouton montre un prix. */
        PAID,
        /** Pas encore sortie : on peut seulement s'inscrire. */
        SOON,
        /** Pas pour ce téléphone, ou plus dans le magasin. */
        REFUSED,
        OFFLINE,
        /** Aucun compte Google n'est connecté. */
        ACCOUNT,
        /** Le téléphone est plein. */
        FULL,
        /** Une question avant de commencer, à laquelle on peut répondre « Ignorer » : souvent, ajouter un moyen de paiement. */
        ASIDE,
        /** Il propose d'attendre le Wi-Fi. */
        WIFI,
        /** Un mot de passe, un doigt, ou l'accord d'un parent : ce n'est pas à Jarvis de répondre. */
        SECRET,
    }

    /** Un texte de la page. [button] : on peut appuyer dessus. [chosen] : c'est une option déjà cochée. [field] : on y écrit. */
    data class Line(val text: String, val button: Boolean, val chosen: Boolean = false, val field: Boolean = false)

    /** [at] : la ligne sur laquelle appuyer, ou -1. [detail] : le prix, ou ce que dit la page. */
    data class Sight(val page: Page, val at: Int = -1, val detail: String = "")

    private val INSTALL = Regex("(?:installer|install)(?! (?:sur|plus|aussi|a distance|depuis|des|les|d autres|automatiquement|on|more|from|other)\\b)(?: .{0,60})?")
    private val OPEN = Regex("(?:ouvrir|open|jouer|play|lancer|mettre a jour|update|desinstaller|uninstall)(?: maintenant| now)?")
    private val CANCEL = Regex("annuler|cancel|annuler le telechargement|cancel download")
    private val PROGRESS = Regex("en attente(?: .*)?|pending(?: .*)?|telechargement(?: en (?:cours|attente))?|downloading(?: .*)?|installation(?: en cours)?|installing(?: .*)?")
    private val PERCENT = Regex("(?:^|\\s)\\d{1,3}\\s?%(?:$|\\s)")
    private val PRICE = Regex("\\d{1,4}[.,]\\d{2}\\s?(?:€|EUR|\\$|£|CHF|DH|MAD|DA|DT)|(?:€|\\$|£|US\\$|CA\\$)\\s?\\d{1,4}[.,]\\d{2}")
    private val SOON = Regex("(?:s inscrire|m inscrire|se preinscrire|preinscription|s inscrire a l avance|s inscrire en avance|preregister|pre register|pre registration)(?: .{0,30})?")
    private val REFUSED = Regex("\\b(?:(?:n est|n est donc) (?:pas|plus) (?:compatible|disponible)|pas compatible|pas disponible (?:dans|sur|pour)|isn t (?:available|compatible)|not (?:available|compatible)|introuvable|not found)\\b")
    private val OFFLINE = Regex("\\b(?:hors connexion|hors ligne|(?:pas de|aucune) connexion|verifiez votre connexion|no (?:internet )?connection|you re offline|check your connection)\\b")
    private val ACCOUNT = Regex("(?:se connecter|connectez vous|connexion|sign in|ajouter un compte|add account)(?: .{0,60})?")
    private val FULL = Regex("\\b(?:espace(?: de stockage)?(?: disponible)? insuffisant|pas assez d espace|liberez de l espace|liberer de l espace|not enough (?:storage|space)|insufficient storage|free up space)\\b")
    private val SETUP = Regex("\\b(?:configuration (?:de votre |de ton |du )?compte|configurer (?:votre |ton )?compte|account setup|(?:setting|set) up your account)\\b")
    private val PAYING = Regex("\\b(?:(?:mode|moyen)s? de paiement|payment methods?)\\b")
    private val SKIP = Regex("ignorer|skip|passer|plus tard|not now|pas maintenant|non merci|no thanks")
    private val NEXT = Regex("continuer|continue|suivant|next")
    private val OK = Regex("ok|d accord|valider|confirmer|continuer|telecharger|continue|download|confirm")
    /** Un autre choix que d'annuler : c'est une question, et non un téléchargement en cours. */
    private val YES = Regex("ok|oui|accepter|autoriser|valider|confirmer|continuer|telecharger|acheter.*|accept|allow|yes|confirm|continue|download|buy.*")
    private val NETWORK = Regex("\\b(?:wi ?fi|donnees mobiles|mobile data|reseau mobile|cellular)\\b")
    private val WAIT = Regex("attendre .*wi ?fi|(?:telecharger |uniquement |seulement )?(?:via|en|par|avec)(?: un reseau| le)? wi ?fi(?: uniquement| seulement)?|wi ?fi (?:uniquement|seulement|only)|(?:wait for|download over|use|only on) wi ?fi(?: only)?")
    private val SECRET = Regex("\\b(?:mot de passe|password|confirmez (?:que c est|votre)|confirmer (?:que c est|votre)|verifiez (?:que c est|votre) (?:vous|identite)|authentifi\\w*|verify (?:that )?it s you|demander l autorisation|autorisation parentale|controle parental|approbation|ask (?:a |your )?parent|family link)\\b")

    /** Ce qui annonce d'autres applications, plus bas sur la page. */
    private val OTHERS = Regex("sponsorise\\b.*|annonces?|(?:nos )?suggestions?\\b.*|(?:vous aimerez|tu aimeras) .*|(?:applis?|applications?|jeux|jeu) (?:similaires?|semblables?)\\b.*|sponsored\\b.*|ads?|suggested\\b.*|you (?:might|may) also like|similar (?:apps?|games?)\\b.*")

    /**
     * Lit la page, de haut en bas. [pressed] : il a déjà appuyé sur « Installer ». [asks] : ce n'est pas la page, mais une question posée par-dessus.
     * [from] : la ligne où est écrit le nom de l'application. Son bouton est le premier qui suit, avant [to] : plus bas, il y a ceux d'autres applications, que le magasin suggère.
     * Null tant que rien de tout cela n'est là.
     */
    fun read(lines: List<Line>, pressed: Boolean, asks: Boolean = false, from: Int = 0, to: Int = lines.size): Sight? {
        val norms = lines.map { normalize(it.text.take(300)) }
        fun button(words: Regex) = lines.indices.firstOrNull { lines[it].button && words.matches(norms[it]) } ?: -1
        fun says(words: Regex) = norms.indexOfFirst { words.containsMatchIn(it) }
        fun detail(at: Int) = lines[at].text.take(140)

        if (pressed || asks) {
            // La question d'abord : dessous, la page a peut-être encore son bouton « Installer ».
            says(FULL).takeIf { it >= 0 }?.let { return Sight(Page.FULL, detail = detail(it)) }
            if (says(PAYING) >= 0 || says(SETUP) >= 0) button(SKIP).takeIf { it >= 0 }?.let { return Sight(Page.ASIDE, it) }
            // La première page de la configuration mène à celle où l'on peut ignorer le reste. Une page où il faut écrire, jamais.
            if (says(SETUP) >= 0 && lines.none { it.field }) button(NEXT).takeIf { it >= 0 }?.let { return Sight(Page.ASIDE, it) }
            if (says(NETWORK) >= 0) button(WAIT).takeIf { it >= 0 }?.let { wait -> return Sight(Page.WIFI, if (lines[wait].chosen) button(OK).takeIf { it >= 0 } ?: wait else wait) }
        }
        if (asks) {
            says(SECRET).takeIf { it >= 0 }?.let { return Sight(Page.SECRET, detail = detail(it)) }
            says(OFFLINE).takeIf { it >= 0 }?.let { return Sight(Page.OFFLINE) }
            return null
        }
        val loading = norms.indexOfFirst { PROGRESS.matches(it) }.takeIf { it >= 0 } ?: lines.indexOfFirst { it.text.length < 60 && PERCENT.containsMatchIn(it.text) }
        if (button(CANCEL) >= 0 && (loading >= 0 || pressed && button(YES) < 0)) return Sight(Page.COMING)
        val start = from.coerceAtLeast(0)
        val end = (start until to).firstOrNull { OTHERS.matches(norms[it]) } ?: to
        for (at in start until end) if (lines[at].button) when {
            INSTALL.matches(norms[at]) -> return Sight(Page.READY, at)
            OPEN.matches(norms[at]) -> return if (loading >= 0 && pressed) Sight(Page.COMING) else Sight(Page.OWNED)
            lines[at].text.length <= 40 && PRICE.containsMatchIn(lines[at].text) -> return Sight(Page.PAID, detail = PRICE.find(lines[at].text)!!.value)
            SOON.matches(norms[at]) -> return Sight(Page.SOON)
        }
        if (loading >= 0 && pressed) return Sight(Page.COMING)
        if (pressed) says(SECRET).takeIf { it >= 0 }?.let { return Sight(Page.SECRET, detail = detail(it)) }
        says(OFFLINE).takeIf { it >= 0 }?.let { return Sight(Page.OFFLINE) }
        norms.indices.firstOrNull { norms[it].length < 160 && REFUSED.containsMatchIn(norms[it]) }?.let { return Sight(Page.REFUSED, detail = detail(it)) }
        button(ACCOUNT).takeIf { it >= 0 }?.let { return Sight(Page.ACCOUNT) }
        return null
    }

    // --- Les applications que l'on demande souvent ---

    /** [id] : la page de l'application dans le magasin, pour y aller tout droit. */
    data class App(val title: String, val id: String)

    /** L'oreille du téléphone écrit les noms anglais comme elle peut : « Solo Leveling » devient « Solo lève l'inégale ». Avec la liste des plus connues, on retrouve laquelle c'est. */
    private val KNOWN: List<Pair<App, List<String>>> = listOf(
        "Solo Leveling:Arise|com.netmarble.sololv|solo leveling",
        "Discord|com.discord", "TikTok|com.zhiliaoapp.musically|tik tok", "Snapchat|com.snapchat.android|snap", "Instagram|com.instagram.android|insta", "WhatsApp|com.whatsapp", "Spotify|com.spotify.music",
        "Netflix|com.netflix.mediaclient", "YouTube|com.google.android.youtube", "Facebook|com.facebook.katana", "Messenger|com.facebook.orca", "Telegram|org.telegram.messenger", "Pinterest|com.pinterest",
        "Reddit|com.reddit.frontpage", "Twitch|tv.twitch.android.app", "Deezer|deezer.android.app", "Shazam|com.shazam.android", "CapCut|com.lemon.lvoverseas|cap cut", "Canva|com.canva.editor", "ChatGPT|com.openai.chatgpt|chat gpt",
        "Duolingo|com.duolingo", "Vinted|fr.vinted", "leboncoin|fr.leboncoin|le bon coin", "Waze|com.waze", "Uber|com.ubercab", "Uber Eats|com.ubercab.eats", "Google Maps|com.google.android.apps.maps|maps",
        "Clash of Clans|com.supercell.clashofclans", "Clash Royale|com.supercell.clashroyale", "Brawl Stars|com.supercell.brawlstars", "Roblox|com.roblox.client", "Free Fire|com.dts.freefireth", "PUBG MOBILE|com.tencent.ig|pubg",
        "Call of Duty: Mobile|com.activision.callofduty.shooter|call of duty", "Genshin Impact|com.miHoYo.GenshinImpact|genshin", "Honkai: Star Rail|com.HoYoverse.hkrpgoversea", "Among Us|com.innersloth.spacemafia", "Subway Surfers|com.kiloo.subwaysurf",
        "Candy Crush Saga|com.king.candycrushsaga|candy crush", "Pokémon GO|com.nianticlabs.pokemongo", "Pokémon TCG Pocket|jp.pokemon.pokemontcgp|pokemon pocket", "EA SPORTS FC Mobile|com.ea.gp.fifamobile|fc mobile", "Mobile Legends: Bang Bang|com.mobile.legends|mobile legends",
        "Dragon Ball Legends|com.bandainamcoent.dblegends_ww", "ONE PIECE Bounty Rush|com.bandainamcoent.opbrww", "Stumble Guys|com.kitkagames.fallbuddies", "Crunchyroll|com.crunchyroll.crunchyroid", "Disney+|com.disney.disneyplus|disney plus", "Temu|com.einnovation.temu", "SHEIN|com.zzkko", "X|com.twitter.android|twitter",
    ).map { line -> line.split('|').let { App(it[0], it[1]) to listOf(it[0]) + it.drop(2) } }

    internal val names: List<String> get() = KNOWN.map { it.first.title.substringBefore(':') }

    /** L'application connue dont le nom ressemble le plus à [heard], à l'oreille, et à quel point, de 0 à 1. */
    fun known(heard: String): Pair<App, Double>? = KNOWN.map { (app, names) -> app to names.maxOf { likeness(heard, it) } }.maxByOrNull { it.second }?.takeIf { it.second >= MAYBE }

    private fun likeness(heard: String, name: String): Double {
        val (x, y) = normalize(heard).replace(" ", "") to normalize(name).replace(" ", "")
        if (x == y) return 1.0
        val (a, b) = sound(heard) to sound(name)
        // Un nom trop court se retrouve partout.
        if (a.length < 3 || b.length < 3 || a[0] != b[0]) return 0.0
        fun ratio(x: String, y: String) = 1 - levenshtein(x, y).toDouble() / maxOf(x.length, y.length)
        val (written, spoken) = ratio(x, y) to ratio(a, b)
        val best = maxOf(written, spoken) * 0.99
        // « Snapseed » n'est pas « Snapchat » : pour en être sûr, il faut que les deux se ressemblent.
        return if (written < 0.5) 0.0 else if (spoken >= SURE && written >= 0.6 || written >= 0.9) best else minOf(best, SURE - 0.01)
    }

    /** Ce qui reste d'un nom mal entendu : ses consonnes, celles qui se confondent écrites de la même façon. */
    internal fun sound(name: String): String = normalize(name).replace(" ", "").replace("ph", "f").replace("qu", "k").replace(Regex("c(?=[eiy])"), "s").replace(Regex("[cq]"), "k").replace('z', 's').replace('b', 'v').replace('j', 'g')
        .replace(Regex("[aeiouyhw]"), "").replace(Regex("(.)\\1+"), "$1")

    const val SURE = 0.86
    const val MAYBE = 0.66
}
