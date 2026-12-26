package com.jarvis.perso

import android.app.Application
import android.app.KeyguardManager
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import android.provider.AlarmClock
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

    /** Comme si l'application était à l'écran : Android la laisse alors en ouvrir d'autres. */
    private fun inFront(block: () -> Unit) { MainActivity.front.value = true; try { block() } finally { MainActivity.front.value = false } }

    @Test fun `regle un reveil et le volume`() {
        inFront {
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

    private fun install(vararg names: Pair<String, String>) {
        val packages = shadowOf(app.packageManager)
        names.forEach { (label, id) ->
            val component = android.content.ComponentName(id, "$id.Main")
            packages.addActivityIfNotPresent(component)
            packages.addIntentFilterForActivity(component, android.content.IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER); addCategory(Intent.CATEGORY_DEFAULT) })
            packages.getInternalMutablePackageInfo(id).applicationInfo!!.nonLocalizedLabel = label
            packages.getInternalMutablePackageInfo(id).activities!!.forEach { it.nonLocalizedLabel = label }
        }
    }

    @Test fun `les applications installees aident a comprendre un ordre mal entendu`() {
        install("Doctolib" to "fr.doctolib.www")
        try {
            PhoneActions(app) { false }.warmUp()
            assertEquals("Jarvis, ouvre Doctolib", com.jarvis.perso.core.Nearest.mend("Jarvis, sur docteur lib")?.first)
        } finally { com.jarvis.perso.core.Nearest.apps = emptyList() }
    }

    @Test fun `un nom inconnu est propose puis retenu`() {
        install("Discord" to "com.discord", "Outlook" to "com.microsoft.office.outlook", "Snapchat" to "com.snapchat.android")
        var yes = false
        val asked = mutableListOf<String>()
        val phone = PhoneActions(app) { asked += it; yes }
        inFront {
            fun opens(name: String): String? { shadowOf(app).clearNextStartedActivities(); runBlocking { phone.run(Command.OpenApp(name)) }; return shadowOf(app).nextStartedActivity?.`package` ?: shadowOf(app).nextStartedActivity?.component?.packageName }
            assertEquals("J'ouvre Discord.", runBlocking { phone.run(Command.OpenApp("discore swron")) })
            assertEquals("J'ouvre Outlook.", runBlocking { phone.run(Command.OpenApp("hotmail")) })
            assertTrue("aucune question quand le nom est clair", asked.isEmpty())

            assertThrows(NotPossible::class.java) { runBlocking { phone.run(Command.OpenApp("haxmell")) } }
            assertEquals(listOf("Je ne connais pas haxmell. Tu veux dire Hotmail ?"), asked)
            yes = true
            runBlocking { phone.run(Command.OpenApp("haxmell")) }
            yes = false
            assertEquals("J'ouvre Outlook.", runBlocking { phone.run(Command.OpenApp("Haxmell")) })
            assertEquals("la réponse est retenue", 2, asked.size)

            assertTrue(assertThrows(NotPossible::class.java) { runBlocking { phone.run(Command.OpenApp("zigzag")) } }.message!!.contains("quand je dis zigzag"))
            assertEquals("C'est retenu. Quand tu dis zigzag, j'ouvre Snapchat.", runBlocking { phone.run(Command.Teach("zigzag", "snapchat")) })
            assertEquals("J'ouvre Snapchat.", runBlocking { phone.run(Command.OpenApp("zigzag")) })
        }
    }

    private fun service(text: String): String {
        shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        JarvisService.micEnabled = false
        val service = Robolectric.buildService(JarvisService::class.java, Intent().setAction(JarvisService.ACTION_TEXT).putExtra(JarvisService.EXTRA_TEXT, text))
        service.create().startCommand(0, 1)
        repeat(40) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500)) }
        return JarvisState.answer.value.also {
            service.withIntent(Intent().setAction(JarvisService.ACTION_STOP)).startCommand(0, 2)
            shadowOf(Looper.getMainLooper()).idle()
            service.destroy()
        }
    }

    @Test fun `plusieurs ordres sont faits l'un apres l'autre`() {
        val audio = app.getSystemService(AudioManager::class.java)
        inFront {
            shadowOf(app).clearNextStartedActivities()
            assertEquals("Minuteur lancé pour 5 minutes.", service("mets le volume à fond et mets un minuteur de cinq minutes"))
            assertEquals(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), audio.getStreamVolume(AudioManager.STREAM_MUSIC))
            assertEquals(AlarmClock.ACTION_SET_TIMER, shadowOf(app).nextStartedActivity.action)
        }
    }

    @Test fun `sans IA, fait ce qu'il comprend et dit ce qui manque`() {
        inFront {
            val said = service("ouvre machin truc bidule chose chouette et mets un minuteur de cinq minutes")
            assertTrue(said, said.contains("Minuteur lancé") && said.contains("Je n'ai pas compris"))
        }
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
