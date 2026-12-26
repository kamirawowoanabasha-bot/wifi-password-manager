package com.jarvis.perso.core

import kotlin.math.max
import kotlin.math.min

/**
 * De loin ou dans le bruit, la petite oreille écrit « toute le son » pour « coupe le son ». Aucune règle ne prévoit tout :
 * une phrase dite à Jarvis et restée incomprise est donc comparée, à l'oreille, aux ordres que l'on donne souvent.
 * En dernier recours seulement, et jamais vers un ordre qui envoie, appelle, achète ou efface.
 */
object Nearest {
    /** Les noms des applications du téléphone, pour « ouvre … ». */
    @Volatile var apps: List<String> = emptyList()
        set(value) { if (value != field) { field = value; opening = null } }

    private val SAID = """
        (monte|baisse|coupe|augmente|diminue) le (son|volume)
        (monte|baisse|augmente) la luminosité
        (monte|baisse) un peu le son
        (monte|mets) le (son|volume) à fond
        mets le (son|volume) à (dix|vingt|trente|quarante|cinquante|soixante|soixante-dix|quatre-vingts|quatre-vingt-dix|cent)
        mets (pause|en pause|la musique en pause|la vidéo en pause|de la musique)
        (reprends|relance|arrête|coupe) la musique
        (chanson|musique|vidéo) (suivante|précédente)
        passe à la (chanson|musique|vidéo) suivante
        (allume|éteins) la (lampe|lumière|torche)
        quelle heure est-il
        il est quelle heure
        (on est quel jour|quel jour on est)
        combien il me reste de batterie
        verrouille (l'écran|le téléphone)
        prends une photo
        fais une capture d'écran
        (retourne|va) à l'accueil
        reviens en arrière
        (scrolle|descends|remonte)
        (descends|monte|remonte) la page
        scrolle vers le (bas|haut)
        (lis|affiche|ouvre) mes notifications
        (active|désactive) (les gestes|la caméra|le bluetooth|le wifi|le mode avion|les données mobiles)
        active le mode silencieux
        raccroche
        (annule|stop|recommence|regarde-moi faire)
        mets un minuteur (d'une minute|de (deux|trois|quatre|cinq|dix|quinze|vingt|trente) minutes)
        (mets une alarme|réveille-moi) à (cinq|six|sept|huit|neuf|dix|onze) heures
        (mets une alarme|réveille-moi) à (cinq|six|sept|huit|neuf|dix|onze) heures trente
        qu'est-ce que tu (vois|peux faire)
        qu'est-ce qu'il y a à l'écran
        mets les paroles
        rentre dans (le son|les paroles)
        ouvre le son en grand
        va dans (la|ma) bibliothèque
        clique sur le (premier|deuxième|troisième|quatrième|cinquième|dernier|avant-dernier) (son|message)
        clique sur la (première|deuxième|troisième|dernière) vidéo
        ferme l'application
        ouvre la (première|dernière) notification
        ouvre (la galerie|l'appareil photo|les paramètres|le calendrier|la calculatrice|l'horloge|les contacts|ma musique)
    """.trimIndent().lines().flatMap(::expand).distinct()

    internal val orders: List<String> get() = SAID

    private class Order(val text: String, val command: Command?) { val sound = sound(text) }
    private val said by lazy { SAID.map { Order(it, CommandParser.plan(it).single().command) } }
    @Volatile private var opening: List<Order>? = null
    private fun openings() = opening ?: (Market.names + apps).distinctBy(::normalize).flatMap { name -> listOf("ouvre", "lance").map { Order("$it $name", Command.OpenApp(name)) } }.also { opening = it }

    /** Prépare la liste : la première phrase mal entendue n'aura pas à attendre. */
    fun warmUp() { said.size; openings() }

    /** « (monte|baisse) le son » : les deux phrases. Un groupe peut en contenir un autre : le plus petit d'abord. */
    private fun expand(pattern: String): List<String> {
        val group = regex("\\(([^()]*)\\)").find(pattern) ?: return listOf(pattern)
        return group.groupValues[1].split('|').flatMap { expand(pattern.replaceRange(group.range, it)) }
    }

    /** [text], où chaque ordre incompris est remplacé par celui qui y ressemble. Et à quel point, de 0 à 1. Null s'il en reste un sans rapport. */
    fun mend(text: String): Pair<String, Double>? {
        val request = WakeWord.find(text)
        val said = request ?: text
        var mended = said; var least = 1.0
        // « Ouvre YouTube et là dans la bibliothèque » : sans verbe après « et », le tout n'a pas été coupé.
        for (step in CommandParser.plan(said)) if (step.command == null) for (part in find(step.text)?.let { listOf(step.text) } ?: step.text.split(LINK)) {
            if (CommandParser.plan(part).all { it.command != null }) continue
            val (order, score) = find(part) ?: return null
            if (part !in mended) return null
            mended = mended.replaceFirst(part, order); least = min(least, score)
        }
        return if (mended == said) null else (if (request == null) mended else "${Phrase.NAME}, $mended") to least
    }

    /** L'ordre le plus proche de [text] à l'oreille, et à quel point. Null si rien n'y ressemble vraiment, ou si deux ordres différents se valent. */
    internal fun find(text: String): Pair<String, Double>? {
        val heard = sound(text)
        var best: Order? = null; var score = 0.0; var second = 0.0
        for (order in said + openings()) {
            val longest = max(heard.length, order.sound.length)
            val value = 1 - distance(heard, order.sound, (1 - ALIKE) * longest) / longest
            if (value > score) { if (order.command != best?.command) second = score; best = order; score = value } else if (value > second && order.command != best?.command) second = value
        }
        return best?.takeIf { score >= (if (heard.length < SHORT) SHORT_ALIKE else ALIKE) && score - second >= MARGIN }?.let { it.text to score }
    }

