package com.jarvis.perso.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Le réseau qui reconnaît « Jarvis » dans l'image d'un son. */
fun interface NameNet {
    /** [image] : [NameEar.FRAMES] tranches de 10 ms, de [SoundImage.BANDS] bandes chacune. Remplit [scores] : une note toutes les 80 ms, positive s'il croit entendre le nom. */
    fun run(image: FloatArray, scores: FloatArray)
}

/**
 * Repère « Jarvis » dans le son lui-même, sans passer par l'écriture : dit à la française ou à l'anglaise, de près ou de loin.
 * La petite oreille écrit du français : « Djarviss » y devient « Charles » ou « Tu inverses », et de loin il ne reste souvent rien.
 */
class NameEar(private val net: NameNet) {
    /** [score] : à quel point c'est lui. [end] : l'instant où le nom finit, en échantillons. */
    class Heard(val score: Float, val end: Int)

    private val image = SoundImage()
    private val window = FloatArray(FRAMES * SoundImage.BANDS)
    private val scores = FloatArray(PLACES)
    /** Les notes de chaque écoute, dans l'ordre du son : une toutes les 20 ms. */
    private val fine = FloatArray(PLACES * SHIFTS)

    /** L'endroit de [audio] qui ressemble le plus au nom. Null si rien n'y ressemble. */
    fun find(audio: FloatArray): Heard? {
        val picture = image.of(audio)
        val frames = picture.size / SoundImage.BANDS
        if (frames < SEEN) return null
        val quiet = picture.min()
        var best: Heard? = null
        for (from in 0..frames - SEEN step PLACES * STEP) {
            listen(picture, from, quiet)
            if (scores.max() < CLOSE) continue
            // Quelque chose lui ressemble : c'est réécouté en décalant un peu, et la moyenne ne garde que ce qui lui ressemble vraiment.
            for (shift in 0 until SHIFTS) { if (shift > 0) listen(picture, from + shift * STEP / SHIFTS, quiet); for (place in scores.indices) fine[place * SHIFTS + shift] = scores[place] }
            for (at in 0..fine.size - SHIFTS) {
                var sum = 0f
                for (i in at until at + SHIFTS) sum += fine[i]
                val score = sum / SHIFTS
                if (score > (best?.score ?: Float.NEGATIVE_INFINITY)) best = Heard(score, (from * SoundImage.HOP + (at * 2 + SHIFTS - 1) * STEP * SoundImage.HOP / SHIFTS / 2 + END).coerceAtMost(audio.size))
            }
        }
        return best
    }

    /** Donne une note à chaque endroit, à partir de la tranche [from]. Après la fin du son, il n'y a rien à trouver. */
    private fun listen(picture: FloatArray, from: Int, quiet: Float) {
        val here = min(FRAMES, picture.size / SoundImage.BANDS - from)
        picture.copyInto(window, 0, from * SoundImage.BANDS, (from + here) * SoundImage.BANDS)
        window.fill(quiet, here * SoundImage.BANDS)
        net.run(window, scores)
        scores.fill(NOTHING, ((here - SEEN).floorDiv(STEP) + 1).coerceIn(0, PLACES))
    }

    companion object {
        /** À partir de cette note, c'est lui. */
        const val SURE = 4.6f
        /** À partir de celle-ci, c'est peut-être lui : à confirmer par un ordre clair. */
        const val POSSIBLE = 1.5f
        /** À partir de celle-ci, dès la première écoute, ça vaut la peine de réécouter. */
        private const val CLOSE = 1f
        private const val SHIFTS = 4
        private const val NOTHING = -20f

        /** Ce que le réseau lit en une fois, en tranches de 10 ms. */
        const val FRAMES = 300
        /** Ce que le réseau regarde pour donner une note, et l'écart entre deux notes. */
        private const val SEEN = 108
        private const val STEP = 8
        const val PLACES = (FRAMES - SEEN) / STEP + 1
        /** Le nom finit là, après le début de ce que le réseau regarde. */
        private const val END = 13_600
    }
}

