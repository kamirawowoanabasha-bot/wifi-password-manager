package com.jarvis.perso.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln

/**
 * Où chercher une main ? Un réseau ne voit bien une main que si elle est assez grande dans ce qu'on lui montre : une main au bord ou au fond
 * se cherche dans un petit carré, bien choisi. Ce qui bouge attire le regard ; ce qui vient d'être regardé sans rien trouver attend son tour.
 * Quand rien ne bouge et que tout a été regardé, il n'y a plus de raison de chercher : le téléphone se repose.
 */
class Search(private val width: Int, private val height: Int) {
    private val columns = width / CELL
    private val rows = height / CELL
    private val cells = columns * rows

    /** Chance qu'une main nouvelle soit là, pour chaque taille de paume et chaque case. Au tout début, elle est peut-être déjà là, immobile. */
    private val chance = Array(PALMS.size) { FloatArray(cells) { START / cells } }

    /** De 0 (on vient de regarder) à 1 (à regarder de nouveau), de même. */
    private val fresh = Array(PALMS.size) { FloatArray(cells) { 1f } }

    /** Même chose, par taille de carré : une main que le réseau a ratée dans un grand carré, il la rate encore s'il regarde le même. Il faut s'approcher. */
    private val untried = Array(SIDES.size) { FloatArray(cells) { 1f } }

    /** Ce qui bouge maintenant, puis ce qui a bougé depuis peu, de 0 à 1 par case. */
    private val moved = FloatArray(cells)
    private val trail = FloatArray(cells)

    /** Un carré à regarder, et pour chaque taille de paume la chance d'y voir une main dont le centre est dans telle case. */
    class Tile internal constructor(val view: Square, internal val size: Int, internal val palms: List<Sees>)
    internal class Sees(val palm: Int, val left: Int, val top: Int, val columns: Int, val odds: FloatArray)

    private val tiles = SIDES.indices.flatMap { size -> starts(width, SIDES[size]).flatMap { x -> starts(height, SIDES[size]).map { y -> tile(x, y, size) } } }
    private val grain = Grain(columns * FINE, rows * FINE)
    private var before: Long? = null

    /** Regarde ce qui a bougé depuis l'image d'avant. Peu de calcul : à faire à chaque image. */
    fun see(picture: Picture, nowMs: Long) {
        val elapsed = before?.let { (nowMs - it).coerceIn(0, 1_000) }?.toFloat() ?: 0f
        before = nowMs
        grain.motion(picture, nowMs, moved)
        smooth(moved)
        val trailLeft = exp(-elapsed / 300)
        var total = 0f
        for (i in 0 until cells) {
            if (moved[i] < LEAST_MOTION) moved[i] = 0f
            total += moved[i]
            trail[i] = maxOf(trail[i] * trailLeft, moved[i])
        }
        // Une main qui avance n'est plus là où elle était ; quand tout s'arrête, elle reste là où l'on vient de bouger.
        val chanceLeft = exp(-elapsed / FADE - elapsed / FOLLOW * minOf(1f, total / 6))
        for (i in 0 until cells) {
            val again = 1 - exp(-elapsed / REST - minOf(elapsed, 200f) / AGAIN * minOf(1f, moved[i] * 3))
            val retry = 1 - exp(-elapsed / RETRY - elapsed / RETRY_MOVED * minOf(1f, moved[i] * 3))
            for (layer in untried) layer[i] += (1 - layer[i]) * retry
            for (p in PALMS.indices) {
                chance[p][i] = maxOf(CALM / cells, chance[p][i] * chanceLeft)
                fresh[p][i] += (1 - fresh[p][i]) * again
            }
        }
        if (total > 0.3f) for (p in PALMS.indices) {
            val around = around(trail, REACH[p])
            for (i in 0 until cells) if (moved[i] > 0) chance[p][i] = maxOf(chance[p][i], (around[i] / FULL).coerceIn(UNLIKELY, 1f) * MOVED * moved[i] / maxOf(total, 6f))
        }
    }

    /** Le carré où un regard a le plus de chances de trouver une main nouvelle, et cette chance. [known] : les mains déjà suivies. */
    fun best(known: List<Hand>): Pair<Tile, Float> {
        val worth = Array(PALMS.size) { p -> FloatArray(cells) { chance[p][it] * fresh[p][it] * PRIOR[p] } }
        for (hand in known) for (i in 0 until cells) if (hypot(x(i) - hand.middleX, y(i) - hand.middleY) < hand.size * 1.6) for (p in PALMS.indices) worth[p][i] *= 0.03f
        var best = tiles.first(); var most = -1f
        for (tile in tiles) {
            var sum = 0f
            val untried = untried[tile.size]
            for (sees in tile.palms) {
                val layer = worth[sees.palm]
                var n = 0
                for (row in sees.top until sees.top + sees.odds.size / sees.columns) for (column in sees.left until sees.left + sees.columns) sum += layer[row * columns + column] * untried[row * columns + column] * sees.odds[n++]
            }
            if (sum > most) { most = sum; best = tile }
        }
        return best to most
    }

