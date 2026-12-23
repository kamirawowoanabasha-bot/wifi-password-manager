package com.jarvis.perso.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Une main vue par la caméra. [points] : x, y, z des 21 points (le poignet, puis 4 par doigt), en pixels
 * d'une image remise droite, y vers le bas. [left] : main gauche d'après le modèle, qui sert à distinguer la paume du dos.
 */
class Hand(val points: FloatArray, private val left: Boolean) {
    init { require(points.size == POINTS * 3) }

    internal fun x(i: Int) = points[i * 3].toDouble()
    internal fun y(i: Int) = points[i * 3 + 1].toDouble()
    internal fun z(i: Int) = points[i * 3 + 2].toDouble()

    /** Longueur de la paume, en pixels, qu'elle soit de face ou inclinée. */
    val size: Double = maxOf(distance(9, 0), (distance(5, 0) + distance(17, 0) + distance(5, 17)) / 2.6)
    internal val centerX = (x(0) + x(5) + x(17)) / 3
    internal val centerY = (y(0) + y(5) + y(17)) / 3

    /** De +1 (paume face à la caméra) à -1 (dos de la main). Reste juste si l'image est en miroir. */
    val palm: Double = run {
        val ax = x(5) - x(0); val ay = y(5) - y(0); val bx = x(17) - x(0); val by = y(17) - y(0)
        (ax * by - ay * bx) / (hypot(ax, ay) * hypot(bx, by) + TINY) * if (left) 1 else -1
    }

    internal fun distance(a: Int, b: Int): Double {
        val dx = x(a) - x(b); val dy = y(a) - y(b); val dz = z(a) - z(b)
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /** Vrai si la main déborde de la partie analysée : le modèle devine alors des points qu'il ne voit pas. */
    fun cutBy(view: View): Boolean = (0 until POINTS).count {
        val left = (x(it) - view.left) / view.width; val top = (y(it) - view.top) / view.height
        left < -EDGE || left > 1 + EDGE || top < -EDGE || top > 1 + EDGE
    } > 1

    /** La même main, une fois l'image tournée de [quarters] quarts de tour dans le sens des aiguilles d'une montre. */
    fun turned(quarters: Int): Hand {
        val turned = points.copyOf()
        repeat(quarters.mod(4)) {
            for (i in 0 until POINTS) { val x = turned[i * 3]; turned[i * 3] = -turned[i * 3 + 1]; turned[i * 3 + 1] = x }
        }
        return Hand(turned, left)
    }

    companion object {
        const val POINTS = 21
        private const val EDGE = 0.01
    }
}

/** Partie de l'image envoyée au modèle, en pixels de l'image entière. */
data class View(val left: Int, val top: Int, val width: Int, val height: Int) {
    companion object {
        fun whole(width: Int, height: Int) = View(0, 0, width, height)

        /** Un carré au centre, deux fois plus petit que la longueur de l'image : une main lointaine y paraît deux fois plus grande. */
        fun center(width: Int, height: Int): View {
            val side = minOf(maxOf(width, height) / 2, width, height)
            return View((width - side) / 2, (height - side) / 2, side, side)
        }
    }
}

/**
 * Lit le geste d'une main d'après la position de ses doigts : 45 mesures, puis la moyenne de quatre petits réseaux
 * de neurones appris sur des photos et des vidéos de vraies mains (voir le README).
 */
class HandReader(weights: ByteArray = resource()) {
    private class Net(val mean: FloatArray, val spread: FloatArray, val inner: FloatArray, val innerBias: FloatArray, val outer: FloatArray, val outerBias: FloatArray)

    private val nets: List<Net>

    init {
        require(weights.size == NETS * 4 * (2 * MEASURES + MEASURES * HIDDEN + HIDDEN + HIDDEN * CLASSES + CLASSES)) { "Fichier des gestes abîmé" }
        val numbers = ByteBuffer.wrap(weights).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        fun take(count: Int) = FloatArray(count).also(numbers::get)
        nets = List(NETS) { Net(take(MEASURES), take(MEASURES), take(MEASURES * HIDDEN), take(HIDDEN), take(HIDDEN * CLASSES), take(CLASSES)) }
    }

