package com.jarvis.perso.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

class HandWatcherTest {
    private fun of(gesture: Gesture?) = Example.of(gesture)

    /** Montre ces mains jusqu'à ce que leur geste soit lu ; renvoie le nombre d'images qu'il a fallu. */
    private fun Scene.until(gesture: Gesture, vararg hands: Example): Int = (1..60).firstOrNull { show(*hands).gesture == gesture } ?: 99

    @Test fun `trouve la main partout dans l'image, meme petite, au bord ou a gauche`() {
        for (palm in listOf(20.0, 35.0, 60.0, 110.0)) for (x in listOf(0.0, 0.25, 0.5, 0.75, 1.0)) for (y in listOf(0.0, 0.5, 1.0)) {
            val scene = Scene()
            repeat(15) { scene.show() }
            // Toute la main dans l'image, contre le bord.
            val hand = of(Gesture.POINT_UP).at(palm * 1.3 + x * (480 - palm * 2.6), palm * 1.6 + y * (640 - palm * 3.2), palm)
            val images = scene.until(Gesture.POINT_UP, hand)
            assertTrue("paume de $palm, à $x $y : vue en $images images", images <= if (palm < 30) 9 else 5)
        }
    }

    @Test fun `trouve aussi une main deja la quand la camera s'ouvre`() {
        for (palm in listOf(35.0, 60.0, 110.0)) for (x in listOf(120.0, 240.0, 360.0)) {
            val images = Scene().until(Gesture.POINT_UP, of(Gesture.POINT_UP).at(x, 250.0, palm))
            assertTrue("paume de $palm, à $x : vue en $images images", images <= 15)
        }
    }

    @Test fun `se repose quand rien ne bouge, et une seule lecture suffit pour suivre une main`() {
        val scene = Scene()
        repeat(60) { scene.show() }
        var before = scene.runs
        repeat(150) { scene.show() } // Dix secondes.
        assertTrue("${scene.runs - before} regards pour rien en dix secondes", scene.runs - before <= 15)

        scene.until(Gesture.VICTORY, of(Gesture.VICTORY).at(200.0, 300.0))
        before = scene.runs
        repeat(15) { assertEquals(Gesture.VICTORY, scene.show(of(Gesture.VICTORY).at(200.0 + it * 4, 300.0)).gesture) }
        assertEquals("une main suivie se relit en un seul calcul", 15, scene.runs - before)

        // Une main posée, immobile : plus qu'un coup d'œil par seconde.
        val resting = of(null).at(200.0, 300.0)
        repeat(90) { scene.show(resting) }
        before = scene.runs
        repeat(150) { scene.show(resting) }
        assertTrue("${scene.runs - before} calculs pour une main posée en dix secondes", scene.runs - before <= 30)
    }

    @Test fun `ni le telephone qui bouge ni la lumiere qui change ne trompent le regard`() {
        // Tenu à la main, il glisse doucement devant une pièce où rien ne bouge.
        for (step in listOf(4.0, 10.0)) {
            val scene = Scene().also { it.slid = 0.0 to 0.0 }
            repeat(60) { scene.show() }
            val before = scene.runs
            repeat(60) { scene.slid = it * step to it * step * 0.6; scene.show() }
            assertTrue("glisse de $step : ${scene.runs - before} regards pour rien en quatre secondes", scene.runs - before <= 15)
        }
        // Une lampe qui clignote ne cache pas la main qui arrive.
        val lamp = Scene()
        fun blink(image: Int, vararg hands: Example) = lamp.apply { light = if (image % 2 == 0) 45f else 0f }.show(*hands)
        repeat(60) { blink(it) }
        val images = (60..120).first { blink(it, of(Gesture.POINT_UP).at(120.0, 250.0, palm = 35.0)).gesture == Gesture.POINT_UP } - 59
        assertTrue("vue en $images images", images <= 5)
    }

    @Test fun `une main qui saute d'une image a l'autre n'est pas perdue`() {
        for (guard in listOf(false, true)) {
            val scene = Scene().also { it.guard = guard }
            fun at(x: Double, y: Double) = of(Gesture.VICTORY).at(x, y, palm = 45.0)
            assertTrue(scene.until(Gesture.VICTORY, at(100.0, 200.0)) <= 15)
            for ((x, y) in listOf(180.0 to 200.0, 180.0 to 280.0, 260.0 to 280.0, 260.0 to 360.0)) assertEquals("en $x $y, guet : $guard", Gesture.VICTORY, scene.show(at(x, y)).gesture)
        }
    }