    /** Ce carré vient d'être regardé. */
    fun looked(tile: Tile) {
        for (sees in tile.palms) for (n in sees.odds.indices) fresh[sees.palm][(sees.top + n / sees.columns) * columns + sees.left + n % sees.columns] *= 1 - 0.95f * sees.odds[n]
        val half = tile.view.side / 2
        for (i in 0 until cells) if (abs(x(i) - tile.view.x) < half && abs(y(i) - tile.view.y) < half) for (size in 0..tile.size) untried[size][i] *= SAME_AGAIN
    }

    /** Une main suivie est là : inutile d'y chercher. */
    fun seen(hand: Hand) {
        for (i in 0 until cells) { val less = 1 - 0.8f * near(i, hand, 1.5); for (p in PALMS.indices) fresh[p][i] *= less }
    }

    /** Une main vient d'être perdue ici : elle n'est sans doute pas loin. */
    fun expect(hand: Hand) {
        val here = FloatArray(cells) { near(it, hand, 0.9) }
        val total = here.sum() + 1e-9f
        for (p in PALMS.indices) {
            val ratio = ln(PALMS[p] / hand.size)
            val alike = exp(-ratio * ratio / 0.25).toFloat()
            for (i in 0 until cells) {
                chance[p][i] = maxOf(chance[p][i], alike * LOST * here[i] / total)
                fresh[p][i] = maxOf(fresh[p][i], alike * here[i])
            }
        }
    }

    /** Quantité de mouvement autour d'une main : si rien ne bouge, elle n'a pas changé. */
    fun stir(hand: Hand): Float {
        var sum = 0f
        for (i in 0 until cells) if (moved[i] > 0 && hypot(x(i) - hand.middleX, y(i) - hand.middleY) < hand.size * 2.2) sum += moved[i]
        return sum
    }

    private fun x(cell: Int) = (cell % columns + 0.5) * CELL
    private fun y(cell: Int) = (cell / columns + 0.5) * CELL
    private fun near(cell: Int, hand: Hand, reach: Double): Float {
        val dx = x(cell) - hand.middleX; val dy = y(cell) - hand.middleY; val r = reach * hand.size
        return exp(-(dx * dx + dy * dy) / (2 * r * r)).toFloat()
    }

    /** Moyenne avec les huit cases voisines. */
    private fun smooth(values: FloatArray) {
        val copy = values.copyOf()
        fun fold(i: Int, n: Int) = if (i < 0) -i else if (i >= n) 2 * n - 2 - i else i
        for (row in 0 until rows) for (column in 0 until columns) {
            var sum = 0f
            for (dy in -1..1) for (dx in -1..1) sum += copy[fold(row + dy, rows) * columns + fold(column + dx, columns)]
            values[row * columns + column] = sum / 9
        }
    }

    /** Moyenne dans un carré de [reach] cases de chaque côté. Au bord, la dernière case est répétée. */
    private fun around(values: FloatArray, reach: Int): FloatArray {
        val across = FloatArray(cells); val out = FloatArray(cells)
        for (row in 0 until rows) for (column in 0 until columns) {
            var sum = 0f
            for (d in -reach..reach) sum += values[row * columns + (column + d).coerceIn(0, columns - 1)]
            across[row * columns + column] = sum
        }
        for (row in 0 until rows) for (column in 0 until columns) {
            var sum = 0f
            for (d in -reach..reach) sum += across[(row + d).coerceIn(0, rows - 1) * columns + column]
            out[row * columns + column] = sum / ((2 * reach + 1) * (2 * reach + 1))
        }
        return out
    }

    /** Les places d'un carré le long d'un côté de l'image : il peut dépasser un peu, pour qu'une main au bord ne soit pas au bord du carré. */
    private fun starts(length: Int, side: Int): List<Int> {
        if (side >= length) return listOf(Math.floorDiv(length - side, 2))
        val out = if (side < 480) (side * 0.22).toInt() else 0
        val room = length - side + 2 * out
        val steps = ceil(room / (side * 0.5)).toInt()
        return List(steps + 1) { room * it / steps - out }
    }

