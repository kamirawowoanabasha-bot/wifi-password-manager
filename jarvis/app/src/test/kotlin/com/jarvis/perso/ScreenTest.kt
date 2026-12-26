package com.jarvis.perso

import android.app.ActivityManager
import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.jarvis.perso.JarvisState.Phase
import com.jarvis.perso.core.EyesMode
import com.jarvis.perso.core.Moment
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowWindowManagerImpl
import java.io.File
import java.time.Duration
import kotlin.math.sin

/** Ouvre chaque page, vérifie l'essentiel, et la photographie dans build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class ScreenTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val settings = Settings(app)

    private fun shot(name: String) {
        rule.waitForIdle()
        val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Les animations sont coupées pendant les tests : on fait avancer l'orbe à la main pour voir comment la voix la déforme. */
    @Test fun `l'orbe suit la voix`() {
        val side = 760
        val phases = listOf(Phase.OFF to 0f, Phase.LOADING to 0f, Phase.WAITING to 0f, Phase.LISTENING to 0.55f, Phase.WORKING to 0f, Phase.SPEAKING to 0.9f)
        val sheet = ImageBitmap(side * 3, side * 2)
        val canvas = Canvas(sheet)
        fun lit(voice: Float, phase: Phase, at: IntOffset): Int {
            val accent = Color(Accent.CYAN.argb)
            val sphere = Sphere(look(phase))
            repeat(240) { frame -> sphere.step(1 / 60f, look(phase), voice * (0.55f + 0.45f * sin(frame * 0.35f)), false) }
            val image = ImageBitmap(side, side)
            CanvasDrawScope().draw(Density(2f), LayoutDirection.Ltr, Canvas(image), Size(side.toFloat(), side.toFloat())) { drawRect(Color(0xFF060E18)); with(sphere) { draw(accent, Glow(accent)) } }
            canvas.drawImage(image, Offset(at.x * side.toFloat(), at.y * side.toFloat()), Paint())
            val pixels = IntArray(side * side).also { image.readPixels(it) }
            return pixels.count { (it shr 8 and 0xff) > 90 }
        }
        val light = phases.mapIndexed { i, (phase, voice) -> phase to lit(voice, phase, IntOffset(i % 3, i / 3)) }.toMap()
        File("build/screens").mkdirs()
        File("build/screens/01-orbe.png").outputStream().use { sheet.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("$light", light.getValue(Phase.SPEAKING) > light.getValue(Phase.WAITING) * 1.3 && light.getValue(Phase.WAITING) > light.getValue(Phase.OFF) * 3)
    }

    /** Un téléphone où Jarvis est déjà installé. */
    private fun installed() {
        settings.welcomed = true
        shadowOf(app).grantPermissions(*PERMISSIONS)
    }

    private fun open(block: () -> Unit) = ActivityScenario.launch(MainActivity::class.java).use { block() }
    private fun tap(text: String) { rule.onNode(hasText(text)).performScrollTo().performClick(); rule.waitForIdle() }
    private fun tab(text: String) { rule.onNodeWithText(text).performClick(); rule.waitForIdle() }
    private fun back() { rule.onNodeWithContentDescription("Retour").performClick(); rule.waitForIdle() }

    @After fun clean() {
        Chat.clear()
        with(JarvisState) { phase.value = Phase.OFF; running.value = false; live.value = false; heard.value = ""; answer.value = ""; question.value = null; doing.value = ""; level.value = 0f; eyes.value = EyesMode.OFF; seen.value = "" }
    }

    @Test fun `premiere ouverture, installation guidee`() = open {
        rule.onNodeWithText("Bonjour, je suis Jarvis").assertExists()
        shot("10-installation-bienvenue")
        rule.onNode(hasSetTextAction()).performTextInput("Karim")
        tab("Continuer"); shot("11-installation-autorisations")
        tab("Passer"); shot("12-installation-controle")
        tab("Passer"); shot("13-installation-allume")
        tab("Passer"); rule.onNodeWithText("Obtenir ma clé gratuite").assertExists(); shot("14-installation-cle")
        tab("Passer"); shot("15-installation-voix")
        tab("Continuer"); tab("Continuer"); rule.onNodeWithText("C'est prêt !").assertExists(); shot("16-installation-fin")
        tab("Terminer")
        rule.onNodeWithText("Jarvis est éteint").assertExists()
        assertEquals("Karim", settings.userName); assertTrue(settings.welcomed)
    }

    @Test fun `accueil dans tous ses etats`() {
        installed()
        fun state(name: String, phase: Phase, level: Float = 0f, prepare: () -> Unit = {}) {
            JarvisState.phase.value = phase; JarvisState.running.value = phase != Phase.OFF; JarvisState.level.value = level; prepare()
            open { shot(name) }
        }
        state("20-accueil-eteint", Phase.OFF)
        state("21-accueil-attente", Phase.WAITING) { settings.newsSeen = 99 }
        state("22-accueil-ecoute", Phase.LISTENING, 0.7f) { JarvisState.live.value = true; JarvisState.heard.value = "Quel temps fait-il demain à Lyon ?" }
        state("23-accueil-reponse", Phase.SPEAKING, 0.5f) { JarvisState.answer.value = "Demain à Lyon, grand soleil et neuf degrés l'après-midi. Pense à une veste le matin, il fera à peine un degré." }
        state("24-accueil-question", Phase.LISTENING) { JarvisState.live.value = false; JarvisState.question.value = "x"; JarvisState.heard.value = "Dis à Karim que j'arrive"; JarvisState.answer.value = "J'envoie « j'arrive » à Karim ?"; JarvisState.eyes.value = EyesMode.ON; JarvisState.seen.value = "👍 pouce levé" }
    }

    @Test fun `discussion`() {
        installed()
        open {
            tab("Discussion"); shot("30-discussion-vide")
            Chat.add(Chat.Who.ME, "Ouvre Discord, scrolle et ouvre mes mails"); Chat.add(Chat.Who.STEP, "1/3  ouvre Discord"); Chat.add(Chat.Who.STEP, "2/3  scrolle"); Chat.add(Chat.Who.STEP, "3/3  ouvre mes mails")
            Chat.add(Chat.Who.JARVIS, "C'est fait."); Chat.add(Chat.Who.ME, "Où est ma voiture ?"); Chat.add(Chat.Who.JARVIS, "Au deuxième sous-sol. Tu me l'as dit ce matin.")
            shot("31-discussion")
            assertEquals(3, rule.onAllNodesWithText("ouvre", substring = true, ignoreCase = true).fetchSemanticsNodes().size)
        }
    }

    @Test fun `reglages, page par page`() {
        installed()
        Memory(app).apply { clear(); remember("Ma voiture est au deuxième sous-sol"); remember("Je suis allergique aux arachides") }
        Routines(app).add("bonne nuit", "éteins la lampe et volume à 0")
        Reminders(app).apply { clear(); add("sortir les poubelles", Moment.At(8, 0, 1)) }
        settings.teachApp("la zique", "com.spotify.music")
        Pack.VOICE.state.value = PackStore.Status.Ready
        shadowOf(app.getSystemService(ActivityManager::class.java)).setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = 8L shl 30 })
        open {
            tab("Réglages"); shot("40-reglages")
            listOf(
                "Sa voix" to "Vitesse : normale", "Son écoute" to "Entendre de loin", "Conversation en direct" to "Discuter en direct", "Intelligence et caractère" to "Son caractère",
                "Mémoire" to "Je suis allergique aux arachides", "Routines et mots à lui" to "« la zique »", "Rappels" to "Sortir les poubelles", "Gestes et caméra" to "Activer les gestes avec ✌️",
                "Apparence" to "Animations calmes", "Téléphone et autorisations" to "Choisir l'assistant", "À propos" to "Ta vie privée",
            ).forEachIndexed { i, (page, expected) ->
                tap(page)
                rule.onNodeWithText(expected).assertExists("« $expected » manque dans « $page »")
                shot("${41 + i}-${page.lowercase().replace(Regex("[^a-z]+"), "-")}")
                back()
            }
        }
        Pack.VOICE.state.value = PackStore.Status.Absent
    }

    @Test fun `ce que Jarvis fera tout seul`() {
        installed()
        val reminders = Reminders(app).apply { clear(); reminders(this).forEach(::remove) }
        val errand = reminders.add("Télécharger Solo Leveling:Arise", System.currentTimeMillis() + 3 * 3_600_000L, "va sur PlayStore télécharge solo leveling arise")
        open {
            tab("Réglages"); tap("Rappels")
            rule.onNodeWithText("Télécharger Solo Leveling:Arise").assertExists()
            rule.onNodeWithText("Rester éveillé jusque-là").assertExists()
            shot("60-prevu")
        }
        fun wake(watch: Boolean, block: () -> Unit) = ActivityScenario.launch<WakeActivity>(WakeActivity.intent(app, watch)).use { block() }
        wake(watch = true) {
            rule.onNodeWithText("Télécharger Solo Leveling:Arise").assertExists()
            rule.onNodeWithText("Ne plus rester éveillé").assertExists()
            shot("61-page-noire")
        }
        // C'est l'heure, et le téléphone est verrouillé par un code.
        reminders.remove(errand)
        reminders.add("Télécharger Solo Leveling:Arise", System.currentTimeMillis() - 1_000, "télécharge solo leveling arise")
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).apply { setKeyguardLocked(true); setIsDeviceLocked(true); setIsDeviceSecure(true) }
        wake(watch = false) {
            rule.onNodeWithText("Déverrouiller").assertExists()
            shot("62-c-est-l-heure")
        }
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).apply { setKeyguardLocked(false); setIsDeviceLocked(false); setIsDeviceSecure(false) }
        reminders(reminders).forEach(reminders::remove)
    }
    private fun reminders(from: Reminders) = from.all.toList()

    @Test fun `apprendre ma voix`() {
        installed()
        settings.heardNames = setOf("J’arrive", "Leur vie")
        open {
            tab("Réglages"); tap("Son écoute"); shot("60-voix-debut")
            rule.onNodeWithText("Commencer").assertExists()
            JarvisState.phase.value = Phase.WAITING
            JarvisState.lesson.value = Lesson(step = 1, misses = 1, heard = "Service ou YouTube", recognized = 1)
            rule.waitForIdle(); shot("61-voix-lecture")
            rule.onNodeWithText("« Jarvis, ouvre YouTube »").assertExists()
            JarvisState.lesson.value = Lesson(step = 5, recognized = 4, learned = setOf("J’arrive"))
            rule.waitForIdle(); shot("62-voix-fin")
            rule.onNodeWithText("C'est fini. Il a retenu ta façon de dire « Jarvis ».").assertExists()
            JarvisState.lesson.value = null
            tap("Oublier"); assertEquals(emptySet<String>(), settings.heardNames)
        }
    }

    /** Ce qu'on voit quand Jarvis travaille pendant qu'une autre application, ici toute blanche, est ouverte. */
    @Test fun `la bulle et la lueur par-dessus les autres applications`() {
        val control = Robolectric.setupService(PhoneControlService::class.java)
        val views = { Shadow.extract<ShadowWindowManagerImpl>(control.getSystemService(WindowManager::class.java)).views }
        var stopped = false
        control.showBubble("🎙 Je t'écoute…") { stopped = true }
        control.showBubble("⚙ 2/3  Je touche « Rechercher », puis j'écris le nom de la chaîne que tu m'as demandée") { stopped = true }
        control.glow(true)
        JarvisState.level.value = 0.7f
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(900))
        assertEquals("une bulle et une lueur", 2, views().size)
        val screen = Bitmap.createBitmap(822, 700, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.WHITE) }
        val canvas = android.graphics.Canvas(screen)
        views().forEach { view ->
            val full = view.layoutParams.width == WindowManager.LayoutParams.MATCH_PARENT
            fun size(max: Int) = View.MeasureSpec.makeMeasureSpec(max, if (full) View.MeasureSpec.EXACTLY else View.MeasureSpec.AT_MOST)
            view.measure(size(822), size(700)); view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            canvas.save(); if (!full) canvas.translate((822 - view.width) / 2f, 88f); view.draw(canvas); canvas.restore()
        }
        File("build/screens").mkdirs()
        File("build/screens/70-bulle.png").outputStream().use { screen.compress(Bitmap.CompressFormat.PNG, 100, it) }
        views().first { it.isClickable }.performClick()
        assertTrue("un appui arrête tout", stopped)
        control.hideBubble(); control.glow(false)
        assertTrue(views().isEmpty())
    }

    @Test fun `aide`() {
        installed()
        JarvisState.running.value = true; JarvisState.phase.value = Phase.WAITING
        open { rule.onNodeWithContentDescription("Ce que tu peux dire").performClick(); shot("60-aide"); rule.onNode(hasText("Écran d'accueil", substring = true)).performScrollTo(); shot("61-aide-bas") }
    }
}
