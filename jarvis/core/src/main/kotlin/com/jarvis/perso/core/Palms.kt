package com.jarvis.perso.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Les deux réseaux qui regardent une image (ceux de MediaPipe). Chacun reçoit un carré de points rouge, vert, bleu, de 0 à 1.
 */
interface HandNets {
    /** Cherche des paumes dans [PALM_IMAGE] sur [PALM_IMAGE] points : pour chacune des [Palms.SPOTS] places, 18 nombres dans [boxes] et une certitude dans [scores]. */
    fun palms(image: FloatArray, boxes: FloatArray, scores: FloatArray)

    /** Place les 21 points d'une main dans [HAND_IMAGE] sur [HAND_IMAGE] points : 63 nombres dans [points]. Dans [signs] : y a-t-il une main, est-ce la droite. */
    fun points(image: FloatArray, points: FloatArray, signs: FloatArray)

    companion object {
        const val PALM_IMAGE = 192
        const val HAND_IMAGE = 224
    }
}

/** Une paume trouvée dans l'image : [sure] de 0 à 1, son rectangle, et [angle] quand la main penche. */
class Palm(val sure: Float, val left: Double, val top: Double, val right: Double, val bottom: Double, private val angle: Double) {
    val x get() = (left + right) / 2
    val y get() = (top + bottom) / 2

    /** Là où lire les doigts : un carré plus grand, décalé vers eux. */
    fun reach(): Square {
        val shift = (bottom - top) / 2
        return Square(x + shift * sin(angle), y - shift * cos(angle), maxOf(right - left, bottom - top) * 2.6, angle)
    }
}

/** Traduit les réponses des deux réseaux. */
object Palms {
    /** 24 × 24 places de deux tailles, puis 12 × 12 places de six tailles. */
    const val SPOTS = 24 * 24 * 2 + 12 * 12 * 6
    const val NUMBERS = 18
    private const val LEAST = -1.7346f // Certitude de 0,15 : plus bas que d'origine (0,5), pour trouver aussi une main lointaine, un poing ou une main dans la pénombre.
    private const val SAME = 0.3

    private val spotX = FloatArray(SPOTS)
    private val spotY = FloatArray(SPOTS)

    init {
        var n = 0
        for ((cells, sizes) in listOf(24 to 2, 12 to 6)) for (y in 0 until cells) for (x in 0 until cells) repeat(sizes) { spotX[n] = (x + 0.5f) / cells; spotY[n++] = (y + 0.5f) / cells }
    }

    /** Les paumes vues dans [view], de la plus sûre à la moins sûre. Une paume est souvent trouvée plusieurs fois : on en fait la moyenne. */
    fun decode(boxes: FloatArray, scores: FloatArray, view: Square, most: Int): List<Palm> {
        class Found(val sure: Float, val at: Int) {
            private fun number(i: Int) = boxes[at * NUMBERS + i].toDouble() / HandNets.PALM_IMAGE
            val x = number(0) + spotX[at]; val y = number(1) + spotY[at]; val w = number(2); val h = number(3)
            val left = x - w / 2; val top = y - h / 2; val right = x + w / 2; val bottom = y + h / 2
            val wristX = number(4) + spotX[at]; val wristY = number(5) + spotY[at]; val fingerX = number(8) + spotX[at]; val fingerY = number(9) + spotY[at]
            fun overlap(o: Found): Double {
                val both = maxOf(0.0, minOf(right, o.right) - maxOf(left, o.left)) * maxOf(0.0, minOf(bottom, o.bottom) - maxOf(top, o.top))
                return both / (w * h + o.w * o.h - both + 1e-9)
            }
        }
        val found = ArrayList<Found>()
        for (at in scores.indices) if (scores[at] >= LEAST) found += Found(sigmoid(scores[at]), at)
        var rest: List<Found> = found.sortedByDescending { it.sure }
        val palms = mutableListOf<Palm>()
        while (rest.isNotEmpty() && palms.size < most) {
            val best = rest.first()
            val (same, others) = rest.partition { it === best || it.overlap(best) > SAME }
            val total = same.sumOf { it.sure.toDouble() }
            fun mean(value: (Found) -> Double) = same.sumOf { value(it) * it.sure } / total
            // Du poignet à la base du majeur : vers le haut quand la main est droite.
            val angle = PI / 2 - atan2(mean { it.wristY } - mean { it.fingerY }, mean { it.fingerX } - mean { it.wristX })
            fun x(value: Double) = view.x + (value - 0.5) * view.side
            fun y(value: Double) = view.y + (value - 0.5) * view.side
            palms += Palm(best.sure, x(mean { it.left }), y(mean { it.top }), x(mean { it.right }), y(mean { it.bottom }), angle)
            rest = others
        }
        return palms
    }

    /** Les 21 points rendus par le réseau, remis à leur place dans l'image. */
    fun place(points: FloatArray, from: Square): FloatArray {
        val c = cos(from.angle); val s = sin(from.angle)
        return FloatArray(points.size).also { out ->
            for (i in 0 until Hand.POINTS) {
                val u = (points[i * 3] / HandNets.HAND_IMAGE - 0.5) * from.side
                val v = (points[i * 3 + 1] / HandNets.HAND_IMAGE - 0.5) * from.side
                out[i * 3] = (from.x + u * c - v * s).toFloat()
                out[i * 3 + 1] = (from.y + u * s + v * c).toFloat()
                out[i * 3 + 2] = (points[i * 3 + 2] / HandNets.HAND_IMAGE * from.side / DEPTH).toFloat()
            }
        }
    }

    /** Là où relire une main qu'on suit déjà, d'après ses points de l'image d'avant. */
    fun reach(hand: Hand): Square {
        val toX = ((hand.x(5) + hand.x(13)) / 2 + hand.x(9)) / 2; val toY = ((hand.y(5) + hand.y(13)) / 2 + hand.y(9)) / 2
        val angle = PI / 2 - atan2(hand.y(0) - toY, toX - hand.x(0))
        val c = cos(angle); val s = sin(angle)
        // Le plus petit rectangle, penché comme la main, qui contient la paume et la base des doigts.
        var left = Double.MAX_VALUE; var right = -Double.MAX_VALUE; var top = Double.MAX_VALUE; var bottom = -Double.MAX_VALUE
        for (i in STEADY) {
            val u = hand.x(i) * c + hand.y(i) * s; val v = -hand.x(i) * s + hand.y(i) * c
            left = minOf(left, u); right = maxOf(right, u); top = minOf(top, v); bottom = maxOf(bottom, v)
        }
        val u = (left + right) / 2; val v = (top + bottom) / 2 - 0.1 * (bottom - top)
        return Square(u * c - v * s, u * s + v * c, maxOf(right - left, bottom - top) * 2.0, angle)
    }

    private val STEADY = intArrayOf(0, 1, 2, 3, 5, 6, 7, 9, 10, 11, 13, 14, 15, 17, 18, 19)
    private const val DEPTH = 0.4

    private fun sigmoid(x: Float) = (1 / (1 + exp(-x.toDouble().coerceIn(-100.0, 100.0)))).toFloat()
}
