package com.jarvis.perso.core

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/** Ce que regarde la caméra : rien (éteinte), seulement ✌️ (elle guette), ou tous les gestes. */
enum class EyesMode { OFF, GUARD, ON }

enum class Gesture(val sign: String) { OPEN_PALM("✋"), FIST("✊"), POINT_UP("☝️"), THUMB_UP("👍"), THUMB_DOWN("👎"), VICTORY("✌️"), LOVE("🤟") }

/** Ce que Jarvis comprend d'une image. [advice] : ce qui manque pour qu'un geste compte. */
data class Sight(val gesture: Gesture?, val score: Float = 0f, val moving: Boolean = false, val advice: String = "")

/** En dessous, Jarvis n'est pas assez sûr de lui : aucun geste. */
private const val MIN_SCORE = 0.55f

/**
 * Choisit, parmi les mains visibles, celle qui fait un geste. Une main posée sur la table ne doit pas cacher l'autre,
 * et une main qui passe, qui sort de l'image ou qui est au fond de la pièce ne doit rien déclencher.
 */
class HandWatcher(private val reader: HandReader = HandReader()) {
    private var before = emptyList<Hand>()
    private var beforeAt = 0L

    /** Vrai s'il faut regarder de plus près à la prochaine image. Tant qu'aucune main n'est vue, on alterne : tout, puis le centre. */
    var closer = false
        private set

    /**
     * [hands] : les mains trouvées dans la partie [view] d'une image dont le grand côté mesure [length] pixels.
     * [quarters] : quarts de tour à faire pour remettre l'image droite, si le téléphone est couché sans que l'écran ait tourné.
     */
    fun look(hands: List<Hand>, view: View, length: Int, nowMs: Long, quarters: Int = 0): Sight {
        val elapsed = (nowMs - beforeAt).coerceIn(1, 1_000)
        var best = Sight(null, advice = if (hands.isEmpty()) "Je ne vois pas de main" else "Je vois une main, mais pas un geste connu")
        for (hand in hands) {
            val problem = when {
                hand.size < MIN_SIZE * length -> "Ta main est trop loin"
                hand.cutBy(view) -> "Ta main sort de l'image : recule un peu"
                else -> null
            }
            val sight = if (problem != null) Sight(null, advice = problem) else if (quarters == 0) read(hand) else read(hand, hand.turned(quarters))
            if (sight.gesture == null) { if (best.gesture == null && sight.advice.isNotEmpty()) best = sight; continue }
            if (sight.score > best.score) best = if (speed(hand, elapsed) > MAX_SPEED) sight.copy(moving = true, advice = "${sight.gesture.sign} : ne bouge plus") else sight
        }
        closer = if (hands.isEmpty()) !closer else closer && hands.none { it.cutBy(view) }
        before = hands
        beforeAt = nowMs
        return best
    }

    /** La même main dans les deux sens possibles. 👍 dans l'un peut être 👎 dans l'autre : dans le doute, rien. */
    private fun read(one: Hand, other: Hand): Sight {
        val (first, second) = listOf(one, other).map(::read).sortedByDescending { it.score }
        return if (second.gesture == null || second.gesture == first.gesture) first else Sight(null, advice = "Tiens ta main bien droite")
    }

    private fun read(hand: Hand): Sight {
        val chances = reader.read(hand)
        val top = chances.indices.maxBy { chances[it] }
        if (chances[top] >= MIN_SCORE) return Sight(Gesture.entries[top], chances[top])
        val back = hand.palm < 0 && reader.read(hand, palm = 1.0)[Gesture.OPEN_PALM.ordinal] >= MIN_SCORE
        return Sight(null, advice = if (back) "✋ : tourne la paume vers moi" else "")
    }

    /** Déplacement depuis l'image d'avant, en longueurs de paume par seconde. Une main qui vient d'apparaître est en mouvement. */
    private fun speed(hand: Hand, elapsedMs: Long): Double =
        before.filter { it.size > hand.size / 2 && it.size < hand.size * 2 }
            .minOfOrNull { hypot(it.centerX - hand.centerX, it.centerY - hand.centerY) / hand.size * 1000 / elapsedMs } ?: Double.MAX_VALUE

    private companion object {
        const val MIN_SIZE = 0.028 // Environ 2 m devant une caméra avant ordinaire.
        const val MAX_SPEED = 2.5
    }
}

/**
 * Déclenche un geste quand il est tenu. Chaque image où on le voit le « charge » (plus vite s'il est net),
 * chaque image où on ne le voit plus le décharge doucement : une image floue ne remet pas tout à zéro.
 */
class GestureFilter(private val holdMs: Long = 450, private val repeatMs: Long = 1500) {
    private val charge = DoubleArray(Gesture.entries.size)
    private var last: Gesture? = null
    private var lastAt: Long? = null
    private var fired: Gesture? = null
    private var firedAt = Long.MIN_VALUE / 2
    private var firedSeenAt = Long.MIN_VALUE / 2

    /** Le geste déjà déclenché, s'il est encore visible sur la dernière image. */
    var holding: Gesture? = null
        private set

    fun update(sight: Sight, nowMs: Long): Gesture? {
        val elapsed = lastAt?.let { (nowMs - it).coerceIn(0, MAX_STEP_MS) } ?: 0
        val current = sight.gesture
        for (other in Gesture.entries) if (other != current) {
            charge[other.ordinal] = maxOf(0.0, charge[other.ordinal] - elapsed / if (current == null) FADE_MS else SWITCH_MS)
        }
        // Le temps ne compte qu'à partir de la deuxième image du geste : la première peut être une erreur de lecture.
        if (current != null && !sight.moving && (current == last || charge[current.ordinal] > 0)) charge[current.ordinal] += elapsed / hold(current, sight.score)
        last = current
        lastAt = nowMs

        if (current != null && current == fired) firedSeenAt = nowMs
        else if (nowMs - firedSeenAt > RELEASE_MS) fired = null
        holding = fired?.takeIf { it == current }

        if (current == null || charge[current.ordinal] < 1) return null
        if (current == fired) { if (current !in REPEATING || nowMs - firedAt < repeatMs) return null }
        else if (nowMs - firedAt < PAUSE_MS) return null
        fired = current
        holding = current
        firedAt = nowMs
        firedSeenAt = nowMs
        charge.fill(0.0)
        return current
    }

    /** Durée à tenir : jusqu'à moitié plus si Jarvis n'est pas sûr. Une main au repos ressemble à ✊ : il faut le tenir plus longtemps. */
    private fun hold(gesture: Gesture, score: Float): Double {
        val doubt = ((SURE - score) / (SURE - MIN_SCORE)).coerceIn(0f, 1f)
        return (if (gesture == Gesture.FIST) holdMs * 3 / 2 else holdMs) * (1 + doubt / 2.0)
    }

    private companion object {
        /** Tenir la main répète ce geste. Les autres ne partent qu'une fois : pause puis lecture s'annuleraient, et le volume glisse tout seul. */
        val REPEATING = setOf(Gesture.POINT_UP)
        const val SURE = 0.85f
        const val MAX_STEP_MS = 250L
        const val FADE_MS = 1_000.0
        const val SWITCH_MS = 400.0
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