    @Test fun `deux mains qui se rejoignent n'en font plus qu'une`() {
        val scene = Scene()
        val resting = of(null).at(330.0, 300.0)
        fun active(x: Double) = of(Gesture.POINT_UP).at(x, 300.0)
        repeat(20) { scene.show(resting) }
        assertTrue(scene.until(Gesture.POINT_UP, resting, active(130.0)) <= 6)
        // La deuxième vient se mettre devant la première, et la cache.
        for (step in 1..10) scene.show(resting, active(130.0 + step * 20))
        repeat(5) { scene.show(active(330.0)) }
        val before = scene.runs
        repeat(15) { assertEquals(Gesture.POINT_UP, scene.show(active(330.0)).gesture) }
        assertEquals("elle n'est lue qu'une fois par image", 15, scene.runs - before)
    }

    @Test fun `la bonne main est choisie`() {
        val resting = of(null).at(110.0, 420.0)
        val active = of(Gesture.VICTORY).at(350.0, 200.0)
        val scene = Scene()
        repeat(30) { scene.show(resting) }
        assertTrue("une main posée ne cache pas l'autre", scene.until(Gesture.VICTORY, resting, active) <= 6)
        assertTrue("et peu importe laquelle est arrivée la première", Scene().run { repeat(10) { show(active) }; until(Gesture.VICTORY, active, resting) } <= 2)
        // Deux mains posées, et la troisième, celle de quelqu'un d'autre, fait un geste.
        val both = arrayOf(resting, of(null).at(350.0, 520.0))
        assertTrue(Scene().run { repeat(60) { show(*both) }; until(Gesture.VICTORY, *both, active) } <= 8)
    }

    @Test fun `un geste garde trop longtemps n'en est plus un`() {
        val fist = of(Gesture.FIST).at(120.0, 420.0)
        val scene = Scene()
        scene.until(Gesture.FIST, fist)
        repeat(20) { assertEquals(Gesture.FIST, scene.show(fist).gesture) }
        repeat(20) { scene.show(fist) }
        assertNull("une main posée ressemble souvent à un poing", scene.show(fist).gesture)
        assertTrue("elle ne cache pas l'autre", scene.until(Gesture.POINT_UP, fist, of(Gesture.POINT_UP).at(350.0, 200.0)) <= 6)
        // Le son qui glisse et la page qui défile se gardent plus longtemps.
        for ((gesture, images) in listOf(Gesture.THUMB_UP to 50, Gesture.POINT_UP to 150)) {
            val kept = Scene().also { it.until(gesture, of(gesture).at(240.0, 300.0)) }
            repeat(images) { assertEquals(gesture, kept.show(of(gesture).at(240.0, 300.0)).gesture) }
        }
    }

    @Test fun `un visage pris pour un poing ne compte pas`() {
        val fist = of(Gesture.FIST).at(240.0, 300.0)
        val face = Scene().also { it.sure = 0.7f }
        repeat(30) { assertNull(face.show(fist).gesture) }
        // Un peu flou ou lointain, un vrai poing compte encore.
        assertTrue(Scene().also { it.sure = 0.92f }.until(Gesture.FIST, fist) <= 15)
        // Une main bien vue reste une main sur une image floue, mais pas longtemps : elle a pu laisser sa place à un visage.
        val scene = Scene().also { it.until(Gesture.FIST, fist) }
        scene.sure = 0.7f
        assertEquals(Gesture.FIST, scene.show(fist).gesture)
        repeat(8) { scene.show(fist) }
        assertNull(scene.show(fist).gesture)
    }

    @Test fun `occupe ailleurs, il cherche moins souvent mais lit aussi bien`() {
        fun searches(busy: Boolean = false, guard: Boolean = false) = Scene().also { it.busy = busy; it.guard = guard }.run { repeat(15) { show() }; runs }
        assertTrue("${searches(busy = true)} au lieu de ${searches()}", searches(busy = true) <= searches() / 2)
        assertTrue("quand il guette aussi : ${searches(guard = true)} au lieu de ${searches()}", searches(guard = true) <= searches() / 2)
        val scene = Scene().also { it.busy = true }
        assertTrue(scene.until(Gesture.OPEN_PALM, of(Gesture.OPEN_PALM).at(200.0, 300.0)) <= 15)
        val before = scene.runs
        repeat(15) { assertEquals(Gesture.OPEN_PALM, scene.show(of(Gesture.OPEN_PALM).at(200.0 + it * 4, 300.0)).gesture) }
        assertEquals(15, scene.runs - before)
    }

