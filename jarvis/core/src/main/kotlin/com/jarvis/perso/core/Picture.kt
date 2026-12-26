package com.jarvis.perso.core

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Un des trois plans d'une image de caméra : deux points voisins sont à [step] octets, deux lignes à [row] octets. */
class Plane(val bytes: ByteArray, val row: Int, val step: Int)

/** Un carré de l'image, dont ([x], [y]) est le centre, tourné de [angle] radians. */
data class Square(val x: Double, val y: Double, val side: Double, val angle: Double = 0.0)

/** Ce que montre la caméra : une image droite, ramenée à [LENGTH] points de long quelle que soit la précision de la caméra. */
interface Picture {
    val width: Int
    val height: Int

    /** La lumière en tout petit : un point par carré de [cell] points. Suffit pour voir ce qui bouge. */
    fun gray(cell: Int, columns: Int, rows: Int, out: FloatArray)

    /** Un carré de l'image, ramené à [n] sur [n] points : rouge, vert, bleu, de 0 à 1. Du noir en dehors de l'image. */
    fun square(square: Square, n: Int, out: FloatArray)

    companion object { const val LENGTH = 640 }
}

/** De quoi écrire en lisant une image. Le même sert pour toutes : en demander un neuf à chaque fois ferait travailler le téléphone pour rien. */
class Scratch {
    private val sheets = arrayOfNulls<FloatArray>(3)
    fun sheet(i: Int, size: Int): FloatArray = sheets[i]?.takeIf { it.size == size } ?: FloatArray(size).also { sheets[i] = it }
}

/**
 * Une image lue telle qu'elle arrive de la caméra : [light] donne la lumière de chaque point, [colors] le bleu puis le rouge, un point sur deux.
 * Rien n'est tourné, réduit ni converti d'avance : seuls les points demandés sont calculés. [turns] : quarts de tour à droite pour la remettre droite.
 */
