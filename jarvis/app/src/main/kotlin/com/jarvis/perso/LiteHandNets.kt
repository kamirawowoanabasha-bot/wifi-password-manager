package com.jarvis.perso

import android.content.Context
import com.jarvis.perso.core.Hand
import com.jarvis.perso.core.HandNets
import com.jarvis.perso.core.Palms
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * Les deux réseaux qui voient les mains (ceux de MediaPipe), lancés directement : un seul petit calcul suffit pour suivre une main,
 * et aucun quand rien ne bouge. À n'utiliser que dans un seul fil à la fois.
 */
class LiteHandNets(context: Context) : HandNets, AutoCloseable {
    private class Net(model: MappedByteBuffer, inputs: Int, outputs: List<Int>) : AutoCloseable {
        private val interpreter = Interpreter(model, Interpreter.Options().setNumThreads(1).setUseXNNPACK(true))
        private val input = floats(inputs)
        private val outputs = outputs.map(::floats)

        init {
            // Un modèle d'une autre version rendrait n'importe quoi sans prévenir.
            check(interpreter.getInputTensor(0).numElements() == inputs && outputs.indices.all { interpreter.getOutputTensor(it).numElements() == outputs[it] }) { "Modèle inattendu" }
        }

        fun run(image: FloatArray, vararg results: FloatArray) {
            input.clear()
            input.asFloatBuffer().put(image)
            outputs.forEach { it.clear() }
            interpreter.runForMultipleInputsOutputs(arrayOf(input), outputs.withIndex().associate { (i, buffer) -> i to buffer })
            results.forEachIndexed { i, result -> outputs[i].rewind(); outputs[i].asFloatBuffer().get(result) }
        }

        override fun close() = interpreter.close()
        private fun floats(count: Int) = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder())
    }

    private val palms = Net(map(context, "hand_detector.tflite"), square(HandNets.PALM_IMAGE), listOf(Palms.SPOTS * Palms.NUMBERS, Palms.SPOTS))
    private val points = Net(map(context, "hand_landmarks_detector.tflite"), square(HandNets.HAND_IMAGE), listOf(Hand.POINTS * 3, 1, 1, Hand.POINTS * 3))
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
    private fun map(context: Context, name: String): MappedByteBuffer = context.assets.openFd("models/$name").use { file ->
        file.createInputStream().channel.use { it.map(FileChannel.MapMode.READ_ONLY, file.startOffset, file.declaredLength) }
    }
}
