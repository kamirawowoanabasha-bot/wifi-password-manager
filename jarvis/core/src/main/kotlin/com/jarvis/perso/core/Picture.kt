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
        val near = (cell * 3 / 8.0 * fine).toInt()
        val far = (cell * 5 / 8.0 * fine).toInt()
        val bytes = light.bytes
        for (r in 0 until rows) {
            val top = start + ((r * cell * fine).toInt() + near) * down
            val bottom = start + ((r * cell * fine).toInt() + far) * down
            for (c in 0 until columns) {
                val a = ((c * cell * fine).toInt() + near) * right
                val b = ((c * cell * fine).toInt() + far) * right
                out[r * columns + c] = ((bytes[top + a].toInt() and 0xff) + (bytes[top + b].toInt() and 0xff) + (bytes[bottom + a].toInt() and 0xff) + (bytes[bottom + b].toInt() and 0xff)) / 4f
            }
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
        var i = 0
        for (row in 0 until n) for (column in 0 until n) {
            val at = row / 2 * half + column / 2
            val l = grays[row * n + column]; val u = blue[at] - NEUTRAL; val v = red[at] - NEUTRAL
            out[i++] = ((l + 1.402f * v) / 255f).coerceIn(0f, 1f)
            out[i++] = ((l - 0.344f * u - 0.714f * v) / 255f).coerceIn(0f, 1f)
            out[i++] = ((l + 1.772f * u) / 255f).coerceIn(0f, 1f)
        }
    }

    /** Lit [n] sur [n] points d'un plan. Agrandi : chaque point est un mélange des quatre plus proches ; réduit : une moyenne, qui efface le grain. */
    private fun read(plane: Plane, wide: Int, high: Int, spot: DoubleArray, n: Int, empty: Int, out: FloatArray) {
        val bytes = plane.bytes; val rowBytes = plane.row; val step = plane.step
        val rightX = spot[2] / n; val rightY = spot[3] / n; val downX = spot[4] / n; val downY = spot[5] / n
        val many = hypot(rightX, rightY).roundToInt().coerceIn(1, MOST)
        val startX = spot[0] - (spot[2] + spot[4]) / 2; val startY = spot[1] - (spot[3] + spot[5]) / 2
        if (many == 1) {
            for (row in 0 until n) {
                var x = startX + rightX / 2 + downX * (row + 0.5) - 0.5
                var y = startY + rightY / 2 + downY * (row + 0.5) - 0.5
                for (column in 0 until n) {
                    // En dehors de l'image, à un point près, il n'y a rien à lire.
                    val left = if (x > -1) (x + 1).toInt() - 1 else -2
                    val top = if (y > -1) (y + 1).toInt() - 1 else -2
                    out[row * n + column] = if (left < -1 || top < -1 || left >= wide || top >= high) empty.toFloat() else {
                        val across = (x - left).toFloat(); val along = (y - top).toFloat()
                        val at = top * rowBytes + left * step
                        val isLeft = left >= 0; val isRight = left < wide - 1; val isTop = top >= 0; val isBottom = top < high - 1
                        val a = if (isLeft && isTop) bytes[at].toInt() and 0xff else empty
                        val b = if (isRight && isTop) bytes[at + step].toInt() and 0xff else empty
                        val c = if (isLeft && isBottom) bytes[at + rowBytes].toInt() and 0xff else empty
                        val d = if (isRight && isBottom) bytes[at + rowBytes + step].toInt() and 0xff else empty
                        (a + (b - a) * across) * (1 - along) + (c + (d - c) * across) * along
                    }
                    x += rightX; y += rightY
                }
            }
            return
        }
        val sums = IntArray(n)
        val share = 1.0 / many
        for (row in 0 until n) {
            sums.fill(0)
            for (line in 0 until many) {
                val part = row + (line + 0.5) * share
                var x = startX + rightX * share / 2 + downX * part
                var y = startY + rightY * share / 2 + downY * part
                for (column in 0 until n) for (k in 0 until many) {
                    sums[column] += if (x >= 0 && y >= 0 && x < wide && y < high) bytes[y.toInt() * rowBytes + x.toInt() * step].toInt() and 0xff else empty
                    x += rightX * share; y += rightY * share
                }
            }
            for (column in 0 until n) out[row * n + column] = sums[column].toFloat() / (many * many)
        }
    }

    private companion object {
        const val NEUTRAL = 128
        const val MOST = 4
    }
}