    private fun tile(x: Int, y: Int, size: Int) = SIDES[size].let { side -> Tile(Square(x + side / 2.0, y + side / 2.0, side.toDouble()), size, PALMS.indices.mapNotNull { p ->
        val sharp = sharpness(side / PALMS[p]).takeIf { it >= 0.15f } ?: return@mapNotNull null
        // Une main coupée par le bord du carré se voit mal ; coupée par le bord de l'image, on n'y peut rien.
        fun margin(at: Double, start: Int, length: Int): Double {
            val before = at - start; val after = start + side - at; val least = minOf(before, after)
            return if (side >= length || least > 0 && (start < 0 && before < after || start + side > length && before > after)) Double.MAX_VALUE else least
        }
        fun odds(cell: Int): Float {
            val room = (minOf(margin(x(cell), x, width), margin(y(cell), y, height)) / (PALMS[p] * 0.7)).coerceIn(0.0, 1.0)
            return sharp * if (room >= 0.999) 1f else (room * 0.5).toFloat()
        }
        val all = FloatArray(cells) { odds(it) }
        val inside = all.indices.filter { all[it] > 0 }
        val left = inside.minOf { it % columns }; val wide = inside.maxOf { it % columns } - left + 1
        val top = inside.first() / columns; val tall = inside.last() / columns - top + 1
        Sees(p, left, top, wide, FloatArray(wide * tall) { all[(top + it / wide) * columns + left + it % wide] })
    }) }

    /** Chance qu'une main soit trouvée quand le côté du carré fait [ratio] fois sa paume : mesurée sur de vraies photos. */
    private fun sharpness(ratio: Double): Float {
        val i = RATIOS.indexOfFirst { it >= ratio }
        if (i <= 0) return if (i == 0) FOUND.first() else FOUND.last()
        return (FOUND[i - 1] + (FOUND[i] - FOUND[i - 1]) * (ratio - RATIOS[i - 1]) / (RATIOS[i] - RATIOS[i - 1])).toFloat()
    }

    internal companion object {
        const val CELL = 20
        const val FINE = 5 // Une case fait 5 points de l'image réduite.
        private val SIDES = intArrayOf(640, 480, 320, 230, 165)
        val PALMS = doubleArrayOf(20.0, 32.0, 45.0, 64.0, 100.0)
        private val PRIOR = floatArrayOf(0.09f, 0.17f, 0.25f, 0.27f, 0.22f)
        private val REACH = intArrayOf(1, 2, 3, 4, 6) // Taille d'une main de cette paume, en cases de chaque côté.
        private val RATIOS = doubleArrayOf(1.8, 3.0, 4.0, 5.5, 7.0, 9.0, 11.0, 14.0, 18.0, 24.0, 32.0)
        private val FOUND = floatArrayOf(0f, 0.78f, 0.86f, 0.91f, 0.89f, 0.85f, 0.76f, 0.61f, 0.42f, 0.21f, 0.05f)
        private const val START = 1f
        private const val CALM = 0.015f // Chance qu'une main soit là sans que rien n'ait bougé.
        private const val MOVED = 0.5f
        private const val LOST = 0.35f
        private const val FULL = 0.22f // Une petite tache qui bouge n'est sans doute pas une grande main.
        private const val UNLIKELY = 0.12f
        private const val LEAST_MOTION = 0.03f
        private const val FADE = 1_200f
        private const val FOLLOW = 200f
        private const val SAME_AGAIN = 0.4f
        private const val RETRY = 1_000f
        private const val RETRY_MOVED = 300f
        private const val AGAIN = 1_200f
        private const val REST = 5_000f
    }
}

/** Compare deux images réduites, une fois effacés le bruit de la caméra et les tremblements du téléphone. */
private class Grain(private val wide: Int, private val high: Int) {
    /** Une image réduite, avec la moyenne de chaque colonne et de chaque ligne. */
    private inner class Shot(val points: FloatArray = FloatArray(wide * high), val across: FloatArray = FloatArray(wide), val along: FloatArray = FloatArray(high), val at: Long)
    private var old = listOf<Shot>()
    private val moved = FloatArray(wide * high)
    private val counts = IntArray(LEVELS)
    private val lefts = IntArray(wide)
    private val rights = IntArray(wide)

