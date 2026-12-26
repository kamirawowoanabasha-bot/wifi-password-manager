package com.jarvis.perso

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.Application
import android.content.Intent
import android.media.AudioManager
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
    private lateinit var hold: (Gesture) -> Unit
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
        JarvisService.newEyes = { _, onGesture, onHold -> show = onGesture; hold = onHold; camera }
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
            val finger = screen.gesturesDispatched.single().description().getStroke(0).path.approximate(1f) // Par point : quand, puis où.
            assertTrue("le doigt monte, donc la page descend", finger[finger.size - 1] < finger[2])
            assertEquals("Gestes activés.", JarvisState.answer.value)
            repeat(3) { show(Gesture.POINT_UP) }; settle()
            assertEquals("trois ☝️ de suite, trois pages : aucun n'attend que l'écran ait fini de bouger", 4, screen.gesturesDispatched.size)
            after(5)
            show(Gesture.FIST); settle()
            show(Gesture.VICTORY); settle()
            assertEquals(Phase.LISTENING, JarvisState.phase.value)
            show(Gesture.LOVE); settle()
            assertEquals("un geste passe avant l'écoute", Phase.WAITING, JarvisState.phase.value)
            assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_BACK, AccessibilityService.GLOBAL_ACTION_HOME), screen.globalActionsPerformed)
        } finally { control.onDestroy() }
    }

    @Test fun `la paume le fait taire`() {
        start()
        show(Gesture.VICTORY); after(5)
        for (phase in listOf(Phase.SPEAKING, Phase.WORKING)) {
            JarvisState.phase.value = phase
            show(Gesture.OPEN_PALM); settle()
            assertEquals("$phase", Phase.WAITING, JarvisState.phase.value)
        }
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

    @Test fun `tenir le pouce fait glisser le son, le baisser l'arrete`() {
        start()
        show(Gesture.VICTORY); after(5)
        val audio = app.getSystemService(AudioManager::class.java)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        fun level() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        fun frame(ms: Long = 60) = shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms))
        fun keep(gesture: Gesture, frames: Int) = List(frames) { hold(gesture); frame(); level() }
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)

        show(Gesture.THUMB_UP); settle()
        assertTrue("réagit tout de suite", level() >= 1)
        val rising = keep(Gesture.THUMB_UP, 20)
        assertTrue("$rising", rising.zipWithNext { a, b -> b - a }.all { it in 0..1 })
        assertTrue("à peu près la moitié après 1,2 s : $rising sur $max", rising.last() in max * 4 / 10..max * 7 / 10)

        frame(300) // Main baissée : plus aucune image du pouce.
        val stopped = level()
        frame(3_000)
        assertEquals("ne continue pas tout seul", stopped, level())
        assertTrue("dépasse à peine", stopped - rising.last() <= 2)

        hold(Gesture.THUMB_UP); frame(150)
        assertTrue("reprend si le pouce revient aussitôt", level() >= stopped)
        show(Gesture.THUMB_DOWN)
        assertEquals("descend jusqu'à zéro", 0, keep(Gesture.THUMB_DOWN, 50).last())
        keep(Gesture.THUMB_UP, 10)
        assertEquals("un autre pouce non reconnu ne fait rien", 0, level())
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
