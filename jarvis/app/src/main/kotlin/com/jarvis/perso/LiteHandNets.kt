package com.jarvis.perso

import android.content.Context
import com.jarvis.perso.core.Hand
import com.jarvis.perso.core.HandNets
import com.jarvis.perso.core.Palms

/**
 * Les deux réseaux qui voient les mains (ceux de MediaPipe), lancés directement : un seul petit calcul suffit pour suivre une main,
 * et aucun quand rien ne bouge. À n'utiliser que dans un seul fil à la fois.
 */
class LiteHandNets(context: Context) : HandNets, AutoCloseable {
    private val palms = LiteNet(context.assets, "models/hand_detector.tflite", square(HandNets.PALM_IMAGE), listOf(Palms.SPOTS * Palms.NUMBERS, Palms.SPOTS))
    private val points = LiteNet(context.assets, "models/hand_landmarks_detector.tflite", square(HandNets.HAND_IMAGE), listOf(Hand.POINTS * 3, 1, 1, Hand.POINTS * 3))
    private val here = FloatArray(1)
    private val right = FloatArray(1)

    override fun palms(image: FloatArray, boxes: FloatArray, scores: FloatArray) = palms.run(image, boxes, scores)

    override fun points(image: FloatArray, points: FloatArray, signs: FloatArray) {
        this.points.run(image, points, here, right)
        signs[0] = here[0]
        signs[1] = right[0]
    }

    override fun close() { palms.close(); points.close() }

    private fun square(side: Int) = side * side * 3
}
