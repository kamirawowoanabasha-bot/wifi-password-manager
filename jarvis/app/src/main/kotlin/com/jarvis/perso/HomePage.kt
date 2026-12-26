package com.jarvis.perso

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jarvis.perso.JarvisState.Phase
import com.jarvis.perso.core.EyesMode

@Composable
fun HomePage(ready: Ready, nav: Nav) {
    val context = LocalContext.current
    val phase by JarvisState.phase.collectAsStateWithLifecycle()
    val live by JarvisState.live.collectAsStateWithLifecycle()
    val eyes by JarvisState.eyes.collectAsStateWithLifecycle()
    val seen by JarvisState.seen.collectAsStateWithLifecycle()
    val on = phase != Phase.OFF
    fun send(action: String?, text: String? = null) = JarvisService.send(context, action, text)
    fun start() = if (ready.microphone) send(null) else nav.askPermissions()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val orb = min(min(maxWidth * 0.86f, maxHeight * 0.46f), 380.dp)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 16.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("JARVIS", Modifier.weight(1f), MaterialTheme.colorScheme.primary, fontFamily = TitleFont, fontWeight = FontWeight.SemiBold, fontSize = 24.sp, letterSpacing = 7.sp)
                IconButton({ nav.open(Place.HELP) }) { Glyph(R.drawable.ic_help, about = "Ce que tu peux dire") }
            }
            Reactor(phase, if (on) "Parler à Jarvis" else "Démarrer Jarvis", Modifier.size(orb)) {
                when {
                    !on -> start()
                    live || phase == Phase.WAITING -> send(JarvisService.ACTION_LISTEN)
                    phase != Phase.LOADING -> send(JarvisService.ACTION_HUSH)
                }
            }
            Status(phase, live)
            Exchange(nav)
            if (on) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                    RoundAction(R.drawable.ic_mic, "Parler", on = live || phase == Phase.LISTENING) { send(JarvisService.ACTION_LISTEN) }
                    RoundAction(R.drawable.ic_hand, "Gestes", on = eyes == EyesMode.ON) { send(JarvisService.ACTION_GESTURES) }
                    RoundAction(R.drawable.ic_camera, "Regarder") { send(JarvisService.ACTION_ORDER, "Qu'est-ce que tu vois ?") }
                    RoundAction(R.drawable.ic_power, "Éteindre") { send(JarvisService.ACTION_STOP) }
                }
                if (eyes != EyesMode.OFF && seen.isNotBlank()) {
                    Text("$seen\n${if (eyes == EyesMode.ON) "Gestes activés" else "Lève ✌️ pour activer les gestes"}", color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
                }
            } else {
                MainButton("Démarrer Jarvis", Modifier.fillMaxWidth().height(54.dp), onClick = ::start)
            }
            if (ready.left > 0) TodoCard(ready, nav) else NewsCard(nav)
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun Status(phase: Phase, live: Boolean) {
    val followUp by JarvisState.followUp.collectAsStateWithLifecycle()
    val doing by JarvisState.doing.collectAsStateWithLifecycle()
    val (title, hint) = when (phase) {
        Phase.OFF -> "Jarvis est éteint" to "Touche l'orbe pour le réveiller"
        Phase.LOADING -> "Réveil en cours…" to "Encore quelques secondes"
        Phase.WAITING -> if (followUp) "Et ensuite ?" to "Donne ton prochain ordre, sans redire Jarvis" else "Dis « Jarvis »" to "ou touche l'orbe pour parler"
        Phase.LISTENING -> "Je t'écoute…" to if (live) "Parle normalement. Touche l'orbe pour raccrocher" else "Dis ce que tu veux"
        Phase.WORKING -> "Je m'en occupe…" to doing.ifEmpty { "Touche l'orbe pour arrêter" }
        Phase.SPEAKING -> "Je te réponds" to "Dis « stop » ou touche l'orbe pour me couper"
    }
    Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, fontFamily = TitleFont, fontWeight = FontWeight.SemiBold, fontSize = 25.sp, textAlign = TextAlign.Center)
        Hint(hint)
    }
}

