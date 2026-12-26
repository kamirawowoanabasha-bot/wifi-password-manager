package com.jarvis.perso.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GesturesTest {
    private val reader = HandReader()

    @Test fun `lit les vraies mains comme pendant l'apprentissage`() {
        assertEquals(37, Example.all.size)
        Example.all.forEach { example ->
            val read = reader.read(example.hand)
            read.forEachIndexed { i, chance -> assertEquals("${example.gesture} ${Gesture.entries[i]}", example.chances[i], chance, 0.002f) }
            val top = read.indices.maxBy { read[it] }
            assertEquals(example.gesture, Gesture.entries[top].takeIf { read[top] >= 0.5f })
        }
    }

    @Test fun `le geste ne depend ni de la distance, ni du miroir, mais du sens`() {
        Example.all.filter { it.gesture != null }.forEach { example ->
            val expected = reader.read(example.hand)
            val far = reader.read(example.edit({ _, value -> value / 4 + 3 }).hand)
            val mirrored = reader.read(example.edit({ axis, value -> if (axis == 0) 640 - value else value }, left = !example.left).hand)
            expected.indices.forEach { assertEquals(expected[it], far[it], 0.001f); assertEquals(expected[it], mirrored[it], 0.001f) }
        }
        Example.all.filter { it.gesture == Gesture.THUMB_UP }.forEach {
            assertTrue("un pouce retourné est un pouce en bas", reader.read(it.hand.turned(2))[Gesture.THUMB_DOWN.ordinal] > 0.5f)
        }
        Example.all.filter { it.gesture == Gesture.OPEN_PALM }.forEach {
            assertTrue("le dos de la main n'est pas ✋", reader.read(it.hand, palm = -it.hand.palm)[Gesture.OPEN_PALM.ordinal] < 0.5f)
        }
    }

    /** Une image toutes les [gap] ms ; renvoie les gestes partis, et quand. */
    private fun fire(vararg images: Sight, gap: Long = 66, guard: Boolean = false): List<Pair<Gesture, Long>> {
        val filter = GestureFilter().also { it.guard = guard }
        filter.update(Sight(null), -gap)
        return images.mapIndexedNotNull { i, sight -> filter.update(sight, i * gap)?.let { it to i * gap } }
    }
    private fun held(gesture: Gesture?, count: Int, score: Float = 0.95f, moving: Boolean = false, changed: Boolean = false) = Array(count) { Sight(gesture, score, moving, changed = changed) }
    private val nothing get() = emptyList<Pair<Gesture, Long>>()

    @Test fun `un geste doit etre tenu un court instant`() {
        fun delay(gesture: Gesture, score: Float = 0.95f, guard: Boolean = false) = fire(*held(gesture, 40, score), guard = guard).first().second
        assertTrue("le doigt part presque aussitôt", delay(Gesture.POINT_UP) in 100..200)
        assertTrue(delay(Gesture.OPEN_PALM) in 230..330)
        assertTrue("le poing, que fait aussi une main posée, se tient plus longtemps", delay(Gesture.FIST) in 530..660)
        assertTrue("plus long quand Jarvis hésite", delay(Gesture.OPEN_PALM, score = 0.55f) > delay(Gesture.OPEN_PALM) + 200)
        assertTrue("et quand il guette sans qu'on lui ait rien demandé", delay(Gesture.VICTORY, guard = true) > delay(Gesture.VICTORY) + 100)
        assertEquals("trop bref", nothing, fire(*held(Gesture.FIST, 5), *held(null, 15)))
        assertEquals("la main passe", nothing, fire(*held(Gesture.OPEN_PALM, 30, moving = true)))
        assertEquals("images espacées sur un téléphone lent", 1, fire(*held(Gesture.VICTORY, 6), gap = 320).size)
    }

    @Test fun `une image ratee n'efface pas le geste, deux gestes meles ne font rien`() {
        val palm = held(Gesture.OPEN_PALM, 3)
        assertEquals(listOf(Gesture.OPEN_PALM), fire(*palm, *held(null, 1), *palm, *held(Gesture.VICTORY, 1, 0.6f), *palm).map { it.first })
        assertEquals(nothing, fire(*Array(30) { Sight(if (it % 2 == 0) Gesture.OPEN_PALM else Gesture.VICTORY, 0.6f) }))
    }

    @Test fun `un geste garde ne part qu'une fois, puis repart des que la main l'a lache`() {
        assertEquals("tenir la main ne fait pas pause puis lecture", 1, fire(*held(Gesture.OPEN_PALM, 60)).size)
        assertEquals("tenir le pouce ne le redéclenche pas : le volume glisse", 1, fire(*held(Gesture.THUMB_UP, 60)).size)
        assertEquals(2, fire(*held(Gesture.OPEN_PALM, 8), *held(null, 8), *held(Gesture.OPEN_PALM, 8)).size)
        assertEquals("✌️ puis ☝️", listOf(Gesture.VICTORY, Gesture.POINT_UP), fire(*held(Gesture.VICTORY, 8), *held(null, 2), *held(Gesture.POINT_UP, 8)).map { it.first })
    }

    @Test fun `le doigt fait defiler a chaque fois, sans attendre`() {
        val up = held(Gesture.POINT_UP, 5)
        val threeTimes = List(3) { Gesture.POINT_UP }
        // Le doigt se baisse à peine un quart de seconde, de trois façons.
        assertEquals("replié", threeTimes, fire(*up, *held(null, 4, changed = true), *up, *held(null, 4, changed = true), *up).map { it.first })
        assertEquals("replié, et pris pour un poing", threeTimes, fire(*up, *held(Gesture.FIST, 4, changed = true), *up, *held(Gesture.FIST, 4, changed = true), *up).map { it.first })
        assertEquals("la main descend", threeTimes, fire(*up, *held(null, 5), *up, *held(null, 5), *up).map { it.first })
        assertEquals("une image floue n'est pas un deuxième geste", 1, fire(*up, *held(null, 1), *up).size)
        // Gardé : la page défile toute seule.
        val times = fire(*held(Gesture.POINT_UP, 60)).map { it.second }
        assertTrue("$times", times.size == 4 && times[1] - times[0] in 1_300..1_400 && times[2] - times[1] in 900..1_000)
        assertEquals("ce n'est pas « Retour »", listOf(Gesture.POINT_UP), fire(*up, *held(Gesture.FIST, 12, changed = true), *held(null, 9)).map { it.first })
        assertEquals("un vrai poing, après, compte quand même", listOf(Gesture.POINT_UP, Gesture.FIST), fire(*up, *held(Gesture.FIST, 24, changed = true)).map { it.first })
    }

    @Test fun `le son glisse tant que le pouce est la`() {
        val filter = GestureFilter()
        repeat(8) { filter.update(Sight(Gesture.THUMB_UP, 0.95f), it * 66L) }
        assertEquals(Gesture.THUMB_UP, filter.holding)
        filter.update(Sight(Gesture.THUMB_UP, 0.95f, moving = true), 530); assertEquals("bouger en tenant le pouce n'arrête pas le son", Gesture.THUMB_UP, filter.holding)
        filter.update(Sight(null), 600); assertNull("main baissée", filter.holding)
    }
}