    @Test fun `dit ce qui ne va pas`() {
        fun look(vararg hands: Example) = Scene().run { repeat(10) { show() }; repeat(12) { show(*hands) }; show(*hands) }
        assertEquals("Je ne vois pas de main", look().advice)
        look(of(Gesture.VICTORY).at(240.0, 320.0, palm = 15.0)).let { assertNull(it.gesture); assertEquals("Ta main est trop loin", it.advice) }
        val palm = of(Gesture.OPEN_PALM)
        look(Example(null, !palm.left, palm.chances, palm.at(240.0, 320.0).hand.points)).let { assertNull("le dos de la main", it.gesture); assertTrue(it.advice, "paume" in it.advice) }
        // Elle sort peu à peu de l'image.
        val scene = Scene()
        val advice = List(40) { scene.show(palm.at(430.0 + it * 3, 320.0, palm = 100.0)).advice }
        assertTrue("$advice", advice.any { "sort de l'image" in it })
    }

    @Test fun `une main qui passe ne compte pas`() {
        val scene = Scene()
        fun at(x: Double) = scene.show(of(Gesture.OPEN_PALM).at(x, 320.0))
        repeat(10) { at(100.0) }
        repeat(4) { assertTrue("elle file", at(140.0 + it * 40).moving) }
        assertTrue(at(300.0).advice, "bouge moins vite" in at(340.0).advice)
        repeat(3) { at(340.0) }
        assertTrue("un léger tremblement est permis", !at(345.0).moving && !at(338.0).moving)
    }

    @Test fun `quand il guette, seul le ✌️ compte`() {
        val scene = Scene().also { it.guard = true }
        repeat(30) { assertNull(scene.show(of(Gesture.OPEN_PALM).at(120.0, 320.0)).gesture) }
        assertTrue(scene.until(Gesture.VICTORY, of(Gesture.OPEN_PALM).at(120.0, 320.0), of(Gesture.VICTORY).at(350.0, 200.0)) <= 9)
    }

    @Test fun `telephone couche sans que l'ecran tourne`() {
        // La caméra voit alors la main couchée : l'image doit faire un quart de tour pour être droite.
        val known = Example.all.filter { it.gesture != null }
        val all = known + known.filter { it.gesture == Gesture.THUMB_UP }.map { it.turned(2, Gesture.THUMB_DOWN) }
        for (quarters in listOf(1, 3)) {
            val right = all.count { example ->
                val hand = example.turned(4 - quarters).at(240.0, 320.0)
                val seen = Scene().run { repeat(4) { show(hand, quarters = quarters) }; show(hand, quarters = quarters).gesture }
                assertTrue("${example.gesture} pris pour $seen", seen == null || seen == example.gesture)
                seen != null
            }
            assertTrue("$right sur ${all.size}", right >= all.size * 0.9)
        }
    }

    // --- Ce qui traduit l'image et les réponses des réseaux ---

    @Test fun `les points d'une main reviennent a leur place`() {
        val hand = of(Gesture.LOVE).at(300.0, 200.0).hand
        val square = Palms.reach(hand)
        for (i in 0 until Hand.POINTS) assertTrue("la main tient dans le carré", hypot(hand.x(i) - square.x, hand.y(i) - square.y) < square.side * 0.75)
        val scene = Scene().also { it.hands = listOf(of(Gesture.LOVE).at(300.0, 200.0)) }
        val points = FloatArray(63)
        scene.square(square, HandNets.HAND_IMAGE, FloatArray(0)); scene.points(FloatArray(0), points, FloatArray(2))
        Palms.place(points, square).forEachIndexed { i, value -> assertEquals(hand.points[i], value, 0.05f) }
    }

