package com.jarvis.perso

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import com.jarvis.perso.JarvisState.Phase
import com.jarvis.perso.core.Box
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Télécharger sur le Play Store, tout de suite ou à l'heure dite, sans jamais rien acheter ni appuyer sur le bouton d'une autre application. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
class StoreTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var phone: FakePhone
    private lateinit var store: FakeStore
    private lateinit var controller: ServiceController<JarvisService>
    private var wake: ActivityController<WakeActivity>? = null
    private val realReader = Reader.read
    /** Les questions qu'il a posées, et ce qu'on y répond. */
    private val questions = mutableListOf<String>()
    private var yes: (String) -> Boolean = { true }
    /** Les pages de Jarvis qu'il a demandé à ouvrir. */
    private val opened = mutableListOf<Intent>()
    private var starts = 1
    private val keyguard get() = shadowOf(app.getSystemService(KeyguardManager::class.java))
    private val reminders get() = Reminders(app)

    @Before fun start() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        JarvisService.micEnabled = false
        Settings(app).apiKey = null
        Chat.open(app); Chat.clear()
        phone = FakePhone(app)
        store = FakeStore(phone)
        phone.apps[app.packageName] = { opened += phone.asked!! }
        clock(3)
        Reader.read = { phone.written().map { (text, box) -> Reader.Print(text, Box(box.left, box.top, box.right, box.bottom)) } + if (store.hidden) listOf(Reader.Print("Installer", Box(60, 700, 1020, 810))) else emptyList() }
        network(true)
        controller = Robolectric.buildService(JarvisService::class.java, Intent()).create().startCommand(0, 1)
        JarvisState.phase.value = Phase.WAITING
        MainActivity.front.value = false
        phone.run(100)
    }

    @After fun stop() {
        wake?.run { pause().stop().destroy() }
        controller.destroy(); phone.release()
        Reader.read = realReader
        Reminders.clock = LocalDateTime::now
        reminders.all.forEach(reminders::remove); Reminders.reload()
        app.getSharedPreferences("magasin", 0).edit().clear().commit()
        Routines(app).apply { all.forEach(::remove) }; Learned(app).clear(); Memory(app).clear(); Chat.clear()
    }

    private fun network(on: Boolean) {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        shadowOf(manager).setNetworkCapabilities(manager.activeNetwork, ShadowNetworkCapabilities.newInstance().also { if (on) shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) })
    }

    private fun send(intent: Intent) { controller.withIntent(intent).startCommand(0, ++starts) }

    /** Fait passer le temps, en répondant à ses questions et en lui passant ce que le reste de l'application lui demande. */
    private fun run(ms: Long, done: () -> Boolean = { false }) {
        phone.run(ms) {
            generateSequence { shadowOf(app).nextStartedService }.forEach(::send)
            JarvisState.question.value?.let { if (questions.lastOrNull() != it) { questions += it; send(Intent().setAction(if (yes(it)) JarvisService.ACTION_YES else JarvisService.ACTION_NO)) } }
            done()
        }
    }

    private fun say(text: String, ms: Long = 180_000): String {
        JarvisState.answer.value = ""
        questions.clear()
        send(Intent().setAction(JarvisService.ACTION_TEXT).putExtra(JarvisService.EXTRA_TEXT, text))
        run(ms) { JarvisState.phase.value == Phase.WAITING }
        return JarvisState.answer.value.also { run(1_000) }
    }

    private fun check(answer: String, vararg downloads: String) {
        assertEquals("Il a appuyé là où il ne fallait pas : ${store.wrong}", emptyList<String>(), store.wrong)
        assertEquals(answer, downloads.toList(), store.downloads)
    }

    // --- Son nom sur le Play Store ---

    @Test fun reconnait_le_titre_que_l_editeur_a_ecrit() {
        val titles = mapOf(
            "Solo Leveling:Arise" to listOf("Solo Leveling:Arise", "Solo Leveling: ARISE", "Solo Leveling:Arise – 2e anniversaire", "Solo Leveling:Arise (Noël)"),
            "TikTok" to listOf("TikTok", "TikTok: Vidéos, Lives & Musique", "TikTok - Videos, Shop & LIVE"), "Discord" to listOf("Discord", "Discord - Talk, Play, Hang Out", "Discord – Discutez, jouez, traînez"),
            "leboncoin" to listOf("leboncoin, petites annonces"), "Waze" to listOf("Waze Navigation et Trafic", "Waze GPS et Info trafic en live"), "WhatsApp" to listOf("WhatsApp Messenger"), "Vinted" to listOf("Vinted: vêtements d'occasion", "Vinted : mode et maison"),
            "Uber Eats" to listOf("Uber Eats : livraison de repas"), "CapCut" to listOf("CapCut - Video Editor", "CapCut : montage vidéo"), "Shazam" to listOf("Shazam: Trouver des musiques"), "Duolingo" to listOf("Duolingo - Leçons de langues"),
        )
        for ((name, shown) in titles) for (title in shown) assertTrue("« $title » pour « $name » : ${Wanted(name, exact = true).note(title)}", Wanted(name, exact = true).note(title) >= 0.88)
        val others = mapOf("Solo Leveling:Arise" to listOf("Solo Leveling Wallpapers", "Solo Max Level", "Solo Knight", "Leveling Solo RPG"), "Discord" to listOf("Discover", "Dis Cord Bots"), "WhatsApp" to listOf("Chat pour toi"), "Uber Eats" to listOf("Uber - Demander un trajet"))
        for ((name, shown) in others) for (title in shown) assertTrue("« $title » n'est pas « $name » : ${Wanted(name, exact = true).note(title)}", Wanted(name, exact = true).note(title) < 0.88)
    }

    // --- Tout de suite ---

    @Test fun telecharge_un_jeu_connu_sans_toucher_aux_autres() {
        val answer = say("va sur PlayStore télécharge solo leveling arise")
        assertEquals("C'est parti, Solo Leveling:Arise se télécharge.", answer)
        check(answer, "com.netmarble.sololv")
        assertEquals(emptyList<String>(), questions)
        assertEquals("market://details?id=com.netmarble.sololv", phone.asked!!.data.toString())
    }

    @Test fun un_nom_mal_entendu_est_reconnu_a_l_oreille() {
        check(say("télécharge solo lève l'inégarise"), "com.netmarble.sololv")
        assertEquals("Ça ne peut être que lui", emptyList<String>(), questions)
    }

    @Test fun un_nom_vraiment_ecorche_se_confirme_une_seule_fois() {
        val answer = say("télécharge solo linveline à raïse")
        assertEquals(listOf("Tu parles bien de « Solo Leveling:Arise » ?"), questions)
        check(answer, "com.netmarble.sololv")
        phone.goHome(); store.downloads.clear()
        check(say("télécharge solo linveline à raïse"), "com.netmarble.sololv")
        assertEquals("Il s'en souvient", emptyList<String>(), questions)
    }

    @Test fun cherche_celle_qu_il_ne_connait_pas() {
        val answer = say("télécharge le potager de mamie")
        assertEquals("C'est parti, Le Potager de Mamie se télécharge.", answer)
        check(answer, "fr.exemple.potager")
        assertEquals("Le nom est le même : pas de question", emptyList<String>(), questions)
    }

    @Test fun un_nom_different_se_confirme() {
        yes = { false }
        store.results = { store.apps.filter { "3D" in it.title } }
        val answer = say("télécharge potager trois")
        assertTrue(answer, "nom exact" in answer)
        check(answer)
    }

    @Test fun une_seule_lettre_de_difference_se_confirme_aussi() {
        check(say("télécharge le potager de mami"), "fr.exemple.potager")
        assertEquals(listOf("J'ai trouvé « Le Potager de Mamie ». C'est bien ça ?"), questions)
    }

    @Test fun rien_ne_ressemble_a_ce_nom() {
        store.results = { store.apps.filter { "Voyage" in it.title } }
        val answer = say("télécharge zibouli bouzila")
        assertTrue(answer, answer.startsWith("Je ne trouve pas"))
        check(answer)
    }

    @Test fun n_achete_jamais_rien() {
        val answer = say("télécharge minuit pile")
        assertTrue(answer, "payant" in answer && "4,99 €" in answer)
        check(answer)
    }

    @Test fun un_jeu_pas_encore_sorti() {
        val answer = say("télécharge le grand voyage")
        assertTrue(answer, "pas encore sorti" in answer)
        check(answer)
    }

    @Test fun un_telephone_pas_compatible() {
        val answer = say("télécharge vieux jeu")
        assertTrue(answer, "pas compatible" in answer)
        check(answer)
    }

    @Test fun le_bouton_d_une_autre_application_plus_bas_n_est_pas_le_sien() {
        store.heading = "Nos coups de cœur du moment"
        val answer = say("télécharge vieux jeu")
        assertTrue(answer, "pas compatible" in answer)
        check(answer)
    }

    @Test fun sa_page_a_change_d_adresse() {
        store.apps.removeAll { it.id == "com.discord" }
        store.apps += FakeStore.App("Discord - Discute et joue", "com.discord.nouveau")
        check(say("télécharge discord"), "com.discord.nouveau")
        assertEquals(emptyList<String>(), questions)
    }

    @Test fun une_autre_application_a_pris_sa_place() {
        store.apps.removeAll { it.id == "com.netmarble.sololv" }
        store.apps += FakeStore.App("Royaume des Bonbons", "com.netmarble.sololv")
        store.results = { store.apps.filter { app -> app.id == "com.netmarble.sololv" } }
        val answer = say("télécharge solo leveling")
        check(answer)
        assertTrue(answer, "Je ne trouve pas" in answer)
    }

    @Test fun deja_sur_le_telephone() {
        phone.install("Solo Leveling:Arise", "com.netmarble.sololv") {}
        assertEquals("Solo Leveling:Arise est déjà sur ton téléphone.", say("télécharge solo leveling"))
        check("")
        store.apps += FakeStore.App("Le Coin des Mots", "fr.exemple.mots", button = "Mettre à jour")
        assertEquals("Le Coin des Mots est déjà sur ton téléphone.", say("télécharge le coin des mots"))
        check("")
    }

    // --- Ce que le magasin demande avant ---

    @Test fun ignore_le_moyen_de_paiement() {
        store.setup = true
        check(say("télécharge solo leveling"), "com.netmarble.sololv")
    }

    @Test fun prefere_attendre_le_wifi() {
        store.askWifi = true
        val answer = say("télécharge solo leveling")
        assertTrue(answer, "attend le Wi-Fi" in answer)
        assertEquals("Wi-Fi", store.chosen)
        check(answer, "com.netmarble.sololv")
    }

    @Test fun le_telephone_est_plein() {
        store.full = true
        val answer = say("télécharge solo leveling")
        assertTrue(answer, "assez de place" in answer)
        check(answer)
    }

    @Test fun l_accord_d_un_parent_se_demande_a_l_utilisateur() {
        store.parent = true
        val answer = say("télécharge solo leveling")
        assertTrue(answer, "confirmer toi-même" in answer)
        check(answer)
    }

    @Test fun ferme_une_reclame_posee_sur_la_page() {
        store.advert = true
        check(say("télécharge solo leveling"), "com.netmarble.sololv")
    }

    @Test fun sans_internet_ou_sans_compte() {
        network(false)
        assertTrue(say("télécharge solo leveling").startsWith("Je n'ai pas Internet"))
        network(true); store.online = false
        assertTrue(say("télécharge solo leveling").startsWith("Le Play Store n'a pas Internet"))
        store.online = true; store.signedOut = true
        assertTrue("compte Google" in say("télécharge solo leveling"))
        check("")
    }

    // --- Un magasin lent, sourd ou muet ---

    @Test fun attend_une_page_lente() {
        store.slowness = 9_000
        check(say("télécharge solo leveling"), "com.netmarble.sololv")
    }

    @Test fun n_appuie_pas_sur_la_page_ou_on_l_avait_laisse() {
        store.slowness = 4_000
        store.details("fr.exemple.potager3d")
        phone.run(500)
        check(say("télécharge solo leveling"), "com.netmarble.sololv")
        store.downloads.clear()
        store.list("potager")
        phone.run(500)
        check(say("télécharge le potager de mamie"), "fr.exemple.potager")
    }

    @Test fun refait_un_appui_perdu() {
        store.lost = 1
        check(say("télécharge solo leveling"), "com.netmarble.sololv")
        assertEquals(2, Chat.lines.value.count { it.text == "J'appuie sur « Installer »" })
    }

    @Test fun un_bouton_qui_n_ecoute_que_les_doigts() {
        store.deaf = true
        check(say("télécharge solo leveling"), "com.netmarble.sololv")
    }

    @Test fun un_bouton_qui_n_existe_que_sur_l_image() {
        store.hidden = true
        check(say("télécharge solo leveling"), "com.netmarble.sololv")
    }

    @Test fun si_rien_ne_se_passe_il_le_dit() {
        store.lost = 99
        val answer = say("télécharge solo leveling")
        assertTrue(answer, "je ne vois pas Solo Leveling:Arise se télécharger" in answer)
        check(answer)
    }

    // --- À l'heure dite ---

    private val order = "à 6h30 va sur PlayStore télécharge solo leveling arise"
    /** Il est cette heure-là, un samedi. */
    /** Toujours demain : ce qu'il prévoit dans ces essais ne doit pas être déjà passé pour l'horloge du téléphone. */
    private fun clock(hour: Int, minute: Int = 0) { Reminders.clock = LocalDate.now().plusDays(1).atTime(hour, minute).let { { it } } }
    private fun errand() = reminders.all.single { it.orders != null }
    private fun ring() = ReminderReceiver().onReceive(app, Intent(ReminderReceiver.RING).putExtra(ReminderReceiver.ID, errand().id))
    private fun notice(id: Int) = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(id)?.extras?.getCharSequence("android.text")?.toString()
    /** L'heure arrive : l'horloge du téléphone, elle, n'a pas besoin d'avancer. */
    private fun hasten(at: Long = System.currentTimeMillis() - 1_000) {
        val old = errand()
        reminders.remove(old)
        reminders.add(old.what, at, old.orders)
    }

    /** Il ne dit que l'heure, et Jarvis demande la suite. */
    private fun sayTime(time: String): String {
        send(Intent().setAction(JarvisService.ACTION_TEXT).putExtra(JarvisService.EXTRA_TEXT, time))
        run(5_000) { JarvisState.phase.value == Phase.LISTENING }
        return JarvisState.answer.value
    }

    @Test fun apres_l_heure_seule_il_demande_la_suite() {
        assertEquals("À 6h30, qu'est-ce que je devrai faire ?", sayTime("à 6h30"))
        val answer = say("va sur PlayStore télécharge solo leveling arise")
        assertEquals("C'est noté : ce matin à 6 h 30, je télécharge Solo Leveling:Arise.", answer)
        assertEquals("va sur PlayStore télécharge solo leveling arise", errand().orders)
        check(answer)
    }

    @Test fun il_peut_redire_toute_la_phrase() {
        sayTime("à 6h30")
        assertEquals("C'est noté : ce matin à 7 h, je télécharge Solo Leveling:Arise.", say("à 7 heures télécharge solo leveling arise"))
        check("")
    }

    @Test fun sans_suite_il_ne_note_rien() {
        for (rest in listOf("non", "laisse tomber", "stop")) {
            sayTime("à 6h30")
            assertEquals(rest, "D'accord, je ne note rien.", say(rest))
        }
        sayTime("à 6h30")
        run(70_000) { JarvisState.phase.value == Phase.WAITING }
        assertEquals("D'accord, je ne note rien.", JarvisState.answer.value)
        assertTrue(reminders.all.none { it.orders != null })
        check("")
    }

    @Test fun note_l_heure_et_verifie_tout_de_suite_l_application() {
        val answer = say(order)
        assertEquals("C'est noté : ce matin à 6 h 30, je télécharge Solo Leveling:Arise.", answer)
        assertEquals(emptyList<String>(), questions)
        check(answer)
        val errand = errand()
        assertEquals("Télécharger Solo Leveling:Arise", errand.what)
        val at = Instant.ofEpochMilli(errand.at).atZone(ZoneId.systemDefault())
        assertEquals(6 to 30, at.hour to at.minute)
        val alarm = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.single()
        assertEquals(errand.at, alarm.alarmClockInfo!!.triggerTime)
        assertEquals("La page est restée ouverte, pour qu'il voie que c'est la bonne", "page de Solo Leveling:Arise", phone.page.name)
    }

    @Test fun dans_la_journee_il_demande_si_c_est_ce_soir() {
        clock(10)
        assertEquals("C'est noté : ce soir à 18 h 30, je télécharge Solo Leveling:Arise.", say(order))
        assertEquals(listOf("Tu veux dire ce soir à 18 h 30 ?"), questions)
        reminders.remove(errand())
        yes = { false }
        assertEquals("C'est noté : demain matin à 6 h 30, je télécharge Solo Leveling:Arise.", say(order))
        assertEquals(Reminders.clock().toLocalDate().plusDays(1).atTime(6, 30), LocalDateTime.ofInstant(Instant.ofEpochMilli(errand().at), ZoneId.systemDefault()))
        reminders.remove(errand())
        clock(20)
        assertEquals("C'est noté : demain matin à 6 h 30, je télécharge Solo Leveling:Arise.", say(order))
        assertEquals("À cette heure-là, il n'y a pas de doute", emptyList<String>(), questions)
    }

    @Test fun le_fait_a_l_heure_dite_sans_un_mot() {
        say(order); phone.goHome()
        val id = errand().id
        ring()
        run(60_000) { JarvisState.phase.value == Phase.WAITING && store.downloads.isNotEmpty() }
        run(4_000)
        check("", "com.netmarble.sololv")
        assertEquals(emptyList<Reminder>(), reminders.all)
        assertEquals("C'est parti, Solo Leveling:Arise se télécharge.", notice(200 + id))
        assertEquals("Le téléphone servait déjà : aucune page en plus", emptyList<Intent>(), opened)
        assertTrue("Il était allumé, il le reste", JarvisState.running.value)
    }

    // --- À l'heure dite, personne n'est là pour recommencer ---

    @Test fun la_box_ne_se_rallume_qu_apres_l_heure() {
        say(order); phone.goHome()
        val id = errand().id
        val before = phone.page.name
        network(false)
        ring()
        run(6 * 60_000)
        check("")
        assertTrue("Il dit pourquoi il attend", "J'attends Internet" in JarvisState.doing.value)
        assertEquals("Rien ne s'ouvre pendant ce temps", before, phone.page.name)
        network(true)
        run(30_000) { store.downloads.isNotEmpty() }
        run(4_000)
        check("", "com.netmarble.sololv")
        assertEquals("C'est parti, Solo Leveling:Arise se télécharge.", notice(200 + id))
    }

    @Test fun sans_internet_il_finit_par_le_dire() {
        say(order); phone.goHome()
        val id = errand().id
        network(false)
        ring()
        run(20 * 60_000) { JarvisState.phase.value == Phase.WAITING && reminders.all.isEmpty() && notice(200 + id) != null }
        assertEquals("Je n'ai pas Internet : je ne peux pas télécharger Solo Leveling:Arise pour l'instant.", notice(200 + id))
        check("")
    }

    @Test fun le_magasin_n_a_internet_que_deux_minutes_plus_tard() {
        say(order); phone.goHome()
        val id = errand().id
        store.online = false
        ring()
        run(100_000)
        check("")
        store.online = true
        run(120_000) { store.downloads.isNotEmpty() }
        run(4_000)
        check("", "com.netmarble.sololv")
        assertEquals("C'est parti, Solo Leveling:Arise se télécharge.", notice(200 + id))
    }

    @Test fun un_telephone_tres_lent_au_reveil() {
        say(order); phone.goHome()
        store.slowness = 70_000
        ring()
        run(180_000) { store.downloads.isNotEmpty() }
        check("", "com.netmarble.sololv")
    }

    @Test fun un_compte_deconnecte_se_dit_tout_de_suite() {
        say(order); phone.goHome()
        val id = errand().id
        store.signedOut = true
        ring()
        run(20_000) { "compte Google" in notice(200 + id).orEmpty() }
        assertTrue(notice(200 + id).orEmpty(), "compte Google" in notice(200 + id).orEmpty())
        check("")
    }

    @Test fun deux_ordres_a_la_meme_heure_se_font_l_un_apres_l_autre() {
        say(order)
        say("à 6h30 télécharge le potager de mamie"); phone.goHome()
        val ids = reminders.all.map { it.id }
        network(false)
        for (id in ids) ReminderReceiver().onReceive(app, Intent(ReminderReceiver.RING).putExtra(ReminderReceiver.ID, id))
        run(90_000)
        check("")
        network(true)
        run(90_000) { store.downloads.size == 2 }
        run(4_000)
        check("", "com.netmarble.sololv", "fr.exemple.potager")
        for (id in ids) assertTrue("${notice(200 + id)}", notice(200 + id)!!.startsWith("C'est parti"))
    }

    @Test fun verrouille_les_deux_ordres_se_font_aussi() {
        say(order)
        say("à 6h30 télécharge le potager de mamie"); phone.goHome()
        for (old in reminders.all) { reminders.remove(old); reminders.add(old.what, System.currentTimeMillis() - 1_000, old.orders) }
        wake = Robolectric.buildActivity(WakeActivity::class.java, WakeActivity.intent(app, watch = false)).setup()
        run(90_000) { store.downloads.size == 2 }
        check("", "com.netmarble.sololv", "fr.exemple.potager")
        assertTrue(wake!!.get().isFinishing)
    }

    @Test fun eteint_il_ne_se_rendort_qu_apres_le_dernier() {
        say(order)
        say("à 6h30 télécharge le potager de mamie"); phone.goHome()
        for (old in reminders.all) { reminders.remove(old); reminders.add(old.what, System.currentTimeMillis() - 1_000, old.orders) }
        send(Intent().setAction(JarvisService.ACTION_STOP))
        run(500)
        assertFalse(JarvisState.running.value)
        wake = Robolectric.buildActivity(WakeActivity::class.java, WakeActivity.intent(app, watch = false)).setup()
        run(120_000) { store.downloads.size == 2 && !JarvisState.running.value }
        check("", "com.netmarble.sololv", "fr.exemple.potager")
        assertFalse("Il se rendort", JarvisState.running.value)
    }

    @Test fun un_autre_ordre_pendant_qu_il_attend() {
        say(order); phone.goHome()
        val id = errand().id
        network(false)
        ring()
        run(10_000)
        say("monte le son")
        assertTrue(notice(200 + id)!!, notice(200 + id)!!.startsWith("Je me suis arrêté avant la fin."))
        network(true)
        run(30_000)
        check("")
    }

    @Test fun un_rappel_ne_l_arrete_pas() {
        say(order); phone.goHome()
        val id = errand().id
        network(false)
        ring()
        run(10_000)
        send(Intent().setAction(JarvisService.ACTION_REMIND).putExtra(JarvisService.EXTRA_TEXT, "sortir le chien"))
        run(60_000)
        network(true)
        run(30_000) { store.downloads.isNotEmpty() }
        run(4_000)
        check("", "com.netmarble.sololv")
        assertEquals("C'est parti, Solo Leveling:Arise se télécharge.", notice(200 + id))
    }

    @Test fun un_telephone_verrouille_attend_qu_on_le_deverrouille() {
        say(order); phone.goHome(); hasten()
        val id = errand().id
        keyguard.setKeyguardLocked(true); keyguard.setIsDeviceSecure(true); keyguard.setIsDeviceLocked(true)
        ring()
        run(1_000)
        assertEquals("Déverrouille ton téléphone, je m'occupe du reste.", notice(200 + id))
        assertEquals("L'ordre reste noté", id, errand().id)
        assertEquals(WakeActivity::class.java.name, opened.single().component!!.className)
        wake = Robolectric.buildActivity(WakeActivity::class.java, opened.single()).setup()
        run(5_000)
        assertFalse(wake!!.get().isFinishing)
        check("")
        keyguard.setKeyguardLocked(false); keyguard.setIsDeviceLocked(false)
        run(30_000) { JarvisState.phase.value == Phase.WAITING && store.downloads.isNotEmpty() }
        check("", "com.netmarble.sololv")
        assertTrue(wake!!.get().isFinishing)
    }

    @Test fun deverrouille_plus_tard_il_le_fait_encore() {
        say(order); phone.goHome(); hasten()
        app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        run(500)
        assertEquals(WakeActivity::class.java.name, opened.single().component!!.className)
        wake = Robolectric.buildActivity(WakeActivity::class.java, opened.single()).setup()
        run(30_000) { store.downloads.isNotEmpty() }
        check("", "com.netmarble.sololv")
        opened.clear()
        app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        run(500)
        assertEquals("Il ne le fait qu'une fois", emptyList<Intent>(), opened)
    }

    @Test fun trop_tard_il_previent_au_lieu_de_le_faire() {
        say(order); phone.goHome(); hasten(System.currentTimeMillis() - 13 * 3_600_000L)
        val id = errand().id
        ring()
        run(5_000)
        assertTrue("à temps" in notice(200 + id)!!)
        assertEquals(emptyList<Reminder>(), reminders.all)
        check("")
    }

    @Test fun un_code_sur_le_telephone_il_propose_de_rester_eveille() {
        keyguard.setIsDeviceSecure(true)
        Reminders.clock = LocalDateTime::now
        val answer = say("dans 2 heures télécharge solo leveling")
        assertTrue("$questions", "rester éveillé" in questions.single() || "reste éveillé" in questions.single())
        assertTrue(answer, answer.startsWith("D'accord, je reste éveillé."))
        assertEquals(WakeActivity::class.java.name, opened.last().component!!.className)
        wake = Robolectric.buildActivity(WakeActivity::class.java, opened.last()).setup()
        run(1_000)
        assertTrue("La caméra n'a rien à guetter", WakeActivity.resting.value)
        assertFalse(wake!!.get().isFinishing)
        hasten()
        run(40_000) { store.downloads.isNotEmpty() }
        check("", "com.netmarble.sololv")
        assertFalse(WakeActivity.resting.value)
    }

    @Test fun sans_rester_eveille_il_sonnera() {
        keyguard.setIsDeviceSecure(true)
        Reminders.clock = LocalDateTime::now
        yes = { false }
        val answer = say("dans 2 heures télécharge solo leveling")
        assertEquals("$questions", 1, questions.size)
        assertTrue(answer, "je sonnerai" in answer)
        assertNotNull(errand())
        assertEquals(emptyList<Intent>(), opened)
    }

    @Test fun un_ordre_qui_marche_verrouille_ne_demande_rien() {
        keyguard.setIsDeviceSecure(true)
        val answer = say("dans 2 heures allume la lampe")
        assertEquals(emptyList<String>(), questions)
        assertTrue(answer, "allume la lampe" in answer)
    }

    @Test fun internet_coupe_la_nuit_il_le_note_quand_meme() {
        network(false)
        val answer = say(order)
        assertEquals("C'est noté : ce matin à 6 h 30, je télécharge Solo Leveling:Arise. Je n'ai pas pu le vérifier d'avance : je n'ai pas Internet.", answer)
        assertEquals("Télécharger Solo Leveling:Arise", errand().what)
    }

    @Test fun un_jeu_payant_ne_se_note_pas() {
        val answer = say("à 6h30 télécharge minuit pile")
        assertTrue(answer, "payant" in answer)
        assertEquals(emptyList<Reminder>(), reminders.all)
    }

    @Test fun annule_ce_qui_etait_prevu() {
        say(order); say("rappelle-moi demain à 8 heures de sortir les poubelles")
        assertTrue(say("qu'est-ce que tu dois faire").let { "télécharger Solo Leveling:Arise" in it && "Sortir les poubelles" in it })
        assertTrue(say("annule ce que tu dois faire à 6h30").startsWith("C'est annulé"))
        assertNull("Le rappel, lui, reste", reminders.all.single().orders)
    }

    @Test fun eteint_il_se_rallume_seulement_pour_ca() {
        say(order); phone.goHome(); hasten()
        send(Intent().setAction(JarvisService.ACTION_STOP))
        run(500)
        assertFalse(JarvisState.running.value)
        controller.destroy()
        ring()
        run(500)
        wake = Robolectric.buildActivity(WakeActivity::class.java, opened.single()).setup()
        phone.run(5_000) { shadowOf(app).peekNextStartedService() != null }
        controller = Robolectric.buildService(JarvisService::class.java, shadowOf(app).nextStartedService).create().startCommand(0, 1)
        run(60_000) { !JarvisState.running.value }
        check("", "com.netmarble.sololv")
        assertFalse(JarvisState.running.value)
        assertFalse("Il ne se rallumera pas tout seul", Settings(app).wasRunning)
    }
}
