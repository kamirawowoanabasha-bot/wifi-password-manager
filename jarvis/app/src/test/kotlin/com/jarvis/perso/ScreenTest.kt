package com.jarvis.perso

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class ScreenTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun shot(name: String) {
        val file = File("build/screens/$name.png").apply { parentFile.mkdirs() }
        file.outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `l'ecran s'affiche`() {
        rule.onNodeWithText("Jarvis est éteint").assertExists()
        shot("1-accueil")
        rule.onNodeWithText("Intelligence (gratuit)").performScrollTo(); shot("2-installation")
        rule.onNodeWithText("Écoute précise (gratuit)").performScrollTo(); shot("2b-ecoute")
        rule.onNode(hasText("Écran d'accueil", substring = true)).performScrollTo(); shot("3-exemples")
    }
}
