package com.jarvis.perso

import android.content.res.AssetManager
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** Un petit réseau rangé dans l'application, lancé directement sur un seul cœur. À n'utiliser que dans un seul fil à la fois. */
internal class LiteNet(assets: AssetManager, path: String, inputs: Int, outputs: List<Int>) : AutoCloseable {
    private val interpreter = Interpreter(
        assets.openFd(path).use { file -> file.createInputStream().channel.use { it.map(FileChannel.MapMode.READ_ONLY, file.startOffset, file.declaredLength) } },
        Interpreter.Options().setNumThreads(1).setUseXNNPACK(true),
    )
    private val input = floats(inputs)
    private val outputs = outputs.map(::floats)

    init {
        // Un modèle d'une autre version rendrait n'importe quoi sans prévenir.
        check(interpreter.getInputTensor(0).numElements() == inputs && outputs.indices.all { interpreter.getOutputTensor(it).numElements() == outputs[it] }) { "Modèle inattendu : $path" }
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