    @Test fun `une paume vue plusieurs fois n'en fait qu'une`() {
        val boxes = FloatArray(Palms.SPOTS * Palms.NUMBERS); val scores = FloatArray(Palms.SPOTS) { -9f }
        fun put(spot: Int, x: Float, y: Float, side: Float, sure: Float) {
            val spotX = (spot / 2 % 24 + 0.5f) / 24; val spotY = (spot / 2 / 24 + 0.5f) / 24; val at = spot * Palms.NUMBERS
            // Le poignet en bas, la base du majeur en haut : une main droite.
            floatArrayOf(x - spotX, y - spotY, side, side, x - spotX, y + side / 2 - spotY, 0f, 0f, x - spotX, y - side / 2 - spotY).forEachIndexed { i, value -> boxes[at + i] = value * 192 }
            scores[spot] = sure
        }
        put(300, 0.25f, 0.25f, 0.2f, 2f); put(302, 0.27f, 0.25f, 0.2f, 2f); put(900, 0.75f, 0.75f, 0.1f, 1f)
        val palms = Palms.decode(boxes, scores, Square(200.0, 300.0, 100.0), most = 2)
        assertEquals(2, palms.size)
        assertEquals(200 + (0.26 - 0.5) * 100, palms[0].x, 0.01); assertEquals(275.0, palms[0].y, 0.01)
        assertEquals("on lit au-dessus de la paume, vers les doigts", 265.0, palms[0].reach().y, 0.01)
        assertEquals(52.0, palms[0].reach().side, 0.01)
        assertEquals(225.0, palms[1].x, 0.01)
        assertEquals(1, Palms.decode(boxes, scores, Square(200.0, 300.0, 100.0), most = 1).size)
    }

    /** Le même pour toutes les images, comme dans l'application. */
    private val scratch = Scratch()

    /** Une image droite de 48 sur 64, avec un coin rouge en haut à gauche, un coin bleu en bas à droite et un dégradé, vue par une caméra couchée. */
    private fun picture(turns: Int, step: Int = 1, extra: Int = 0, zoom: Int = 1): CameraPicture {
        val w = 48 * zoom; val h = 64 * zoom
        fun rgb(x: Int, y: Int) = when { x < w / 3 && y < h / 4 -> Triple(220, 30, 30); x >= w * 2 / 3 && y >= h * 3 / 4 -> Triple(20, 40, 210); else -> Triple(40 + 160 * x / w, 40 + 160 * x / w, 40 + 160 * x / w) }
        val wide = if (turns % 2 == 0) w else h; val high = if (turns % 2 == 0) h else w
        fun upright(x: Int, y: Int) = when (turns) { 0 -> x to y; 1 -> w - 1 - y to x; 2 -> w - 1 - x to h - 1 - y; else -> y to h - 1 - x }
        fun plane(wide: Int, high: Int, step: Int, value: (Int, Int) -> Double): Plane {
            val row = wide * step + extra
            return Plane(ByteArray(row * high) { 77 }.also { for (y in 0 until high) for (x in 0 until wide) it[y * row + x * step] = value(x, y).roundToInt().toByte() }, row, step)
        }
        fun at(x: Int, y: Int) = upright(x, y).let { (a, b) -> rgb(a, b) }
        val light = plane(wide, high, 1) { x, y -> at(x, y).let { (r, g, b) -> 0.299 * r + 0.587 * g + 0.114 * b } }
        return CameraPicture(wide, high, turns, light, scratch) {
            plane(wide / 2, high / 2, step) { x, y -> at(x * 2, y * 2).let { (r, g, b) -> 128 - 0.169 * r - 0.331 * g + 0.5 * b } } to
                plane(wide / 2, high / 2, step) { x, y -> at(x * 2, y * 2).let { (r, g, b) -> 128 + 0.5 * r - 0.419 * g - 0.081 * b } }
        }
    }

    @Test fun `l'image est lue droite et en couleurs, dans tous les sens et tous les rangements`() {
        for (turns in 0..3) for ((step, extra) in listOf(1 to 0, 2 to 16)) for (zoom in listOf(1, 10, 20)) {
            val name = "tour $turns, pas $step, zoom $zoom"
            val picture = picture(turns, step, extra, zoom)
            assertEquals(name, 480 to 640, picture.width to picture.height)
            val out = FloatArray(32 * 32 * 3)
            fun color(x: Double, y: Double) = picture.square(Square(x, y, 60.0), 32, out).let { List(3) { c -> out[(16 * 32 + 16) * 3 + c] * 255 } }
            fun near(expected: List<Int>, seen: List<Float>) = assertTrue("$name : $seen au lieu de $expected", expected.indices.all { abs(expected[it] - seen[it]) < 8 })
            near(listOf(220, 30, 30), color(80.0, 80.0))
            near(listOf(20, 40, 210), color(400.0, 560.0))
            near(listOf(120, 120, 120), color(240.0, 320.0))
            assertTrue("$name : du noir dehors", color(-200.0, 320.0).all { it < 3 } && color(240.0, 900.0).all { it < 3 })
            // Un carré tourné d'un quart de tour montre en haut ce qui était à droite.
            picture.square(Square(240.0, 320.0, 640.0, Math.PI / 2), 32, out)
            assertTrue(name, out[(10 * 32 + 16) * 3] > out[(22 * 32 + 16) * 3])
            val gray = FloatArray(120 * 160)
            picture.gray(4, 120, 160, gray)
            assertTrue(name, (0 until 119).all { gray[80 * 120 + it] <= gray[80 * 120 + it + 1] + 0.01f })
            assertEquals(name, 0.299f * 220 + 0.701f * 30, gray[10 * 120 + 10], 2f)
        }
    }