/** L'image d'un son à 16 kHz : 32 bandes de fréquences toutes les 10 ms, exactement comme l'oreille libre de Google sur laquelle le réseau a grandi. */
class SoundImage {
    private val hann = FloatArray(WINDOW) { (0.5 - 0.5 * cos(2 * PI * it / WINDOW)).toFloat() }
    private val cosines = FloatArray(SIZE / 2) { cos(2 * PI * it / SIZE).toFloat() }
    private val sines = FloatArray(SIZE / 2) { sin(2 * PI * it / SIZE).toFloat() }
    private val flipped = IntArray(SIZE) { Integer.reverse(it) ushr (32 - BITS) }
    private val re = FloatArray(SIZE)
    private val im = FloatArray(SIZE)

    /** Pour chaque bande : la première fréquence, puis le poids de chacune. */
    private val bands: List<Pair<Int, FloatArray>> = run {
        val low = mel(LOWEST)
        val edges = DoubleArray(BANDS + 2) { hertz(low + (mel(HIGHEST) - low) * it / (BANDS + 1)) }
        List(BANDS) { band ->
            val (a, b, c) = edges.slice(band..band + 2)
            val bins = (0..SIZE / 2).filter { val f = it * RATE / SIZE; f > a && f < c }
            bins.first() to FloatArray(bins.size) { i -> val f = bins[i] * RATE / SIZE; (min((f - a) / (b - a), (c - f) / (c - b)) * 2 / (c - a)).toFloat() }
        }
    }

    /** [samples] entre -1 et 1. Renvoie les tranches l'une après l'autre. */
    fun of(samples: FloatArray): FloatArray {
        val frames = if (samples.size < SIZE) 0 else (samples.size - SIZE) / HOP + 1
        val out = FloatArray(frames * BANDS)
        for (frame in 0 until frames) {
            for (i in 0 until SIZE) { re[flipped[i]] = if (i in EDGE until EDGE + WINDOW) samples[frame * HOP + i] * LOUD * hann[i - EDGE] else 0f }
            im.fill(0f)
            transform()
            for ((band, weights) in bands.withIndex()) {
                val (first, w) = weights
                var energy = 0f
                for (i in w.indices) { val bin = first + i; energy += w[i] * (re[bin] * re[bin] + im[bin] * im[bin]) }
                out[frame * BANDS + band] = 10 * log10(max(energy, 1e-10f))
            }
        }
        val floor = (out.maxOrNull() ?: 0f) - RANGE
        for (i in out.indices) out[i] = max(out[i], floor) / 10 + 2
        return out
    }

    /** Transformée de Fourier sur place, l'entrée déjà rangée dans l'ordre inversé. */
    private fun transform() {
        var half = 1
        while (half < SIZE) {
            val stride = SIZE / 2 / half
            for (start in 0 until SIZE step half * 2) for (k in 0 until half) {
                val c = cosines[k * stride]; val s = sines[k * stride]
                val i = start + k; val j = i + half
                val x = re[j] * c + im[j] * s
                val y = im[j] * c - re[j] * s
                re[j] = re[i] - x; im[j] = im[i] - y
                re[i] += x; im[i] += y
            }
            half *= 2
        }
    }

    companion object {
        const val BANDS = 32
        const val HOP = 160
        private const val BITS = 9
        private const val SIZE = 1 shl BITS
        private const val WINDOW = 400
        private const val EDGE = (SIZE - WINDOW) / 2
        private const val RATE = 16_000.0
        private const val LOWEST = 60.0
        private const val HIGHEST = 3_800.0
        private const val LOUD = 32_767f
        private const val RANGE = 80f
        private val LOG = ln(6.4) / 27

        /** L'échelle de l'oreille humaine, celle de Slaney : régulière jusqu'à 1 000 Hz, puis de plus en plus serrée. */
        private fun mel(hertz: Double) = if (hertz < 1000) hertz * 3 / 200 else 15 + ln(hertz / 1000) / LOG
        private fun hertz(mel: Double) = if (mel < 15) mel * 200 / 3 else 1000 * exp(LOG * (mel - 15))
    }
}