class CameraPicture(
    private val wide: Int, private val high: Int, turns: Int, private val light: Plane, private val scratch: Scratch = Scratch(), colors: () -> Pair<Plane, Plane>,
) : Picture {
    private val turns = turns.mod(4)
    private val colors by lazy(LazyThreadSafetyMode.NONE, colors)

    /** Points de la caméra pour un point d'ici. */
    private val fine = maxOf(wide, high).toDouble() / Picture.LENGTH
    override val width = ((if (this.turns % 2 == 0) wide else high) / fine).roundToInt()
    override val height = ((if (this.turns % 2 == 0) high else wide) / fine).roundToInt()

    /** Chaque point est la moyenne de quatre points de la caméra. */
    override fun gray(cell: Int, columns: Int, rows: Int, out: FloatArray) {
        val start: Int; val right: Int; val down: Int // De combien d'octets avancer pour aller à droite, ou vers le bas, dans l'image droite.
        when (turns) {
            0 -> { start = 0; right = light.step; down = light.row }
            1 -> { start = (high - 1) * light.row; right = -light.row; down = light.step }
            2 -> { start = (high - 1) * light.row + (wide - 1) * light.step; right = -light.step; down = -light.row }
            else -> { start = (wide - 1) * light.step; right = light.row; down = -light.step }
        }
        val bytes = light.bytes
        fun at(i: Int) = (i / 2 * cell * fine).toInt() + (cell * (if (i % 2 == 0) 3 else 5) / 8.0 * fine).toInt()
        val across = IntArray(2 * columns) { at(it) * right }
        val along = IntArray(2 * rows) { start + at(it) * down }
        // Dans l'ordre où la caméra a rangé ses lignes : le téléphone va alors bien moins souvent chercher dans sa mémoire.
        val turned = turns % 2 == 1
        for (i in 0 until if (turned) columns else rows) for (j in 0 until if (turned) rows else columns) {
            val r = if (turned) j else i; val c = if (turned) i else j
            val top = along[2 * r]; val bottom = along[2 * r + 1]
            val a = across[2 * c]; val b = across[2 * c + 1]
            out[r * columns + c] = ((bytes[top + a].toInt() and 0xff) + (bytes[top + b].toInt() and 0xff) + (bytes[bottom + a].toInt() and 0xff) + (bytes[bottom + b].toInt() and 0xff)) / 4f
        }
    }

    override fun square(square: Square, n: Int, out: FloatArray) {
        val side = square.side * fine
        val c = cos(square.angle) * side; val s = sin(square.angle) * side
        val x = square.x * fine; val y = square.y * fine
        // Le centre du carré, puis ses deux côtés, là où la caméra les a vus.
        val spot = when (turns) {
            0 -> doubleArrayOf(x, y, c, s, -s, c)
            1 -> doubleArrayOf(y, high - x, s, -c, c, s)
            2 -> doubleArrayOf(wide - x, high - y, -c, -s, s, -c)
            else -> doubleArrayOf(wide - y, x, -s, c, -c, -s)
        }
        val half = n / 2
        val grays = scratch.sheet(0, n * n); val blue = scratch.sheet(1, half * half); val red = scratch.sheet(2, half * half)
        read(light, wide, high, spot, n, 0, grays)
        for (i in spot.indices) spot[i] /= 2.0
        read(colors.first, (wide + 1) / 2, (high + 1) / 2, spot, half, NEUTRAL, blue)
        read(colors.second, (wide + 1) / 2, (high + 1) / 2, spot, half, NEUTRAL, red)
        for (at in 0 until half * half) {
            val u = blue[at] - NEUTRAL; val v = red[at] - NEUTRAL
            val r = 1.402f * v; val g = -0.344f * u - 0.714f * v; val b = 1.772f * u
            val first = at / half * 2 * n + at % half * 2
            // Quatre points de lumière partagent la même couleur.
            for (k in 0..3) {
                val i = first + k % 2 + k / 2 * n
                val l = grays[i]
                out[3 * i] = shade(l + r); out[3 * i + 1] = shade(l + g); out[3 * i + 2] = shade(l + b)
            }
        }
    }

    private fun shade(value: Float) = if (value <= 0f) 0f else if (value >= 255f) 1f else value * (1 / 255f)

    /** Lit [n] sur [n] points d'un plan. Agrandi : chaque point est un mélange des quatre plus proches ; réduit : une moyenne, qui efface le grain. */
    private fun read(plane: Plane, wide: Int, high: Int, spot: DoubleArray, n: Int, empty: Int, out: FloatArray) {
        val many = (hypot(spot[2], spot[3]) / n).roundToInt().coerceIn(1, MOST)
        when {
            many == 1 -> blend(plane, wide, high, spot, n, empty, out)
            spot[2] == 0.0 || spot[3] == 0.0 -> straight(plane, wide, high, spot, n, many, empty, out)
            else -> tilted(plane, wide, high, spot, n, many, empty, out)
        }
    }

    /** Un carré droit, réduit : les lignes de la caméra sont lues dans l'ordre, une seule fois chacune. */
    private fun straight(plane: Plane, wide: Int, high: Int, spot: DoubleArray, n: Int, many: Int, empty: Int, out: FloatArray) {
        val turned = spot[2] == 0.0 // Une ligne de la caméra est alors une colonne d'ici.
        fun places(middle: Double, side: Double, limit: Int, bytes: Int) =
            IntArray(n * many) { k -> val place = middle + side * ((k + 0.5) / (n * many) - 0.5); if (place >= 0 && place < limit) place.toInt() * bytes else -1 }
        val xs = places(spot[0], if (turned) spot[4] else spot[2], wide, plane.step)
        val ys = places(spot[1], if (turned) spot[3] else spot[5], high, plane.row)
        val bytes = plane.bytes
        val sums = IntArray(n)
        for (j in 0 until n) {
            sums.fill(0)
            for (line in j * many until (j + 1) * many) {
                val row = ys[line]
                var k = 0
                for (i in 0 until n) {
                    var sum = 0
                    repeat(many) { val x = xs[k++]; sum += if (row < 0 || x < 0) empty else bytes[row + x].toInt() and 0xff }
                    sums[i] += sum
                }
            }
            for (i in 0 until n) out[if (turned) i * n + j else j * n + i] = sums[i].toFloat() / (many * many)
        }
    }

    /** Un carré penché, réduit. */
    private fun tilted(plane: Plane, wide: Int, high: Int, spot: DoubleArray, n: Int, many: Int, empty: Int, out: FloatArray) {
        val bytes = plane.bytes; val rowBytes = plane.row; val step = plane.step
        val fine = n * many
        val rightX = fixed(spot[2] / fine); val rightY = fixed(spot[3] / fine)
        val sums = IntArray(n)
        for (row in 0 until n) {
            sums.fill(0)
            for (line in row * many until (row + 1) * many) {
                val part = (line + 0.5) / fine - 0.5
                var x = fixed(spot[0] + spot[2] * (0.5 / fine - 0.5) + spot[4] * part)
                var y = fixed(spot[1] + spot[3] * (0.5 / fine - 0.5) + spot[5] * part)
                for (column in 0 until n) {
                    var sum = 0
                    repeat(many) {
                        val left = x shr BITS; val top = y shr BITS
                        sum += if (left < 0 || top < 0 || left >= wide || top >= high) empty else bytes[top * rowBytes + left * step].toInt() and 0xff
                        x += rightX; y += rightY
                    }
                    sums[column] += sum
                }
            }
            for (column in 0 until n) out[row * n + column] = sums[column].toFloat() / (many * many)
        }
    }

    /** Un carré agrandi, ou presque à la même taille. */
    private fun blend(plane: Plane, wide: Int, high: Int, spot: DoubleArray, n: Int, empty: Int, out: FloatArray) {
        val bytes = plane.bytes; val rowBytes = plane.row; val step = plane.step
        val rightX = fixed(spot[2] / n); val rightY = fixed(spot[3] / n)
        for (row in 0 until n) {
            val part = (row + 0.5) / n - 0.5
            var x = fixed(spot[0] - 0.5 + spot[2] * (0.5 / n - 0.5) + spot[4] * part)
            var y = fixed(spot[1] - 0.5 + spot[3] * (0.5 / n - 0.5) + spot[5] * part)
            for (i in row * n until (row + 1) * n) {
                val left = x shr BITS; val top = y shr BITS
                val across = (x and ONE - 1) * (1f / ONE); val along = (y and ONE - 1) * (1f / ONE)
                val at = top * rowBytes + left * step
                out[i] = if (left >= 0 && top >= 0 && left < wide - 1 && top < high - 1) {
                    val a = bytes[at].toInt() and 0xff; val b = bytes[at + step].toInt() and 0xff
                    val c = bytes[at + rowBytes].toInt() and 0xff; val d = bytes[at + rowBytes + step].toInt() and 0xff
                    val upper = a + (b - a) * across
                    upper + (c + (d - c) * across - upper) * along
                } else if (left < -1 || top < -1 || left >= wide || top >= high) empty.toFloat() else {
                    // Au bord : les points qui manquent sont vides.
                    fun point(x: Int, y: Int) = if (x < 0 || y < 0 || x >= wide || y >= high) empty else bytes[y * rowBytes + x * step].toInt() and 0xff
                    val upper = point(left, top) * (1 - across) + point(left + 1, top) * across
                    upper * (1 - along) + (point(left, top + 1) * (1 - across) + point(left + 1, top + 1) * across) * along
                }
                x += rightX; y += rightY
            }
        }
    }

    private fun fixed(value: Double) = (value * ONE).roundToInt()

    private companion object {
        const val NEUTRAL = 128
        const val MOST = 4
        const val BITS = 16 // Une place dans l'image, en nombre entier : 16 bits après la virgule.
        const val ONE = 1 shl BITS
    }
}