    /** Probabilité de chaque geste, dans l'ordre de [Gesture]. Ce qui manque pour faire 1 : « aucun geste ». */
    fun read(hand: Hand, palm: Double = hand.palm): FloatArray {
        val measures = measure(hand, palm)
        val total = FloatArray(CLASSES)
        nets.forEach { net ->
            val inner = DoubleArray(HIDDEN) { net.innerBias[it].toDouble() }
            for (m in 0 until MEASURES) {
                val value = ((measures[m] - net.mean[m]) / net.spread[m]).coerceIn(-5.0, 5.0)
                for (h in 0 until HIDDEN) inner[h] += value * net.inner[m * HIDDEN + h]
            }
            val outer = DoubleArray(CLASSES) { net.outerBias[it].toDouble() }
            for (h in 0 until HIDDEN) if (inner[h] > 0) for (c in 0 until CLASSES) outer[c] += inner[h] * net.outer[h * CLASSES + c]
            val top = outer.max()
            val sum = outer.sumOf { exp(it - top) }
            for (c in 0 until CLASSES) total[c] += (exp(outer[c] - top) / sum / NETS).toFloat()
        }
        return total.copyOfRange(1, CLASSES)
    }

    internal companion object {
        const val MEASURES = 45
        private const val HIDDEN = 32
        private val CLASSES = Gesture.entries.size + 1
        private const val NETS = 4

        private fun resource(): ByteArray = checkNotNull(HandReader::class.java.getResourceAsStream("/gestes.bin")) { "Fichier des gestes absent" }.use { it.readBytes() }

        /** Les mesures ne dépendent ni de la taille de la main, ni du côté (gauche ou droite), ni du miroir. */
        fun measure(hand: Hand, palm: Double): DoubleArray {
            val out = DoubleArray(MEASURES)
            var n = 0
            fun add(value: Double) { out[n++] = value }
            fun direction(from: Int, to: Int): DoubleArray {
                val v = doubleArrayOf(hand.x(to) - hand.x(from), hand.y(to) - hand.y(from), hand.z(to) - hand.z(from))
                val length = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]) + TINY
                return DoubleArray(3) { v[it] / length }
            }
            infix fun DoubleArray.dot(other: DoubleArray) = this[0] * other[0] + this[1] * other[1] + this[2] * other[2]
            fun flat(a: Int, b: Int) = hypot(hand.x(a) - hand.x(b), hand.y(a) - hand.y(b))

            val size = hand.size
            val axis = direction(0, 9)
            val across = direction(5, 17)
            // Chaque doigt : tendu ou plié, et vers où.
            for (finger in 0 until 5) {
                val a = finger * 4 + 1; val b = a + 1; val c = a + 2; val d = a + 3
                add(hand.distance(d, a) / (hand.distance(b, a) + hand.distance(c, b) + hand.distance(d, c) + TINY))
                add(direction(a, b) dot direction(c, d))
                add(hand.distance(d, 0) / size)
                if (finger == 0) { val thumb = direction(2, 4); add(thumb dot axis); add(thumb dot across) }
                else { add(direction(b, d) dot axis); add(direction(a, b) dot axis) }
            }
            // Le bout du pouce par rapport aux autres doigts, puis l'écart entre les doigts.
            for (point in intArrayOf(5, 6, 8, 10, 12, 17)) add(hand.distance(4, point) / size)
            add(hand.distance(8, 12) / size)
            add(hand.distance(12, 16) / size)
            add(hand.distance(16, 20) / size)
            add(direction(5, 8) dot direction(9, 12))
            // La main fait-elle face à la caméra, et vers où pointe-t-elle dans l'image ?
            val a = doubleArrayOf(hand.x(5) - hand.x(0), hand.y(5) - hand.y(0), hand.z(5) - hand.z(0))
            val b = doubleArrayOf(hand.x(17) - hand.x(0), hand.y(17) - hand.y(0), hand.z(17) - hand.z(0))
            val nx = a[1] * b[2] - a[2] * b[1]; val ny = a[2] * b[0] - a[0] * b[2]; val nz = a[0] * b[1] - a[1] * b[0]
            add(abs(nz) / (sqrt(nx * nx + ny * ny + nz * nz) + TINY))
            for ((from, to) in listOf(0 to 9, 2 to 4, 5 to 8)) {
                val length = flat(to, from) + TINY
                add(-(hand.y(to) - hand.y(from)) / length)
                add(abs((hand.x(to) - hand.x(from)) / length))
            }
            add(flat(9, 0) / size)
            add(flat(5, 17) / size)
            add(palm)
            return out
        }
    }
}

private const val TINY = 1e-6
