package com.jarvis.perso

import android.accessibilityservice.AccessibilityService
import android.app.Application
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.core.app.ApplicationProvider
import com.jarvis.perso.core.Command
import com.jarvis.perso.core.Moment
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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

/** L'IA ne doit rien pouvoir envoyer, payer ou lire de sensible sans accord. */
@RunWith(RobolectricTestRunner::class)
class SafetyTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val questions = mutableListOf<String>()
    private var accept = false
    private val clicks = mutableListOf<String>()
    private lateinit var service: PhoneControlService
    private val hands = AgentHands(PhoneActions(app) { false }, { questions += it; accept }, { ByteArray(0) })

    @Before fun connect() {
        service = Robolectric.setupService(PhoneControlService::class.java)
        PhoneControlService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(service)
    }
    @After fun disconnect() = service.onDestroy()

    private fun node(pkg: String, text: String? = null, id: String? = null, clickable: Boolean = false, editable: Boolean = false, password: Boolean = false) =
        AccessibilityNodeInfo().apply {
            packageName = pkg; this.text = text; viewIdResourceName = id; isClickable = clickable; isEditable = editable; isPassword = password
            isVisibleToUser = true; isEnabled = true; setBoundsInScreen(Rect(0, 0, 100, 100))
            shadowOf(this).setOnPerformActionListener { action, _ -> if (action == AccessibilityNodeInfo.ACTION_CLICK) clicks += (text ?: id ?: "?"); true }
        }

    private fun show(pkg: String, vararg nodes: AccessibilityNodeInfo) {
        val root = node(pkg)
        nodes.forEach { shadowOf(root).addChild(it) }
        val window = AccessibilityWindowInfo()
        shadowOf(window).apply { setRoot(root); setType(AccessibilityWindowInfo.TYPE_APPLICATION); setActive(true) }
        shadowOf(service as AccessibilityService).setWindows(listOf(window))
        shadowOf(service as AccessibilityService).setRootInActiveWindow(root)
    }

    private fun run(tool: String, vararg input: Pair<String, Any>) = runBlocking { hands.run(tool, JSONObject(input.toMap())) }
    private fun clicked(id: String) = id in clicks

    @Test fun `un bouton ordinaire est touche sans question`() {
        val button = node("com.example", "Rechercher", clickable = true)
        show("com.example", node("com.example", "Bienvenue"), button)
        val screen = run("observe_screen").text
        assertTrue(screen, "[1] bouton « Rechercher »" in screen)
        assertFalse(run("tap", "id" to 1).isError)
        assertTrue(clicked("Rechercher")); assertTrue(questions.isEmpty())
    }

    @Test fun `envoyer demande l'accord et lit le message`() {
        val send = node("com.whatsapp", id = "com.whatsapp:id/send", clickable = true).apply { contentDescription = "Envoyer" }
        show("com.whatsapp", node("com.whatsapp", "J'arrive", editable = true), send)
        run("observe_screen")
        assertTrue(run("tap", "id" to 1).isError)
        assertFalse("rien ne part après un refus", clicked("com.whatsapp:id/send"))
        assertTrue(questions.single(), "J'arrive" in questions.single())
        accept = true
        assertFalse(run("tap", "id" to 1).isError); assertTrue(clicked("com.whatsapp:id/send"))
    }

    @Test fun `les banques sont interdites`() {
        show("fr.boursorama.android", node("fr.boursorama.android", "Solde 1 250 €"))
        listOf(run("observe_screen"), run("view_screenshot"), run("scroll", "direction" to "down"), run("type_text", "text" to "x")).forEach {
            assertTrue(it.isError); assertFalse("1 250" in it.text)
        }
    }

    @Test fun `les mots de passe restent caches`() {
        val field = node("com.example", "secret123", editable = true, password = true)
        show("com.example", field)
        assertFalse("secret123" in run("observe_screen").text)
        assertTrue(run("type_text", "text" to "abc", "id" to 0).isError)
    }

    private fun steps(vararg steps: Pair<String, String>) = run("do_steps", "steps" to org.json.JSONArray(steps.map { (action, value) -> JSONObject().put("action", action).put("value", value) }))

    @Test fun `plusieurs gestes d'un coup, avec les memes garde-fous`() {
        val send = node("com.whatsapp", id = "com.whatsapp:id/send", clickable = true).apply { contentDescription = "Envoyer" }
        show("com.whatsapp", node("com.whatsapp", "Karim", clickable = true), node("com.whatsapp", "J'arrive", editable = true), send)
        val refused = steps("tap" to "Karim", "tap" to "Envoyer", "tap" to "Karim")
        assertTrue(refused.text, refused.isError)
        assertEquals("il s'arrête au refus", listOf("Karim"), clicks.filter { it == "Karim" }); assertFalse(clicked("com.whatsapp:id/send"))
        val lost = steps("tap" to "Karim", "tap" to "Paramètres")
        assertTrue(lost.text, lost.isError && "Fait : tap Karim." in lost.text && "« Paramètres » n'est pas à l'écran" in lost.text && "bouton « Karim »" in lost.text)
        show("com.example", node("com.example", "Supprimer la photo", clickable = true), node("com.example", "Supprimer la photo", clickable = true))
        assertTrue("deux boutons pareils : il ne choisit pas au hasard", "Plusieurs éléments" in steps("tap" to "Supprimer la photo").text)
        show("fr.boursorama.android", node("fr.boursorama.android", "Virement", clickable = true))
        assertTrue(steps("tap" to "Virement").isError); assertFalse(clicked("Virement"))
    }

    @Test fun `l'IA ne telecharge rien sans accord, mais peut noter ce qui est pour plus tard`() {
        assertTrue(run("phone_command", "command" to "télécharge Discord").isError)
        assertEquals(listOf("Je télécharge Discord ?"), questions)
        val noted = mutableListOf<Command.Later>()
        val hands = AgentHands(PhoneActions(app) { false }, { questions += it; accept }, { ByteArray(0) }, later = { noted += it; "C'est noté." })
        fun order(text: String) = runBlocking { hands.run("phone_command", JSONObject().put("command", text)) }
        val answer = order("à 6 heures 30, télécharge Discord")
        assertFalse(answer.isError)
        assertEquals("C'est noté.", answer.text)
        assertEquals(listOf(Command.Later(Moment.At(6, 30), "télécharge Discord")), noted)
        assertTrue("Ce qui est prévu, seul l'utilisateur l'annule", order("annule ce que tu dois faire").isError)
        assertEquals(1, noted.size)
    }

    @Test fun `un appel decide par l'IA demande toujours l'accord`() {
        assertTrue(run("phone_command", "command" to "appelle Maman").isError)
        assertEquals("J'appelle Maman ?", questions.single())
        assertTrue(run("phone_command", "command" to "clique sur Payer").isError)
    }
}
