package com.jarvis.perso.core

import kotlin.math.ceil
import kotlin.math.floor

/** Ce que regarde la caméra : rien (éteinte), seulement ✌️ (elle guette), ou tous les gestes. */
enum class EyesMode { OFF, GUARD, ON }

enum class Gesture(val sign: String) { OPEN_PALM("✋"), FIST("✊"), POINT_UP("☝️"), THUMB_UP("👍"), THUMB_DOWN("👎"), VICTORY("✌️"), LOVE("🤟") }

/**
 * Décide quand un geste part. Chaque image où on le voit le « charge », d'autant plus vite que Jarvis en est sûr ; chaque image où on ne le voit
 * plus le décharge doucement : une image floue ne remet pas tout à zéro. Dès que la main l'a lâché un instant, il peut repartir.
 */
class GestureFilter {
    private val charge = DoubleArray(Gesture.entries.size)
    private var lastAt: Long? = null
    private var fired: Gesture? = null
    private var firedAt = LONG_AGO
    private var gone = 0L
    private var times = 0
    private var pointedAt = LONG_AGO

    /** Vrai quand Jarvis guette seulement ✌️ : il faut alors le tenir un peu plus, personne ne lui a encore rien demandé. */
    var guard = false

    /** Le geste déjà déclenché, s'il est encore visible sur la dernière image. */
    var holding: Gesture? = null
        private set

    fun update(sight: Sight, nowMs: Long): Gesture? {
        val elapsed = lastAt?.let { (nowMs - it).coerceIn(0, MAX_STEP_MS) } ?: 0
        lastAt = nowMs
        val current = sight.gesture
        for (other in Gesture.entries) if (other != current) {
            charge[other.ordinal] = maxOf(0.0, charge[other.ordinal] - elapsed / if (current == null) FADE_MS else SWITCH_MS)
        }
        if (current != null && !sight.moving) {
            // Première image du geste : il a commencé quelque part entre l'image d'avant et celle-ci.
            val seen = if (charge[current.ordinal] > 0) elapsed.toDouble() else elapsed / 2.0
            charge[current.ordinal] = minOf(MOST, charge[current.ordinal] + seen / hold(current, sight.score, nowMs))
        }
        if (current == Gesture.POINT_UP) pointedAt = nowMs

        if (current != null && current == fired) gone = 0
        else if (fired == Gesture.POINT_UP) {
            // Un doigt vu replié est baissé pour de bon ; un doigt qu'on ne voit plus est peut-être juste flou.
            gone += if (sight.changed) elapsed * 2 else elapsed
            if (gone >= AGAIN_MS) fired = null
        } else if (fired != null) { gone += elapsed; if (gone >= RELEASE_MS) fired = null }
        holding = fired?.takeIf { it == current }

        if (current == null || charge[current.ordinal] < 1) return null
        if (current == fired) { if (current != Gesture.POINT_UP || nowMs - firedAt < if (times == 1) FIRST_REPEAT_MS else NEXT_REPEAT_MS) return null }
        else if (nowMs - firedAt < PAUSE_MS) return null
        times = if (current == fired) times + 1 else 1
        fired = current
        holding = current
        firedAt = nowMs
        gone = 0
        charge.fill(0.0)
        return current
    }

    /** Durée à tenir, jusqu'à deux fois plus longue si Jarvis n'est pas sûr. Une main au repos ressemble à ✊ : il faut le tenir plus longtemps. */
    private fun hold(gesture: Gesture, score: Float, nowMs: Long): Double {
        val doubt = ((SURE - score) / (SURE - UNSURE)).coerceIn(0f, 1f)
        val base = when (gesture) {
            Gesture.POINT_UP -> 150
            Gesture.FIST -> 600
            Gesture.LOVE -> 400
            Gesture.VICTORY -> if (guard) 450 else 300
            else -> 300
        }
        // Entre deux ☝️, la main se referme ou s'ouvre un instant : ce n'est pas encore un autre geste.
        val folding = gesture != Gesture.POINT_UP && nowMs - pointedAt < FOLDING_MS
        return base * (1 + 1.2 * doubt) * if (folding) 2 else 1
    }

    private companion object {
        const val SURE = 0.9f
        const val UNSURE = 0.5f
        const val MOST = 1.5
        const val MAX_STEP_MS = 140L
        const val FADE_MS = 450.0
        const val SWITCH_MS = 220.0
        const val PAUSE_MS = 250L
        const val RELEASE_MS = 450L
        const val FOLDING_MS = 800L

        /** ☝️ se refait aussitôt, ou se garde : la page défile alors toute seule. Les autres ne partent qu'une fois. */
        const val AGAIN_MS = 260L
        const val FIRST_REPEAT_MS = 1_300L
        const val NEXT_REPEAT_MS = 900L
        const val LONG_AGO = Long.MIN_VALUE / 2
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
