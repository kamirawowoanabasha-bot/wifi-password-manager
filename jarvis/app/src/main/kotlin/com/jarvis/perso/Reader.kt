package com.jarvis.perso

import android.content.Context
import android.graphics.Bitmap
import com.google.mlkit.common.MlKit
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.jarvis.perso.core.Box
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Ce qui est écrit sur l'image de l'écran : certaines applications dessinent leur texte sans le dire à Android. Tout se passe dans le téléphone, sans internet. */
object Reader {
    /** Une ligne lue, et sa place à l'écran. */
    class Print(val text: String, val box: Box)

    /** Remplacé dans les tests. */
    internal var read: suspend (PhoneControlService) -> List<Print> = { control -> control.picture()?.let { recognize(control, it) }.orEmpty() }

    private var reader: TextRecognizer? = null
    /** Les paroles sont écrites en grand : une image deux fois plus petite suffit, et c'est bien plus rapide. Sauf sur un petit écran. */
    private const val WIDTH = 540

    private suspend fun recognize(context: Context, picture: Bitmap): List<Print> = suspendCancellableCoroutine { continuation ->
        fun done(prints: List<Print>) { if (continuation.isActive) continuation.resume(prints) }
        runCatching {
            val eyes = reader ?: run { MlKit.initialize(context.applicationContext); TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }.also { reader = it }
            val shrink = (picture.width / WIDTH).coerceAtLeast(1)
            val small = if (shrink == 1) picture else Bitmap.createScaledBitmap(picture, picture.width / shrink, picture.height / shrink, true)
            eyes.process(InputImage.fromBitmap(small, 0))
                .addOnSuccessListener { found -> done(found.textBlocks.flatMap { it.lines }.mapNotNull { line -> line.boundingBox?.let { Print(line.text, Box(it.left * shrink, it.top * shrink, it.right * shrink, it.bottom * shrink)) } }) }
                .addOnFailureListener { done(emptyList()) }
        }.onFailure { done(emptyList()) }
    }
}