    /** Remplit [out] (une valeur de 0 à 1 par case) avec ce qui a bougé. */
    fun motion(picture: Picture, nowMs: Long, out: FloatArray) {
        val past = old.lastOrNull { nowMs - it.at >= GAP_MS } ?: old.firstOrNull()
        val (stale, recent) = old.partition { nowMs - it.at >= KEEP_MS }
        val now = stale.firstOrNull { it !== past }?.let { Shot(it.points, it.across, it.along, nowMs) } ?: Shot(at = nowMs)
        picture.gray(Search.CELL / Search.FINE, wide, high, now.points)
        average(now)
        old = recent + now
        out.fill(0f)
        if (past == null) return
        val a = now.points; val b = past.points
        val dx = slide(now.across, past.across); val dy = slide(now.along, past.along)
        gap(a, b, dx, dy)
        val drift = middle { moved[it] } // La lumière a changé partout : ce n'est pas un mouvement.
        for (i in moved.indices) moved[i] = abs(moved[i] - drift)
        val noise = maxOf(2.5f, 3.5f * middle { moved[it] })
        val lines = known(high, dy); val points = known(wide, dx)
        for (y in lines) for (x in points) {
            val i = y * wide + x; val here = a[i]
            if (moved[i] <= noise) continue // Presque tous les points, quand presque rien ne bouge.
            val across = maxOf(if (x > 0) abs(here - a[i - 1]) else 0f, if (x < wide - 1) abs(a[i + 1] - here) else 0f)
            val along = maxOf(if (y > 0) abs(here - a[i - wide]) else 0f, if (y < high - 1) abs(a[i + wide] - here) else 0f)
            val left = moved[i] - 0.5f * (across + along) - noise // Un contour bouge un peu à chaque tremblement.
            if (left > 0) out[y / Search.FINE * (wide / Search.FINE) + x / Search.FINE] += left / (Search.FINE * Search.FINE)
        }
        for (i in out.indices) out[i] = (out[i] / FULL_MOTION).coerceAtMost(1f)
    }

    private fun average(shot: Shot) {
        shot.across.fill(0f)
        for (y in 0 until high) {
            var sum = 0f
            for (x in 0 until wide) { val point = shot.points[y * wide + x]; shot.across[x] += point; sum += point }
            shot.along[y] = sum / wide
        }
        for (x in 0 until wide) shot.across[x] /= high
    }

    /** De combien l'image d'avant a glissé, d'après ses moyennes. */
    private fun slide(now: FloatArray, past: FloatArray): Float {
        val n = now.size - 1
        val gaps = FloatArray(2 * FAR + 1) { k ->
            val d = k - FAR
            var sum = 0f
            for (i in FAR until n - FAR) sum += abs((now[i + 1] - now[i]) - (past[i + d + 1] - past[i + d]))
            sum / (n - 2 * FAR)
        }
        val best = gaps.indices.minBy { gaps[it] }
        if (best == 0 || best == gaps.lastIndex) return if (gaps[best] > 0.9f * gaps[FAR]) 0f else (best - FAR).toFloat()
        val left = gaps[best - 1]; val middle = gaps[best]; val right = gaps[best + 1]
        return best - FAR + ((left - right) / (2 * maxOf(maxOf(left, right) - middle, 1e-6f))).coerceIn(-0.5f, 0.5f)
    }

    /** Les points qui étaient déjà dans l'image d'avant. Ce qui entre par le bord quand le téléphone bouge n'a pas bougé : on ne le voyait pas. */
    private fun known(length: Int, slid: Float) = maxOf(0, ceil(-slid).toInt())..minOf(length - 1, floor(length - 1 - slid).toInt())

    /** Ce qui a changé d'une image à l'autre, une fois l'ancienne remise en face : chaque point y est un mélange de quatre. En dehors de l'image, le bord est répété. */
    private fun gap(now: FloatArray, past: FloatArray, dx: Float, dy: Float) {
        val left = floor(dx).toInt(); val across = dx - left
        val top = floor(dy).toInt(); val along = dy - top
        for (x in 0 until wide) { lefts[x] = (x + left).coerceIn(0, wide - 1); rights[x] = (x + left + 1).coerceIn(0, wide - 1) }
        for (y in 0 until high) {
            val above = (y + top).coerceIn(0, high - 1) * wide; val below = (y + top + 1).coerceIn(0, high - 1) * wide
            for (x in 0 until wide) {
                val x0 = lefts[x]; val x1 = rights[x]
                val upper = past[above + x0] * (1 - across) + past[above + x1] * across
                val lower = past[below + x0] * (1 - across) + past[below + x1] * across
                moved[y * wide + x] = now[y * wide + x] - (upper * (1 - along) + lower * along)
            }
        }
    }

    /** La valeur du milieu, au quart près, sans trier. */
    private inline fun middle(value: (Int) -> Float): Float {
        counts.fill(0)
        for (i in 0 until wide * high) counts[((value(i) + 256) * 4 + 0.5f).toInt().coerceIn(0, LEVELS - 1)]++
        var left = wide * high / 2; var level = 0
        while (left >= counts[level]) left -= counts[level++]
        return level / 4f - 256
    }

    private companion object {
        const val LEVELS = 2_048
        const val FAR = 6
        const val KEEP_MS = 200L
        const val GAP_MS = 60L
        const val FULL_MOTION = 5f
    }
}
