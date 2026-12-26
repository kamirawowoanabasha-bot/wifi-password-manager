package com.jarvis.perso.core

import kotlin.math.ln
import kotlin.math.sqrt

/**
 * La voix de celui qui a dit « Jarvis » : son volume, et celui du bruit juste avant.
 * Quand la télé ou d'autres gens parlent autour, le détecteur de voix n'entend jamais de silence : c'est au volume qu'on sait qui parle.
 */
class Caller {
    private val powers = ArrayDeque<Float>()
    private var voice = 0f
    private var noise = 0f

    /** Quelqu'un l'a appelé il y a peu. */
    val known: Boolean get() = voice > 0f

    /** [gain] : par combien ce son a été amplifié. */
    fun hear(samples: FloatArray, gain: Float) {
        var sum = 0f
        for (x in samples) sum += x * x
        powers.addLast(sum / samples.size / (gain * gain))
        if (powers.size > KEPT) powers.removeFirst()
    }

    /** Son nom vient de finir, il y a [ago] tranches. */
    fun called(ago: Int) {
        val end = (powers.size - ago).coerceIn(1, powers.size)
        voice = (end - SPREAD..minOf(powers.size, end + LATE)).maxOf { mean(it - SMOOTH, it) }
        val start = end - NAME
        noise = if (start >= ENOUGH) mean(start - BEFORE, start) else 0f
    }

    /** Ce qu'on entend n'est que le bruit d'avant : loin sous sa voix, et à peu près aussi fort que quand il s'est mis à parler. */
    val silent: Boolean get() = known && mean(powers.size - SMOOTH, powers.size).let { it < voice * QUIETER && it < noise * CLOSE }

    /**
     * Il parle depuis [since] tranches. Depuis combien se tait-il ? C'est là où le volume tombe d'un coup, d'au moins [drop] fois, sans remonter ensuite.
     * 0 s'il parle encore.
     */
    fun quietFor(since: Int, drop: Float = DROP): Int {
        val (quiet, loud, low) = fall(since) { sqrt(it) }
        if (loud <= low * drop || loud <= recent(0) * drop) return 0
        return (0..quiet - RECENT).firstOrNull { recent(it) * RESUMED >= loud } ?: quiet
    }

    /** Le volume moyen pendant un quart de seconde, il y a [ago] tranches. */
    private fun recent(ago: Int): Float {
        val end = powers.size - ago
        var sum = 0f
        for (i in maxOf(0, end - RECENT) until end) sum += sqrt(powers[i])
        return sum / RECENT
    }

    /** La même chose en décibels, où une fin de mot à peine soufflée compte encore : l'instant le plus juste, une fois qu'il s'est tu. */
    fun hushedFor(since: Int): Int = fall(since) { ln(it + 1e-12f) }.quiet

    private data class Fall(val quiet: Int, val loud: Float, val low: Float)

    /** Coupe ces tranches en deux, là où l'avant et l'après sont le plus différents. */
    private inline fun fall(since: Int, level: (Float) -> Float): Fall {
        val from = maxOf(0, powers.size - since)
        val levels = FloatArray(powers.size - from) { level(powers[from + it]) }
        val total = levels.sum()
        var sum = 0f; var most = 0f; var best = Fall(0, 0f, 0f)
        for (i in 1..levels.size - LEAST) {
            sum += levels[i - 1]
            val quiet = levels.size - i
            val loud = sum / i; val low = (total - sum) / quiet
            val value = (loud - low) * (loud - low) * i * quiet
            if (i >= FIRST && loud > low && value > most) { most = value; best = Fall(quiet, loud, low) }
        }
        return best
    }

    fun forget() { voice = 0f; noise = 0f }

    private fun mean(from: Int, to: Int): Float {
        val first = maxOf(0, from)
        if (to <= first) return 0f
        var sum = 0f
        for (i in first until to) sum += powers[i]
        return sum / (to - first)
    }

    /** En tranches de 32 ms. */
    companion object {
        /** 6 dB : neuf fins d'ordre sur dix trouvées avec des gens autour, huit sur dix avec de la musique (mesuré sur 1 900 ordres). */
        const val DROP = 2f
        /** Une fois tombé, il faut que le volume remonte vraiment pour qu'il parle encore. */
        const val BACK = 1.6f

        /** Trente secondes : une phrase entière. */
        private const val KEPT = 940
        /** Une demi-seconde : la voix elle-même baisse à chaque syllabe. */
        private const val SMOOTH = 16
        /** Le nom finit à peu près là où on le croit. */
        private const val SPREAD = 10
        private const val LATE = 4
        /** Ce que dure le nom, puis le bruit écouté avant lui, et le minimum pour s'y fier. */
        private const val NAME = 24
        private const val BEFORE = 78
        private const val ENOUGH = 8
        /** 6 dB sous sa voix, et à moins de 5 dB du bruit d'avant. */
        private const val QUIETER = 0.25f
        private const val CLOSE = 3.2f
        /** Un quart de seconde presque aussi fort que sa voix (3 dB) : c'est lui qui a repris. */
        private const val RECENT = 8
        private const val RESUMED = 1.4f
        /** Le moins de voix, puis de silence, pour comparer. */
        private const val FIRST = 14
        private const val LEAST = 4
    }
}
