package com.jarvis.perso.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GesturesTest {
    private class Example(val gesture: Gesture?, val left: Boolean, val chances: List<Float>, points: List<Float>) {
        val hand = Hand(points.toFloatArray(), left)
    }

    /** De vraies mains : points trouvés par MediaPipe sur des photos, geste, et calcul de référence fait en Python lors de l'apprentissage. */
    private val examples = javaClass.getResourceAsStream("/mains.txt")!!.bufferedReader().readLines().map { line ->
        val (gesture, side, chances, points) = line.split(' ')
        Example(Gesture.entries.find { it.name == gesture }, side == "Left", chances.split(',').map(String::toFloat), points.split(',').map(String::toFloat))
    }
    private val reader = HandReader()
    private val whole = View.whole(480, 640)

    private fun hand(gesture: Gesture) = examples.first { it.gesture == gesture }.hand
    private fun Hand.edit(change: (axis: Int, value: Float) -> Float) = { left: Boolean -> Hand(FloatArray(points.size) { change(it % 3, points[it]) }, left) }

    /** Place la main au centre d'une image de 480 sur 640, avec une paume de [palm] pixels. */
    private fun Hand.placed(left: Boolean, palm: Double = 70.0, x: Double = 240.0, y: Double = 320.0): Hand {
        val zoom = palm / size
        val middleX = (0 until 21).map { points[it * 3] }.average(); val middleY = (0 until 21).map { points[it * 3 + 1] }.average()
        return edit { axis, value -> (when (axis) { 0 -> (value - middleX) * zoom + x; 1 -> (value - middleY) * zoom + y; else -> value * zoom }).toFloat() }(left)
    }
    private fun placed(gesture: Gesture, palm: Double = 70.0, x: Double = 240.0, y: Double = 320.0) = examples.first { it.gesture == gesture }.let { it.hand.placed(it.left, palm, x, y) }

    @Test fun `lit les vraies mains comme pendant l'apprentissage`() {
        assertEquals(37, examples.size)
        examples.forEach { example ->
            val read = reader.read(example.hand)
            read.forEachIndexed { i, chance -> assertEquals("${example.gesture} ${Gesture.entries[i]}", example.chances[i], chance, 0.002f) }
            val top = read.indices.maxBy { read[it] }
            assertEquals(example.gesture, Gesture.entries[top].takeIf { read[top] >= 0.55f })
        }
    }

    @Test fun `le geste ne depend ni de la distance, ni du miroir, mais du sens`() {
        examples.filter { it.gesture != null }.forEach { example ->
            val expected = reader.read(example.hand)
            val far = reader.read(example.hand.edit { _, value -> value / 4 + 3 }(example.left))
            val mirrored = reader.read(example.hand.edit { axis, value -> if (axis == 0) 640 - value else value }(!example.left))
            expected.indices.forEach { assertEquals(expected[it], far[it], 0.001f); assertEquals(expected[it], mirrored[it], 0.001f) }
        }
        examples.filter { it.gesture == Gesture.THUMB_UP }.forEach {
            val turned = reader.read(it.hand.turned(2))
            assertTrue("un pouce retourné est un pouce en bas", turned[Gesture.THUMB_DOWN.ordinal] > 0.5f)
        }
        examples.filter { it.gesture == Gesture.OPEN_PALM }.forEach {
            assertTrue("le dos de la main n'est pas ✋", reader.read(it.hand, palm = -it.hand.palm)[Gesture.OPEN_PALM.ordinal] < 0.5f)
        }
    }

    @Test fun `la bonne main est choisie`() {
        fun look(vararg hands: Hand) = HandWatcher().run { look(hands.toList(), whole, 640, 0); look(hands.toList(), whole, 640, 100) }
        val resting = examples.first { it.gesture == null }.let { it.hand.placed(it.left, x = 120.0) }
        assertEquals("une main posée ne cache pas l'autre", Gesture.VICTORY, look(resting, placed(Gesture.VICTORY, x = 340.0)).gesture)
        assertEquals(Gesture.VICTORY, look(placed(Gesture.VICTORY, x = 340.0), resting).gesture)
        assertNull(look(resting).gesture)
        assertEquals("Je ne vois pas de main", look().advice)
        look(placed(Gesture.VICTORY, palm = 12.0)).let { assertNull(it.gesture); assertEquals("Ta main est trop loin", it.advice) }
        look(placed(Gesture.OPEN_PALM, x = 470.0)).let { assertNull(it.gesture); assertTrue(it.advice, "sort de l'image" in it.advice) }
        val palm = examples.first { it.gesture == Gesture.OPEN_PALM }
        look(palm.hand.placed(!palm.left)).let { assertNull("le dos de la main", it.gesture); assertTrue(it.advice, "paume" in it.advice) }
    }

    @Test fun `une main qui passe ne compte pas`() {
        val watcher = HandWatcher()
        fun at(x: Double, ms: Long) = watcher.look(listOf(placed(Gesture.OPEN_PALM, x = x)), whole, 640, ms)
        assertTrue("elle vient d'apparaître", at(150.0, 0).moving)
        assertTrue(at(190.0, 100).moving)
        assertTrue(at(230.0, 200).advice, "ne bouge plus" in at(270.0, 300).advice)
        assertFalse("un léger tremblement est permis", at(276.0, 400).moving)
    }

    @Test fun `telephone couche sans que l'ecran tourne`() {
        // La caméra voit alors la main couchée : l'image doit faire un quart de tour pour être droite.
        val known = examples.filter { it.gesture != null }
        val upsideDown = examples.filter { it.gesture == Gesture.THUMB_UP }.map { Example(Gesture.THUMB_DOWN, it.left, it.chances, it.hand.turned(2).points.toList()) }
        for (quarters in listOf(1, 3)) {
            val right = (known + upsideDown).count { example ->
                val seen = HandWatcher().look(listOf(example.hand.turned(4 - quarters).placed(example.left)), whole, 640, 0, quarters).gesture
                assertTrue("${example.gesture} pris pour $seen", seen == null || seen == example.gesture)
                seen != null
            }
            assertTrue("$right sur ${known.size + upsideDown.size}", right >= (known.size + upsideDown.size) * 0.9)
        }
    }

    @Test fun `regarde de plus pres quand aucune main n'est vue`() {
        assertEquals(View(80, 160, 320, 320), View.center(480, 640))
        assertEquals(View(160, 80, 320, 320), View.center(640, 480))
        val close = View.center(480, 640)
        val watcher = HandWatcher()
        assertFalse(watcher.closer)
        watcher.look(emptyList(), whole, 640, 0); assertTrue(watcher.closer)
        watcher.look(emptyList(), close, 640, 100); assertFalse(watcher.closer)
        watcher.look(emptyList(), whole, 640, 200)
        val far = placed(Gesture.FIST, palm = 24.0)
        repeat(3) { watcher.look(listOf(far), close, 640, 300L + it * 80); assertTrue("reste sur la main trouvée", watcher.closer) }
        watcher.look(listOf(placed(Gesture.OPEN_PALM, palm = 24.0, x = 395.0)), close, 640, 600)
        assertFalse("la main sort du zoom : on revient à l'image entière", watcher.closer)
        watcher.look(listOf(placed(Gesture.OPEN_PALM)), whole, 640, 700); assertFalse(watcher.closer)
    }

    @Test fun `un geste doit etre tenu`() {
        /** Une image toutes les [gap] ms ; renvoie les instants où un geste part. */
        fun fire(vararg images: Pair<Gesture?, Float>, gap: Long = 80, moving: Boolean = false) = GestureFilter().let { filter ->
            images.mapIndexedNotNull { i, (gesture, score) -> filter.update(Sight(gesture, score, moving), i * gap)?.let { it to i * gap } }
        }
        fun held(gesture: Gesture?, count: Int, score: Float = 0.9f) = List(count) { gesture to score }.toTypedArray()
        val none = null to 0f

        assertEquals(listOf(Gesture.OPEN_PALM to 480L), fire(*held(Gesture.OPEN_PALM, 8)))
        assertEquals("plus long quand Jarvis hésite", listOf(Gesture.OPEN_PALM to 720L), fire(*held(Gesture.OPEN_PALM, 10, 0.55f)))
        assertEquals("le poing se tient un peu plus", listOf(Gesture.FIST to 720L), fire(*held(Gesture.FIST, 10)))
        assertEquals("trop bref", emptyList<Any>(), fire(*held(Gesture.FIST, 4), *held(null, 12)))
        assertEquals("la main bouge", emptyList<Any>(), fire(*held(Gesture.OPEN_PALM, 30), moving = true))
        val up = Gesture.POINT_UP to 0.8f
        assertEquals("deux images ratées ne remettent pas à zéro", listOf(Gesture.POINT_UP), fire(up, up, up, none, up, up, Gesture.OPEN_PALM to 0.6f, up, up, up, up).map { it.first })
        assertEquals("deux gestes mélangés ne font rien", emptyList<Any>(), fire(*Array(30) { if (it % 2 == 0) up else Gesture.VICTORY to 0.6f }))
        assertEquals("tenir la main ne fait pas pause puis lecture", 1, fire(*held(Gesture.OPEN_PALM, 60)).size)
        assertEquals("relâcher permet de recommencer", 2, fire(*held(Gesture.OPEN_PALM, 10), *held(null, 10), *held(Gesture.OPEN_PALM, 10)).size)
        assertEquals("tenir le pouce ne le redéclenche pas : le volume glisse", 1, fire(*held(Gesture.THUMB_UP, 60)).size)
        assertEquals("tenir ☝️ passe à la suite toutes les 1,5 s", listOf(480L, 2_000L, 3_520L), fire(*held(Gesture.POINT_UP, 50)).map { it.second })
        assertEquals("✌️ puis ☝️", listOf(Gesture.VICTORY, Gesture.POINT_UP), fire(*held(Gesture.VICTORY, 12), *held(null, 3), *held(Gesture.POINT_UP, 10)).map { it.first })
        assertEquals("images espacées sur un téléphone lent", 1, fire(*held(Gesture.VICTORY, 6), gap = 320).size)

        val thumb = GestureFilter()
        repeat(7) { thumb.update(Sight(Gesture.THUMB_UP, 0.9f), it * 80L) }
        assertEquals(Gesture.THUMB_UP, thumb.holding)
        thumb.update(Sight(Gesture.THUMB_UP, 0.9f, moving = true), 560); assertEquals("bouger en tenant le pouce n'arrête pas le son", Gesture.THUMB_UP, thumb.holding)
        thumb.update(Sight(null), 640); assertNull("main baissée", thumb.holding)
    }
}
