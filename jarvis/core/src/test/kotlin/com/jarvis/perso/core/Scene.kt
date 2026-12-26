package com.jarvis.perso.core

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Une vraie main, retrouvée par le réseau sur une photo : son geste, et ce que l'apprentissage en avait lu. */
internal class Example(val gesture: Gesture?, val left: Boolean, val chances: List<Float>, points: FloatArray) {
    val hand = Hand(points, left)

    fun edit(change: (axis: Int, value: Float) -> Float, left: Boolean = this.left) = Example(gesture, left, chances, FloatArray(hand.points.size) { change(it % 3, hand.points[it]) })
    fun turned(quarters: Int, gesture: Gesture? = this.gesture) = Example(gesture, left, chances, hand.turned(quarters).points)

    /** La même main ailleurs dans l'image, avec une paume de [palm] points. */
    fun at(x: Double, y: Double, palm: Double = 70.0): Example {
        val zoom = palm / hand.size
        return edit({ axis, value -> (when (axis) { 0 -> (value - hand.middleX) * zoom + x; 1 -> (value - hand.middleY) * zoom + y; else -> value * zoom }).toFloat() })
    }

    companion object {
        val all = Example::class.java.getResourceAsStream("/mains.txt")!!.bufferedReader().readLines().map { line ->
            val (gesture, side, chances, points) = line.split(' ')
            Example(Gesture.entries.find { it.name == gesture }, side == "Left", chances.split(',').map(String::toFloat), points.split(',').map(String::toFloat).toFloatArray())
        }
        fun of(gesture: Gesture?) = all.first { it.gesture == gesture }
    }
}

/**
 * Une scène imaginaire où l'on pose de vraies mains, et deux réseaux qui se comportent comme les vrais : une main trop petite dans le carré
 * regardé, ou coupée par son bord, leur échappe.
 */
internal class Scene(override val width: Int = 480, override val height: Int = 640) : Picture, HandNets {
    var hands = listOf<Example>()
    private var view = Square(0.0, 0.0, 1.0)
    private val watcher = HandWatcher(this)
    private var now = 0L

    /** Les carrés où l'on a cherché une paume. */
    val searched = mutableListOf<Square>()
    val runs get() = watcher.runs
    var guard by watcher::guard
    var busy by watcher::busy

    /** Certitude du réseau de voir une main. Pour un visage, elle est plus basse. */
    var sure = 0.98f

    /** De combien le téléphone a bougé : un décor plein de contours glisse d'autant. Sans cela, le mur est uni. */
    var slid: Pair<Double, Double>? = null

    /** Ce que la lumière ajoute partout. */
    var light = 0f

    /** Montre ces mains pendant une image. */
    fun show(vararg hands: Example, ms: Long = 66, quarters: Int = 0): Sight { this.hands = hands.toList(); now += ms; return watcher.look(this, now, quarters) }

    override fun gray(cell: Int, columns: Int, rows: Int, out: FloatArray) {
        for (row in 0 until rows) for (column in 0 until columns) {
            val x = (column + 0.5) * cell; val y = (row + 0.5) * cell
            val covered = hands.any { hypot(x - it.hand.middleX, y - it.hand.middleY) < it.hand.size }
            out[row * columns + column] = (if (covered) 190f else 90f + shelves(x, y)) + (row * 7 + column * 13) % 11 + light
        }
    }

    private fun shelves(x: Double, y: Double): Float {
        val (dx, dy) = slid ?: return 0f
        return (if ((x + dx).mod(170.0) < 30) 50f else 0f) + (if ((y + dy).mod(210.0) < 30) 35f else 0f)
    }

    override fun square(square: Square, n: Int, out: FloatArray) { view = square }

    override fun palms(image: FloatArray, boxes: FloatArray, scores: FloatArray) {
        searched += view
        boxes.fill(0f); scores.fill(-20f)
        for (hand in hands.map { it.hand }) {
            if (view.side / hand.size !in 2.0..13.0) continue
            // La paume, du poignet à la base des doigts, dans le carré regardé : de 0 à 1.
            fun x(i: Int) = (hand.x(i) - view.x) / view.side + 0.5
            fun y(i: Int) = (hand.y(i) - view.y) / view.side + 0.5
            val base = listOf(0, 1, 2, 5, 9, 13, 17)
            val left = base.minOf(::x); val right = base.maxOf(::x); val top = base.minOf(::y); val bottom = base.maxOf(::y)
            if (left < 0 || top < 0 || right > 1 || bottom > 1) continue
            val column = ((left + right) / 2 * 24).toInt(); val row = ((top + bottom) / 2 * 24).toInt()
            val spot = (row * 24 + column) * 2
            fun put(at: Int, value: Double) { boxes[spot * Palms.NUMBERS + at] = (value * HandNets.PALM_IMAGE).toFloat() }
            val spotX = (column + 0.5) / 24; val spotY = (row + 0.5) / 24
            put(0, (left + right) / 2 - spotX); put(1, (top + bottom) / 2 - spotY); put(2, right - left); put(3, bottom - top)
            put(4, x(0) - spotX); put(5, y(0) - spotY); put(8, x(9) - spotX); put(9, y(9) - spotY)
            scores[spot] = 3f
        }
    }

    override fun points(image: FloatArray, points: FloatArray, signs: FloatArray) {
        signs.fill(0f)
        val seen = hands.minByOrNull { hypot(it.hand.middleX - view.x, it.hand.middleY - view.y) } ?: return
        val hand = seen.hand
        if (hypot(hand.middleX - view.x, hand.middleY - view.y) > view.side * 0.45) return
        val c = cos(view.angle); val s = sin(view.angle)
        for (i in 0 until Hand.POINTS) {
            val dx = hand.x(i) - view.x; val dy = hand.y(i) - view.y
            points[i * 3] = (((dx * c + dy * s) / view.side + 0.5) * HandNets.HAND_IMAGE).toFloat()
            points[i * 3 + 1] = (((dy * c - dx * s) / view.side + 0.5) * HandNets.HAND_IMAGE).toFloat()
            points[i * 3 + 2] = (hand.z(i) / view.side * HandNets.HAND_IMAGE * 0.4).toFloat()
        }
        signs[0] = sure
        signs[1] = if (seen.left) 0.1f else 0.9f
    }
}
