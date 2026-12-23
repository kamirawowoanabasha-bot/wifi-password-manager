package com.jarvis.perso.core

import kotlin.math.ceil
import kotlin.math.floor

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

enum class Gesture(val sign: String) { OPEN_PALM("✋"), FIST("✊"), POINT_UP("☝️"), THUMB_UP("👍"), THUMB_DOWN("👎"), VICTORY("✌️"), LOVE("🤟") }

/**
 * Déclenche un geste quand il est tenu. Une main bouge et l'image est parfois floue :
 * il suffit que le geste soit vu sur [SHARE] des images depuis son apparition.
 */
class GestureFilter(private val holdMs: Long = 450, private val repeatMs: Long = 1500, private val minScore: Float = 0.5f) {
    private val seen = ArrayDeque<Pair<Long, Gesture?>>()
    private var fired: Gesture? = null
    private var firedAt = Long.MIN_VALUE / 2
    private var heldUntil = Long.MIN_VALUE / 2

    /** Le geste déjà déclenché, s'il est encore visible sur la dernière image. */
    var holding: Gesture? = null
        private set

    fun update(gesture: Gesture?, score: Float, nowMs: Long): Gesture? = step(gesture, score, nowMs).also {
        holding = fired?.takeIf { heldUntil == nowMs }
    }

    private fun step(gesture: Gesture?, score: Float, nowMs: Long): Gesture? {
        val current = gesture?.takeIf { score >= minScore }
        while (seen.isNotEmpty() && nowMs - seen.first().first > holdMs * 2) seen.removeFirst()
        seen.addLast(nowMs to current)
        if (current != null && current == fired) heldUntil = nowMs
        else if (nowMs - heldUntil > RELEASE_MS) fired = null

        if (current == null || !held(current, nowMs)) return null
        if (current == fired) { if (current !in REPEATING || nowMs - firedAt < repeatMs) return null }
        else if (nowMs - firedAt < PAUSE_MS) return null
        fired = current
        firedAt = nowMs
        heldUntil = nowMs
        seen.clear()
        return current
    }

    private fun held(gesture: Gesture, nowMs: Long): Boolean {
        for (start in seen.indices) {
            if (nowMs - seen[start].first < holdMs) return false
            if (seen[start].second != gesture) continue
            val matches = (start until seen.size).count { seen[it].second == gesture }
            if (matches >= SHARE * (seen.size - start)) return true
        }
        return false
    }

    private companion object {
        /** Tenir la main répète ce geste. Les autres ne partent qu'une fois : pause puis lecture s'annuleraient, et le volume glisse tout seul. */
        val REPEATING = setOf(Gesture.POINT_UP)
        const val SHARE = 0.6
        const val RELEASE_MS = 500L
        const val PAUSE_MS = 600L
    }
}

/** Fait glisser le volume tant que le pouce est tenu : toute la plage en [FULL_MS], quel que soit le nombre de crans du téléphone. */
class VolumeFader(private val max: Int, start: Int, private val up: Boolean) {
    private var exact = start.toDouble()

    /** Premier cran tout de suite : le geste se voit immédiatement, même bref. */
    fun nudge(): Int = move(maxOf(1, max / 15).toDouble())

    fun advance(ms: Long): Int = move(max * ms / FULL_MS)

    private fun move(amount: Double): Int {
        exact = (if (up) exact + amount else exact - amount).coerceIn(0.0, max.toDouble())
        return if (up) floor(exact + ROUNDING).toInt() else ceil(exact - ROUNDING).toInt()
    }

    private companion object {
        const val FULL_MS = 2_500.0
        const val ROUNDING = 1e-6
    }
}
