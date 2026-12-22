package com.jarvis.perso

import android.app.Application
import android.app.KeyguardManager
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import android.provider.AlarmClock
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.jarvis.perso.core.Command
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class PhoneTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val questions = mutableListOf<String>()
    private val actions = PhoneActions(app) { questions += it; false }

    private fun run(command: Command) = runBlocking { actions.run(command) }

    @Test fun `regle un reveil et le volume`() {
        ActivityScenario.launch(MainActivity::class.java).use {
            shadowOf(app).clearNextStartedActivities()
            assertEquals("Réveil demandé pour 7 heures 30.", run(Command.Alarm(7, 30)))
            val alarm = shadowOf(app).nextStartedActivity
            assertEquals(AlarmClock.ACTION_SET_ALARM, alarm.action); assertEquals(30, alarm.getIntExtra(AlarmClock.EXTRA_MINUTES, 0))
            assertEquals("Minuteur lancé pour 1 heure 30 minutes.", run(Command.Timer(5400)))
            val audio = app.getSystemService(AudioManager::class.java)
            run(Command.Volume(percent = 100)); assertEquals(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        }
    }

    @Test fun `telephone verrouille, rien de prive`() {
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        listOf(Command.ReadNotifications, Command.OpenApp("WhatsApp"), Command.Call("Maman"), Command.ReadScreen).forEach {
            assertTrue(assertThrows(NotPossible::class.java) { run(it) }.message!!.contains("verrouillé"))
        }
        assertTrue(run(Command.Time).startsWith("Il est"))
    }

    @Test fun `sans accessibilite, explique quoi faire`() {
        assertTrue(assertThrows(NotPossible::class.java) { run(Command.Home) }.message!!.contains("Accessibilité"))
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun `un numero dicte demande confirmation`() {
        shadowOf(app).grantPermissions(android.Manifest.permission.CALL_PHONE)
        assertThrows(NotPossible::class.java) { run(Command.Call("zéro six douze trente quatre")) }
        assertEquals(1, questions.size)
    }

    @Test fun `le service demarre, repond et s'arrete`() {
        shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        JarvisService.micEnabled = false
        val service = Robolectric.buildService(JarvisService::class.java, Intent().setAction(JarvisService.ACTION_TEXT).putExtra(JarvisService.EXTRA_TEXT, "quelle heure est-il"))
        service.create().startCommand(0, 1)
        assertTrue(JarvisState.answer.value, JarvisState.running.value)
        assertEquals("quelle heure est-il", JarvisState.heard.value)
        assertTrue(JarvisState.answer.value, JarvisState.answer.value.startsWith("Il est"))
        service.withIntent(Intent().setAction(JarvisService.ACTION_STOP)).startCommand(0, 2)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(JarvisState.running.value)
        service.destroy()
    }
}
