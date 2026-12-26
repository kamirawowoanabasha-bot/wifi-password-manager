package com.jarvis.perso.core

data class Match<T>(val item: T, val score: Double)

/** Retrouve un contact ou une application à partir d'un nom entendu. */
object NameMatcher {
    const val SURE = 0.88
    const val POSSIBLE = 0.62

    fun <T> rank(spoken: String, items: Iterable<T>, min: Double = POSSIBLE, name: (T) -> String): List<Match<T>> {
        val wanted = normalize(spoken).removePrefix("mon ").removePrefix("ma ").removePrefix("le ").removePrefix("la ")
        if (wanted.isEmpty()) return emptyList()
        return items.map { Match(it, score(wanted, normalize(name(it)))) }
            .filter { it.score >= min }
            .sortedByDescending { it.score }
    }

    /** De 0 à 1 : à quel point [candidate] est ce que [spoken] désigne. */
    fun likeness(spoken: String, candidate: String): Double = rank(spoken, listOf(candidate), min = 0.0) { it }.firstOrNull()?.score ?: 0.0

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
        return maxOf(whole, byWords) - if (sameNumbers(wanted, candidate)) 0.0 else 0.3
    }

    /** « Épisode 11 » n'est pas « Épisode 1 », même s'il ne manque qu'une lettre. « 20 48 » est bien « 2048 ». */
    private fun sameNumbers(wanted: String, candidate: String): Boolean {
        if (wanted.none(Char::isDigit)) return true
        fun numbers(text: String) = NUMBER.findAll(text).map { it.value }.toList()
        val (asked, shown) = numbers(wanted) to numbers(candidate)
        return shown.containsAll(asked) || shown.joinToString("") == asked.joinToString("")
    }
    private val NUMBER = Regex("\\d+")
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
        texts.any { it != null && RISKY.containsMatchIn(normalize(it.replace(regex("(?<=[a-z])(?=[A-Z])"), " "))) }

    fun isSensitivePackage(packageName: String?): Boolean =
        packageName != null && SENSITIVE_PACKAGE.containsMatchIn(packageName.lowercase())
}