    /** Ce qu'on entend d'une phrase, une lettre par son : « quelle heure est-il » devient « KEL2REIL ». */
    internal fun sound(text: String): String = regex("[\\p{L}\\p{M}\\p{N}]+").findAll(text.lowercase().replace("œ", "oe")).joinToString("") { word(it.value) }.replace(regex("(\\D)\\1+"), "$1")

    private fun word(word: String): String = WORDS[word] ?: buildString {
        var at = 0
        while (at < word.length) {
            val (letters, sound) = LETTERS.first { it.first.matchesAt(word, at) }
            append(sound)
            at += letters.matchAt(word, at)!!.value.length
        }
    }

    private val WORDS = mapOf(
        "est" to "E", "et" to "E", "es" to "E", "ai" to "E", "eh" to "E", "les" to "LE", "des" to "DE", "mes" to "ME", "tes" to "TE", "ses" to "SE", "ces" to "SE", "de" to "D2", "le" to "L2", "me" to "M2", "te" to "T2", "ce" to "S2",
        "se" to "S2", "ne" to "N2", "que" to "K2", "je" to "J2", "six" to "SIS", "dix" to "DIS", "huit" to "YIT", "sept" to "SET", "stop" to "STOP",
    )

    /** Ce qui se lit d'abord vient en premier. 1, @ et 0 sont les sons de « vin », « vent » et « bon » ; 2, celui de « le ». */
    private val LETTERS = listOf(
        "ment$" to "M@", "(?<=..)(?:e|es|ent)$" to "", "(?<=..)(?:er|ez|ées?|és?)$" to "E", "(?<=.)[stdxzp]+$" to "",
        "eaux?|aux?" to "O", "oeu|eu" to "2", "oi" to "UA", "o[uùû]" to "U", "ien$NASAL" to "I1", "(?:ai|ei|i|u|y)[nm]$NASAL" to "1", "[ae][nm]$NASAL" to "@", "o[nm]$NASAL" to "0",
        "(?<=[aeou])ill?" to "I", "ill(?=[aeiouyé])" to "I", "gn" to "NI", "ai|ei|[éèêë]" to "E", "[iîïy]" to "I", "[aàâ]" to "A", "[oô]" to "O", "[uùû]" to "Y", "e(?=[^aeiouy]{2}|[rlct]$)" to "E", "e" to "2",
        "ph" to "F", "s?ch|sh" to "X", "qu|ck|[qk]" to "K", "sc(?=[eiéèê])|ss|ç|c(?=[eiyéèê])" to "S", "c" to "K", "(?<=[aeiouyéèê])s(?=[aeiouyéèê])" to "Z", "gu(?=[eiyéèê])" to "G", "g(?=[eiyéèê])" to "J",
        "x" to "KS", "h" to "", "w" to "U",
    ).map { (letters, sound) -> Regex(letters) to sound } + ('a'..'z').map { Regex(it.toString()) to it.uppercase() } + (Regex(".") to "")

    /** Combien de changements séparent deux suites de sons. Deux sons voisins, comme « b » et « p », comptent peu. S'arrête au-delà de [limit]. */
    private fun distance(a: String, b: String, limit: Double): Double {
        val (x, y) = a to b
        var previous = DoubleArray(y.length + 1) { it * GAP }
        for (i in 1..x.length) {
            val current = DoubleArray(y.length + 1)
            // Le « s » de « Jarvis » glisse parfois sur le premier mot.
            current[0] = previous[0] + if (i == 1 && x[0] in "SZ") 0.2 else GAP
            var least = current[0]
            for (j in 1..y.length) {
                current[j] = minOf(previous[j] + gap(x[i - 1]), current[j - 1] + gap(y[j - 1]), previous[j - 1] + change(x[i - 1], y[j - 1]))
                least = minOf(least, current[j])
            }
            if (least > limit) return Double.MAX_VALUE
            previous = current
        }
        return previous[y.length]
    }

    private fun gap(sound: Char) = if (sound in "2LRI") 0.5 else GAP
    private fun change(a: Char, b: Char): Double = if (a == b) 0.0 else NEAR[a to b] ?: NEAR[b to a] ?: if ((a in VOWELS) == (b in VOWELS)) 0.9 else 1.3

    private val LINK = Regex(",? (?:et|puis|ensuite) (?:puis |ensuite )?")
    private const val VOWELS = "AEIOUY012@"
    private const val NASAL = "(?![aeiouyhàâéèêëîïôûùnm])"
    private const val GAP = 0.8
    private val NEAR: Map<Pair<Char, Char>, Double> = listOf("PB", "TD", "KG", "FV", "SZ", "XJ").associate { (it[0] to it[1]) to 0.3 } +
        listOf("PT", "TK", "PK", "BD", "DG", "BG", "MN", "LR", "SX", "ZJ").associate { (it[0] to it[1]) to 0.45 } + listOf("BV", "PF", "ML", "NL").associate { (it[0] to it[1]) to 0.6 } +
        listOf("AE", "EI", "E2", "O0", "O2", "OU", "UY", "IY", "@0", "@A", "1E", "1A", "1@", "2Y", "U0", "2U", "AO").associate { (it[0] to it[1]) to 0.45 }

    /** Mesuré sur 2 700 bouts de phrases ordinaires : aucun ne passe. Un mot tout court doit ressembler davantage. */
    private const val ALIKE = 0.75
    private const val SHORT_ALIKE = 0.8
    private const val SHORT = 7
    private const val MARGIN = 0.03
}
