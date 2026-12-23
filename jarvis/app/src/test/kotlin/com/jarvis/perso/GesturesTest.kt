package com.jarvis.perso

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import com.jarvis.perso.JarvisState.Phase
import com.jarvis.perso.core.EyesMode
import com.jarvis.perso.core.Gesture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController

/** ✌️ active les gestes sans rien dire, et la caméra s'éteint vraiment quand on le demande. */
@RunWith(RobolectricTestRunner::class)
class GesturesTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val camera = FakeEyes()
    private lateinit var show: (Gesture) -> Unit
    private lateinit var service: ServiceController<JarvisService>
    private val realEyes = JarvisService.newEyes

    private class FakeEyes : Eyes {
        override var guard = false
        var open = false
        override suspend fun watchGestures() { open = true }
        override suspend fun stopGestures() { open = false }
        override suspend fun photo(front: Boolean) = ByteArray(0)
        override fun release() { open = false }
    }

    @Before fun prepare() {
        JarvisService.micEnabled = false
        JarvisService.newEyes = { _, onGesture -> show = onGesture; camera }
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
    }

    @After fun clean() { service.destroy(); JarvisService.newEyes = realEyes }

    private fun start() {
        service = Robolectric.buildService(JarvisService::class.java, Intent())
        service.create().startCommand(0, 1)
        JarvisState.phase.value = Phase.WAITING // Sans micro, le chargement ne se termine pas.
        settle()
    }

    private fun settle() = shadowOf(Looper.getMainLooper()).idle()
    private fun after(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(seconds))
    private fun order(text: String) { service.withIntent(Intent().setAction(JarvisService.ACTION_TEXT).putExtra(JarvisService.EXTRA_TEXT, text)).startCommand(0, 2); settle() }
    private fun screen(on: Boolean) {
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(on)
        app.sendBroadcast(Intent(if (on) Intent.ACTION_SCREEN_ON else Intent.ACTION_SCREEN_OFF)); settle()
    }

    @Test fun `deux doigts activent les gestes sans parler`() {
        start()
        assertEquals(EyesMode.GUARD, JarvisState.eyes.value); assertTrue(camera.open); assertTrue(camera.guard)

        show(Gesture.FIST); settle()
        assertEquals("les autres gestes ne font rien avant ✌️", EyesMode.GUARD, JarvisState.eyes.value)
        assertEquals(Phase.WAITING, JarvisState.phase.value)

        show(Gesture.VICTORY); settle()
        assertEquals(EyesMode.ON, JarvisState.eyes.value); assertFalse(camera.guard)
        assertTrue(JarvisState.answer.value, JarvisState.answer.value.startsWith("Gestes activés"))
        after(5)
        show(Gesture.VICTORY); settle()
        assertEquals("refait, il écoute", Phase.LISTENING, JarvisState.phase.value)
    }

    @Test fun `apres deux doigts, chaque geste agit`() {
        val control = Robolectric.setupService(PhoneControlService::class.java)
        PhoneControlService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(control)
        val screen = shadowOf(control as AccessibilityService)
        try {
            start()
            show(Gesture.VICTORY)
            show(Gesture.POINT_UP); settle() // Sans attendre la fin de « Gestes activés ».
            assertEquals("☝️ glisse vers la suite", 1, screen.gesturesDispatched.size)
            assertEquals("Gestes activés.", JarvisState.answer.value)
            after(5)
            show(Gesture.FIST); settle()
            show(Gesture.VICTORY); settle()
            assertEquals(Phase.LISTENING, JarvisState.phase.value)
            show(Gesture.LOVE); settle()
            assertEquals("un geste passe avant l'écoute", Phase.WAITING, JarvisState.phase.value)
            assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_BACK, AccessibilityService.GLOBAL_ACTION_HOME), screen.globalActionsPerformed)
        } finally { control.onDestroy() }
    }

    @Test fun `sans accessibilite, un geste explique le probleme`() {
        start()
        show(Gesture.VICTORY); settle()
        assertTrue(JarvisState.answer.value, "Accessibilité" in JarvisState.answer.value)
        after(8)
        JarvisState.answer.value = ""
        show(Gesture.POINT_UP); settle()
        assertTrue(JarvisState.answer.value, "Accessibilité" in JarvisState.answer.value)
    }

    @Test fun `eteindre la camera l'eteint vraiment`() {
        start()
        order("éteins la caméra")
        assertEquals(EyesMode.OFF, JarvisState.eyes.value); assertFalse(camera.open)
        screen(false); screen(true)
        service.withIntent(Intent()).startCommand(0, 3); settle()
        assertFalse("elle ne se rallume pas toute seule", camera.open)
        order("active la caméra")
        assertEquals(EyesMode.ON, JarvisState.eyes.value)
        order("arrête les gestes")
        assertEquals(EyesMode.GUARD, JarvisState.eyes.value); assertTrue(camera.guard)
    }

    @Test fun `ecran eteint, la camera se coupe`() {
        start()
        screen(false); assertFalse(camera.open)
        screen(true); assertTrue(camera.open); assertEquals(EyesMode.GUARD, JarvisState.eyes.value)
    }

    @Test fun `reglage desactive ou camera refusee, rien ne s'ouvre`() {
        Settings(app).guardGesture = false
        start()
        assertFalse(camera.open)
        Settings(app).guardGesture = true
        service.withIntent(Intent().setAction(JarvisService.ACTION_GUARD)).startCommand(0, 2); settle()
        assertTrue(camera.open)
        Settings(app).guardGesture = false
        service.withIntent(Intent().setAction(JarvisService.ACTION_GUARD)).startCommand(0, 3); settle()
        assertFalse(camera.open)
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)
        Settings(app).guardGesture = true
        service.withIntent(Intent().setAction(JarvisService.ACTION_GUARD)).startCommand(0, 4); settle()
        assertFalse(camera.open)
    }
}