    @Test fun `lire vite donne la meme image que lire point par point`() {
        val random = Random(4)
        // La lumière, le bleu et le rouge d'une image droite, un peu granuleuse.
        val shades = List(3) { p -> val small = if (p == 0) 1 else 2; Array(320 / small) { y -> IntArray(240 / small) { x -> (128 + 90 * sin(x * small / 17.0 + p) * cos(y * small / 23.0)).toInt() + random.nextInt(-12, 13) } } }
        /** La définition : le mélange des quatre points voisins, ou la moyenne de plusieurs quand il faut réduire. */
        fun slow(p: Int, square: Square, n: Int): FloatArray {
            val plane = shades[p]; val scale = plane.size / 640.0; val side = square.side * scale
            val many = (side / n).roundToInt().coerceIn(1, 4)
            fun point(x: Int, y: Int) = plane.getOrNull(y)?.getOrNull(x)?.toDouble() ?: if (p == 0) 0.0 else 128.0
            return FloatArray(n * n) { i ->
                List(many * many) { k ->
                    val u = ((i % n + (k % many + 0.5) / many) / n - 0.5) * side; val v = ((i / n + (k / many + 0.5) / many) / n - 0.5) * side
                    val x = square.x * scale + u * cos(square.angle) - v * sin(square.angle); val y = square.y * scale + u * sin(square.angle) + v * cos(square.angle)
                    if (many > 1) point(floor(x).toInt(), floor(y).toInt()) else {
                        val left = floor(x - 0.5).toInt(); val top = floor(y - 0.5).toInt(); val across = x - 0.5 - left; val along = y - 0.5 - top
                        (point(left, top) * (1 - across) + point(left + 1, top) * across) * (1 - along) + (point(left, top + 1) * (1 - across) + point(left + 1, top + 1) * across) * along
                    }
                }.average().toFloat()
            }
        }
        for (turns in 0..3) {
            val planes = shades.map { shade ->
                val h = shade.size; val w = shade[0].size; val wide = if (turns % 2 == 0) w else h; val high = if (turns % 2 == 0) h else w
                Plane(ByteArray(wide * high) { val x = it % wide; val y = it / wide; when (turns) { 0 -> shade[y][x]; 1 -> shade[x][w - 1 - y]; 2 -> shade[h - 1 - y][w - 1 - x]; else -> shade[h - 1 - x][y] }.toByte() }, wide, 1)
            }
            val picture = CameraPicture(if (turns % 2 == 0) 240 else 320, if (turns % 2 == 0) 320 else 240, turns, planes[0], scratch) { planes[1] to planes[2] }
            repeat(40) { round ->
                val n = 32
                val square = Square(random.nextDouble(-60.0, 540.0), random.nextDouble(-60.0, 700.0), random.nextDouble(20.0, 640.0), if (round % 2 == 0) 0.0 else random.nextDouble(-4.0, 4.0))
                val seen = FloatArray(n * n * 3).also { picture.square(square, n, it) }
                val light = slow(0, square, n); val blue = slow(1, square, n / 2); val red = slow(2, square, n / 2)
                var gaps = 0f
                for (i in 0 until n * n) {
                    val at = i / n / 2 * (n / 2) + i % n / 2; val u = blue[at] - 128; val v = red[at] - 128
                    listOf(light[i] + 1.402f * v, light[i] - 0.344f * u - 0.714f * v, light[i] + 1.772f * u).forEachIndexed { c, value ->
                        val gap = abs((value / 255).coerceIn(0f, 1f) - seen[i * 3 + c])
                        assertTrue("tour $turns, $square, point $i : $gap", gap < 0.06)
                        gaps += gap
                    }
                }
                assertTrue("tour $turns, $square : ${gaps / seen.size}", gaps / seen.size < 0.0005)
            }
        }
    }
}
