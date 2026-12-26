package com.jarvis.perso

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.jarvis.perso.core.CommandParser
import com.jarvis.perso.core.Moment
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.LocalDateTime

/** Ce que Jarvis garde : mémoire, routines, rappels et discussion. */
@RunWith(RobolectricTestRunner::class)
class NotesTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val thursday = LocalDateTime.of(2026, 12, 24, 15, 0)

    @After fun clean() { Memory(app).clear(); Reminders(app).clear(); Routines(app).apply { all.forEach(::remove) }; Chat.clear(); reload() }
    private fun reload() { Memory.reload(); Routines.reload(); Reminders.reload() }

    @Test fun `retient, retrouve et oublie`() {
        val memory = Memory(app)
        assertTrue(memory.remember("ma voiture est au deuxième sous-sol"))
        assertTrue(memory.remember("mon médecin s'appelle Karim Benali"))
        assertTrue(memory.remember("Ma voiture est au deuxième sous-sol."))
        assertEquals("pas de doublon", listOf("Mon médecin s'appelle Karim Benali", "Ma voiture est au deuxième sous-sol"), memory.facts)
        reload()
        assertEquals("toujours là après un redémarrage", 2, Memory(app).facts.size)
        assertEquals(listOf("Ma voiture est au deuxième sous-sol"), Memory(app).about("ma voiture"))
        assertTrue(Memory(app).about("mon vélo").isEmpty())
        Memory(app).forget("Ma voiture est au deuxième sous-sol")
        assertEquals(1, Memory(app).facts.size)
    }

    @Test fun `ne note pas les secrets`() = listOf("le code de ma carte est 1234", "mon mot de passe Netflix est toto", "mon code pin est 0000", "mon IBAN commence par FR76").forEach {
        assertFalse(it, Memory(app).remember(it))
    }

    @Test fun `une routine se retrouve malgre une petite faute`() {
        val routines = Routines(app)
        routines.add("bonne nuit", "éteins la lampe et volume à 0")
        routines.add("Bonne nuit", "volume à 0")
        // La petite oreille n'écrit qu'un « bien » sur deux : une seule routine peut répondre à cette phrase.
        routines.add("en bien", "ouvre Spotify")
        assertEquals("écrit à la main, le nouveau nom est le bon", "en bien bien", routines.add("en bien bien", "ouvre Deezer").name)
        assertEquals("ouvre Deezer", routines.find("en bien")?.orders); assertEquals(2, routines.all.size)
        assertEquals("dit à voix haute, l'ancien est le bon", "en bien bien", routines.add("en bien", "ouvre YouTube", spoken = true).name)
        assertEquals("ouvre YouTube", routines.find("en bien bien")?.orders); assertEquals(setOf("en bien"), routines.all.last().heard); assertEquals(2, routines.all.size)
        routines.add("série 1", "ouvre Netflix"); routines.add("série 11", "ouvre YouTube"); assertEquals("ouvre Netflix", routines.find("série 1")?.orders)
        routines.all.filter { it.name != "Bonne nuit" }.forEach(routines::remove)
        assertEquals(1, routines.all.size)
        assertEquals("volume à 0", routines.find("bonne nuit !")?.orders)
        assertEquals("volume à 0", routines.find("bonnes nuit")?.orders)
        assertNull(routines.find("bonne nuit à toi mon ami")); assertNull(routines.find("bonjour"))
        reload(); assertEquals(1, Routines(app).all.size)
    }

    @Test fun `tout ce que l'application propose de dire est compris sans IA`() {
        fun check(text: String) = CommandParser.plan(text).forEach { assertTrue("« ${it.text} » dans « $text »", it.command != null) }
        EXAMPLES.flatMap { it.second }.forEach { check(it.text) }
        ROUTINE_IDEAS.forEach { check(it.orders) }
        listOf("rappelle-moi dans 10 minutes de sortir le plat", "que sais-tu de moi ?", "quelle heure est-il ?", "rappelle-moi dans une heure de boire de l'eau", "ouvre YouTube et scrolle").forEach(::check)
    }

    @Test fun `le bon moment pour un rappel`() {
        fun at(moment: Moment) = Reminders.whenIs(moment, thursday)
        assertEquals(thursday.plusMinutes(20), at(Moment.In(1_200)))
        assertEquals("à huit heures, dit à 15 h, c'est ce soir", LocalDateTime.of(2026, 12, 24, 20, 0), at(Moment.At(8, 0)))
        assertEquals("à huit heures du matin, c'est demain", LocalDateTime.of(2026, 12, 25, 8, 0), at(Moment.At(8, 0, sure = true)))
        assertEquals(LocalDateTime.of(2026, 12, 24, 18, 30), at(Moment.At(18, 30)))
        assertEquals("deux heures, après-midi passé, c'est demain", LocalDateTime.of(2026, 12, 25, 2, 0), at(Moment.At(2, 0)))
        assertEquals("demain à deux heures : l'après-midi", LocalDateTime.of(2026, 12, 25, 14, 0), at(Moment.At(2, 0, 1)))
        assertEquals(LocalDateTime.of(2026, 12, 25, 8, 0), at(Moment.At(8, 0, 1)))
        assertEquals("demain à 8 h", Reminders.describe(LocalDateTime.of(2026, 12, 25, 8, 0), thursday))
        assertEquals("à 15 h 05", Reminders.describe(thursday.plusMinutes(5), thursday))
        assertEquals("ce soir à 18 h 30", Reminders.spell(LocalDateTime.of(2026, 12, 24, 18, 30), thursday))
        assertEquals("cette nuit à 2 h", Reminders.spell(LocalDateTime.of(2026, 12, 25, 2, 0), thursday))
        assertEquals("demain matin à 6 h 30", Reminders.spell(LocalDateTime.of(2026, 12, 25, 6, 30), thursday))
        assertEquals("demain après-midi à 14 h", Reminders.spell(LocalDateTime.of(2026, 12, 25, 14, 0), thursday))
        assertEquals("samedi 26 décembre à 6 h 30", Reminders.spell(LocalDateTime.of(2026, 12, 26, 6, 30), thursday))
        assertEquals("lundi 28 décembre à 9 h 30", Reminders.describe(LocalDateTime.of(2026, 12, 28, 9, 30), thursday))
    }

    @Test fun `un rappel sonne une fois, meme apres un redemarrage`() {
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        val reminder = Reminders(app).add("sortir le plat", Moment.In(600))
        val alarm = alarms.scheduledAlarms.single()
        assertEquals(reminder.at, alarm.triggerAtMs)

        alarms.scheduledAlarms.clear(); reload()
        ReminderReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals("remis en place au démarrage", reminder.at, alarms.scheduledAlarms.single().triggerAtMs)

        val ring = shadowOf(alarm.operation).savedIntent
        val shown = shadowOf(app.getSystemService(NotificationManager::class.java))
        ReminderReceiver().onReceive(app, ring)
        assertEquals("Sortir le plat", shadowOf(shown.allNotifications.single()).contentTitle)
        assertTrue(Reminders(app).all.isEmpty())
        ReminderReceiver().onReceive(app, ring)
        assertEquals("une seule fois", 1, shown.allNotifications.size)
    }

    @Test fun `la discussion sert de contexte`() {
        Chat.open(app)
        Chat.add(Chat.Who.ME, "Quel temps à Lyon ?"); Chat.add(Chat.Who.STEP, "Je cherche"); val answer = Chat.add(Chat.Who.JARVIS, "Il pleut"); val last = Chat.add(Chat.Who.ME, "et demain ?")
        Chat.change(answer, "Il pleut un peu.")
        assertEquals("Utilisateur : Quel temps à Lyon ?\nJarvis : Il pleut un peu.", Chat.recent(except = last))
        assertEquals(0, Chat.add(Chat.Who.ME, "  "))
        Chat.clear(); assertEquals("", Chat.recent())
    }
}