/** La dernière demande et sa réponse. Un appui ouvre toute la discussion. */
@Composable
private fun Exchange(nav: Nav) {
    val context = LocalContext.current
    val heard by JarvisState.heard.collectAsStateWithLifecycle()
    val answer by JarvisState.answer.collectAsStateWithLifecycle()
    val question by JarvisState.question.collectAsStateWithLifecycle()
    if (heard.isBlank() && answer.isBlank()) return
    Panel(Modifier.animateContentSize().clickable(onClickLabel = "Voir la discussion") { nav.open(Place.CHAT) }.heightIn(min = 56.dp)) {
        if (heard.isNotBlank()) Text("« $heard »", color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (answer.isNotBlank()) Text(answer, fontSize = 17.sp, lineHeight = 24.sp, maxLines = 7, overflow = TextOverflow.Ellipsis)
        if (question != null) YesNo({ JarvisService.send(context, JarvisService.ACTION_YES) }, { JarvisService.send(context, JarvisService.ACTION_NO) })
    }
}

@Composable
private fun TodoCard(ready: Ready, nav: Nav) = Panel(Modifier.clickable { nav.open(Place.SETUP) }) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Glyph(R.drawable.ic_bolt)
        Column(Modifier.weight(1f)) {
            Strong(if (ready.left == 1) "Il reste une étape" else "Il reste ${ready.left} étapes")
            Hint(
                "Pour que Jarvis soit au complet : " + listOfNotNull(
                    "les autorisations".takeIf { !ready.permissions }, "le contrôle du téléphone".takeIf { !ready.control }, "rester allumé".takeIf { !ready.staysOn }, "l'intelligence gratuite".takeIf { !ready.key },
                ).joinToString(", ") + ".",
            )
        }
        Glyph(R.drawable.ic_next, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Ce qui vient d'arriver dans cette version. Disparaît une fois lu. */
@Composable
private fun NewsCard(nav: Nav) {
    val settings = LocalSettings.current
    val seen by setting { newsSeen }
    val natural by Pack.VOICE.status.collectAsStateWithLifecycle()
    if (seen >= NEWS) return
    Panel {
        Strong("Nouveau dans Jarvis 2.6")
        Hint("Il voit tes gestes de plus loin, sur le côté et à gauche, sans rapprocher ni tourner ton téléphone. Ta main doit juste être entière devant la caméra.")
        Hint("☝️ fait défiler presque aussitôt, et tu peux le refaire tout de suite. Garde le doigt levé : ça défile tout seul.")
        Hint("Il fait moins travailler ton téléphone quand il reste allumé, surtout quand rien ne bouge devant la caméra : là, il se repose.")
        SideButton("Voir les gestes") { nav.open(Place.GESTURES) }
        if (seen < 25) {
            Hint("Il agit tout seul à l'heure que tu veux : « à 6 h 30, va sur le Play Store et télécharge Solo Leveling Arise », ou « dans 20 minutes, coupe le son ».")
            Hint("« Télécharge Discord » : il trouve l'appli sur le Play Store et lance son installation. Il n'achète jamais rien.")
            Hint("Si ton téléphone a un code, il ne peut pas le taper : déverrouille-le à cette heure-là, ou laisse Jarvis éveillé, branché. Et s'il comprend mal un nom, écris-le-lui dans la discussion.")
            SideButton("Voir ce qui est prévu") { nav.open(Place.REMINDERS) }
        }
        if (seen < 24) {
            Hint("« Rentre dans le son » ouvre en grand le son qui passe. « Mets les paroles », puis « appuie sur la parole… » : il fait défiler jusqu'à elle, et appuie dessus.")
            Hint("Une routine peut se dire d'un trait : « quand je dis bébé fais-moi plaisir, clique sur Spotify, sur bibliothèque, sur ma playlist Akimbo, sur le son Bottega, puis rentre dans le son ».")
        }
        if (seen < 23) {
            Hint("Tes routines vont plus vite : il commence dès que tu as fini de parler, n'attend plus pour rien, et retient où se trouve chaque bouton.")
            Hint("Il sait se servir de la barre de recherche de ton écran d'accueil : « va sur la barre de recherche, écris Spotify, ouvre-le ».")
        }
        if (seen < 22) {
            Hint("Montre-lui une fois, il le refait tout seul. Dis « Jarvis, regarde-moi faire », fais les gestes dans ton appli, puis touche Terminer. Après, il les refait sans IA, donc sans crédit.")
            SideButton("Voir comment faire") { nav.open(Place.ROUTINES) }
        }
        if (seen < 21) {
            Hint("Il comprend aussi bien mieux ce que tu dis. Et s'il ne réagit pas toujours à son nom, apprends-lui ta voix : cinq petites phrases à lire.")
            SideButton("Lui apprendre ma voix") { nav.open(Place.EAR) }
        }
        if (seen < 20) Hint("Tu peux aussi toucher l'orbe et discuter avec lui comme au téléphone, lui faire retenir des choses, et lui demander des rappels ou des routines.")
        if (natural == PackStore.Status.Absent) SideButton("Lui donner une voix naturelle") { nav.open(Place.VOICE) }
        MainButton("J'ai compris") { settings.newsSeen = NEWS }
    }
}

const val NEWS = 26
