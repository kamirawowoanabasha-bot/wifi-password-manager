package com.jarvis.perso.core

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Ramène une voix faible ou lointaine au volume que l'écoute attend, comme on tendrait l'oreille.
 * Android livre le son du micro tel quel : à un mètre, une voix normale y est quarante fois trop faible.
 */
class Gain {
    private var peak = TARGET / TOP

    /** Volume de la dernière tranche, entre 0 et 1, pour animer l'écran. */
    var level = 0f
        private set

    /** Par combien la dernière tranche a été multipliée. */
    var gain = 1f
        private set

    /** [learn] : faux pendant que le téléphone fait lui-même du bruit, pour ne pas se boucher les oreilles juste avant qu'on lui parle. */
    fun apply(samples: ShortArray, learn: Boolean = true): FloatArray {
        val loudest = samples.maxOfOrNull { abs(it.toInt()) } ?: 0
        if (learn) peak = maxOf(loudest / 32768f, peak * RELEASE)
        gain = (TARGET / peak).coerceIn(1f, TOP)
        return FloatArray(samples.size) { (samples[it] * gain / 32768f).coerceIn(-1f, 1f) }.also { level = loudness(it) }
    }

    private companion object {
        const val TARGET = 0.35f
        const val TOP = 40f
        /** Par tranche de 32 ms : après un bruit fort, l'oreille se retend en moins de dix secondes. */
        const val RELEASE = 0.985f
    }
}

/** Volume ressenti, entre 0 (silence) et 1 (voix forte). */
fun loudness(samples: FloatArray, from: Int = 0, to: Int = samples.size): Float {
    if (to <= from) return 0f
    var sum = 0.0
    for (i in from until to) sum += samples[i].toDouble() * samples[i]
    val db = 20 * log10(sqrt(sum / (to - from)) + 1e-9)
    return ((db + 46) / 34).toFloat().coerceIn(0f, 1f)
}

/** Le volume d'une voix au fil du temps, noté à mesure qu'on la fabrique et relu à mesure qu'on l'entend. */
class Envelope(private val stepMs: Int = 40) {
    private val levels = ArrayList<Float>()

    @Synchronized fun clear() = levels.clear()

    @Synchronized fun add(samples: FloatArray, rate: Int) {
        val step = rate * stepMs / 1000
        for (from in samples.indices step step) levels += loudness(samples, from, minOf(samples.size, from + step))
    }

    /** Volume à [ms] du début, ou nul une fois la fin passée. */
    @Synchronized fun at(ms: Long): Float? = levels.getOrNull((ms.coerceAtLeast(0) / stepMs).toInt())
}

fun ShortArray.toBytes(): ByteArray = ByteArray(size * 2).also { out -> forEachIndexed { i, s -> out[2 * i] = s.toByte(); out[2 * i + 1] = (s.toInt() shr 8).toByte() } }
fun ByteArray.toShorts(): ShortArray = ShortArray(size / 2) { ((this[2 * it].toInt() and 0xff) or (this[2 * it + 1].toInt() shl 8)).toShort() }
fun FloatArray.toShorts(): ShortArray = ShortArray(size) { (this[it].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }
fun ShortArray.toFloats(): FloatArray = FloatArray(size) { this[it] / 32768f }
