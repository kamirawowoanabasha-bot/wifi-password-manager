package com.jarvis.perso.core

data class Match<T>(val item: T, val score: Double)

/** Retrouve un contact ou une application à partir d'un nom entendu. */
object NameMatcher {
    const val SURE = 0.88
    const val POSSIBLE = 0.62

    fun <T> rank(spoken: String, items: Iterable<T>, name: (T) -> String): List<Match<T>> {
        val wanted = normalize(spoken).removePrefix("mon ").removePrefix("ma ").removePrefix("le ").removePrefix("la ")
        if (wanted.isEmpty()) return emptyList()
        return items.map { Match(it, score(wanted, normalize(name(it)))) }
            .filter { it.score >= POSSIBLE }
            .sortedByDescending { it.score }
    }

    private fun score(wanted: String, candidate: String): Double {
        if (candidate.isEmpty()) return 0.0
        if (wanted == candidate) return 1.0
        val whole = similarity(wanted, candidate)
        val wantedWords = wanted.split(' ')
        val candidateWords = candidate.split(' ')
        // « Karim » doit retrouver « Karim Benali », et « YouTube » ne doit pas préférer « YouTube Music ».
        val byWords = if (candidateWords.size > wantedWords.size)
            candidateWords.windowed(wantedWords.size).maxOf { similarity(wanted, it.joinToString(" ")) } * 0.95
        else 0.0
        return maxOf(whole, byWords)
    }
}

/** Garde-fous : ces règles s'appliquent même si l'IA se trompe ou lit un texte piégé à l'écran. */
object Safety {
    private val RISKY = Regex(
        "\\b(?:envoyer|envoi|envoie|send|submit|soumettre|publier|poster|post|publish|partager|share|repondre|reply|" +
            "payer|paye|paiement|pay|acheter|achat|buy|purchase|commander|order|checkout|abonner|subscribe|" +
            "supprimer|suppression|delete|effacer|erase|remove|retirer|vider|corbeille|trash|desinstaller|uninstall|" +
            "reinitialiser|reset|transferer|transfer|virement|valider|confirmer|confirm|accepter|accept|autoriser|allow|" +
            "installer|install|appeler|call|bloquer|block|deconnecter|deconnexion|logout|donner|don|donate)\\b",
    )
    private val SENSITIVE_PACKAGE = Regex(
        "bank|banque|banco|paypal|wallet|walletnfcrel|revolut|n26|lydia|wise|boursorama|boursobank|creditagricole|credit_agricole|" +
            "societegenerale|bnpparibas|labanquepostale|caisse|cic\\.|creditmutuel|binance|coinbase|kraken|metamask|crypto|" +
            "orangemoney|orange\\.money|wave\\.personal|mpesa|momo|westernunion|bitwarden|1password|onepassword|lastpass|dashlane|authenticator|authy",
    )

    /** [texts] : libellé visible, description et identifiant technique du bouton. */
    fun needsConfirmation(vararg texts: String?): Boolean =
        texts.any { it != null && RISKY.containsMatchIn(normalize(it.replace(Regex("(?<=[a-z])(?=[A-Z])"), " "))) }

    fun isSensitivePackage(packageName: String?): Boolean =
        packageName != null && SENSITIVE_PACKAGE.containsMatchIn(packageName.lowercase())
}

/** Ce que regarde la caméra : rien (éteinte), seulement ✌️ (elle guette), ou tous les gestes. */
enum class EyesMode { OFF, GUARD, ON }

enum class Gesture { OPEN_PALM, FIST, POINT_UP, THUMB_UP, THUMB_DOWN, VICTORY, LOVE }

/** Ne déclenche un geste que s'il est tenu, puis attend avant de le répéter. */
class GestureFilter(private val holdMs: Long = 450, private val repeatMs: Long = 1500, private val minScore: Float = 0.6f) {
    private var current: Gesture? = null
    private var since = 0L
    private var lastFired = Long.MIN_VALUE / 2

    fun update(gesture: Gesture?, score: Float, nowMs: Long): Gesture? {
        val seen = gesture?.takeIf { score >= minScore }
        if (seen != current) {
            current = seen
            since = nowMs
            return null
        }
        if (seen == null || nowMs - since < holdMs || nowMs - lastFired < repeatMs) return null
        lastFired = nowMs
        return seen
    }
}
