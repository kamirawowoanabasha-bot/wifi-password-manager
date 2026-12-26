package com.jarvis.perso

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.pm.ActivityInfo
import android.content.ComponentName
import android.os.PowerManager
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowActivityManager
import java.io.File
import android.provider.Settings as AndroidSettings

/** L'accès Accessibilité ne doit pas être redemandé pour rien, et sa coupure doit être expliquée. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class KeepAliveTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun check(value: String?) { AndroidSettings.Secure.putString(app.contentResolver, AndroidSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES, value) }
    private fun shot(name: String) = File("build/screens/$name.png").apply { parentFile.mkdirs() }.outputStream().use {
        rule.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
    }

    @Test fun `distingue coche, decoche et rebranchement`() {
        assertTrue("elle te guide" in KeepAlive.controlProblem(app))
        listOf("Continuer", "Passer").forEach { rule.onNodeWithText(it).performClick(); rule.waitForIdle() }
        check("com.autre/.Service:com.jarvis.perso/.PhoneControlService")
        assertTrue("forme courte du nom", KeepAlive.controlChecked(app))
        assertTrue("quelques secondes" in KeepAlive.controlProblem(app))
        rule.mainClock.advanceTimeBy(1_500)
        rule.onNode(hasText("C'est bien coché", substring = true)).assertExists()

        Settings(app).hadControl = true
        check("com.autre/.Service")
        rule.mainClock.advanceTimeBy(1_500)
        rule.onNode(hasText("Android a décoché cet accès", substring = true)).performScrollTo()
        shot("4-decoche")
    }

    @Test fun `la batterie autorisee valide l'etape`() {
        assertEquals(false, KeepAlive.batteryAllowed(app))
        shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
        assertTrue(KeepAlive.batteryAllowed(app))
    }

    @Test fun `dit pourquoi l'appli s'est arretee`() {
        shadowOf(app.getSystemService(ActivityManager::class.java)).addApplicationExitInfo(
            ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder().setReason(ApplicationExitInfo.REASON_USER_REQUESTED).setDescription("stop com.jarvis.perso").setTimestamp(1_766_450_000_000).build(),
        )
        val stop = KeepAlive.lastStops(app).single()
        assertTrue(stop, stop.endsWith("fermée de force [10] (stop com.jarvis.perso)"))
    }

    @Test fun `absente des applis recentes`() {
        @Suppress("DEPRECATION") val info = app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), 0)
        assertTrue(info.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS != 0)
        assertNotNull(KeepAlive.brandTip("Xiaomi")); assertNull(KeepAlive.brandTip("Google"))
    }
}
