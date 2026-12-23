package com.jarvis.perso

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jarvis.perso.JarvisState.Phase
import com.jarvis.perso.core.EyesMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Colors = darkColorScheme(
    primary = Color(0xFF5CE1FF), onPrimary = Color(0xFF04202B), background = Color(0xFF07121C), onBackground = Color(0xFFE8F4FA),
    surface = Color(0xFF0E1F2E), onSurface = Color(0xFFE8F4FA), onSurfaceVariant = Color(0xFFA6BECC), outline = Color(0xFF3B5768),
)

class MainActivity : ComponentActivity() {
    /** Change à chaque retour dans l'application, pour relire les autorisations. */
    private var refresh by mutableIntStateOf(0)
    private var startRequested by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) read(intent)
        setContent { MaterialTheme(colorScheme = Colors) { JarvisScreen(refresh) { refresh++ } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        read(intent)
    }

    /** Ouverture par la notification de relance, ou comme assistant du téléphone. */
    private fun read(intent: Intent) {
        startRequested = intent.action == Intent.ACTION_ASSIST || intent.getBooleanExtra(EXTRA_START, false)
    }

    override fun onResume() {
        super.onResume()
        visible = true
        refresh++
        if (startRequested && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            JarvisService.send(this, if (intent.action == Intent.ACTION_ASSIST) JarvisService.ACTION_LISTEN else null)
        }
        startRequested = false
    }

    override fun onPause() {
        visible = false
        super.onPause()
    }

    companion object {
        const val EXTRA_START = "start"
        @Volatile var visible = false
            private set
    }
}

private val PERMISSIONS = arrayOf(
    Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA, Manifest.permission.READ_CONTACTS,
    Manifest.permission.CALL_PHONE, Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.POST_NOTIFICATIONS,
)

@Composable
fun JarvisScreen(refresh: Int, onChanged: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    val running by JarvisState.running.collectAsStateWithLifecycle()
    val phase by JarvisState.phase.collectAsStateWithLifecycle()
    val control by JarvisState.controlEnabled.collectAsStateWithLifecycle()
    val eyes by JarvisState.eyes.collectAsStateWithLifecycle()
    val seen by JarvisState.seen.collectAsStateWithLifecycle()
    val heard by JarvisState.heard.collectAsStateWithLifecycle()
    val answer by JarvisState.answer.collectAsStateWithLifecycle()

    fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    val missing = remember(refresh) { PERMISSIONS.filterNot(::granted) }
    val micAllowed = Manifest.permission.RECORD_AUDIO !in missing
    val hasKey = remember(refresh) { settings.hasApiKey }
    val batteryAllowed = remember(refresh) { KeepAlive.batteryAllowed(context) }
    val brandTip = remember { KeepAlive.brandTip() }
    val staysOn = batteryAllowed && (brandTip == null || remember(refresh) { settings.brandTipDone })
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onChanged() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("JARVIS", fontSize = 22.sp, fontWeight = FontWeight.Light, letterSpacing = 8.sp, color = MaterialTheme.colorScheme.primary)
            Orb(phase) { if (running) JarvisService.send(context, JarvisService.ACTION_LISTEN) else if (micAllowed) JarvisService.send(context) else ask.launch(PERMISSIONS) }
            Text(
                when (phase) {
                    Phase.OFF -> "Jarvis est éteint"
                    Phase.LOADING -> "Réveil en cours…"
                    Phase.WAITING -> "Dis « Jarvis », puis ta demande"
                    Phase.LISTENING -> "Je t'écoute…"
                    Phase.WORKING -> "Je m'en occupe…"
                    Phase.SPEAKING -> "Je te réponds"
                },
                fontSize = 18.sp, textAlign = TextAlign.Center,
            )
            if (heard.isNotBlank()) Text("Toi : $heard", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            if (answer.isNotBlank()) Text(answer, textAlign = TextAlign.Center)
            if (running && eyes != EyesMode.OFF && seen.isNotBlank()) {
                Text("$seen\n${if (eyes == EyesMode.ON) "Gestes activés" else "Lève ✌️ pour activer les gestes"}", color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
            }

            if (running) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton({ JarvisService.send(context, JarvisService.ACTION_GESTURES) }) { Text(if (eyes == EyesMode.ON) "Couper la caméra" else "Commander par gestes") }
                    OutlinedButton({ JarvisService.send(context, JarvisService.ACTION_STOP) }) { Text("Éteindre") }
                }
            } else {
                Button({ JarvisService.send(context) }, Modifier.fillMaxWidth().height(54.dp), enabled = micAllowed) { Text("Démarrer Jarvis", fontSize = 17.sp) }
            }

            if (missing.isNotEmpty() || !control || !staysOn || !hasKey) Heading("Installation")
            Step(1, "Autorisations", missing.isEmpty(), "Micro, caméra, contacts, téléphone et notifications.") {
                Button({ ask.launch(PERMISSIONS) }) { Text("Autoriser") }
                TextButton({ context.startActivity(appInfo(context.packageName)) }) { Text("Rien ne s'affiche ? Ouvre les infos de l'appli, puis Autorisations") }
            }
            Step(2, "Contrôle du téléphone", control, "Pour toucher, écrire et faire défiler à ta place.") { ControlStep(settings) }
            Step(3, "Rester allumé", staysOn, "Pour qu'Android ne coupe pas Jarvis et ne décoche plus l'étape 2.") {
                if (!batteryAllowed) Button({ context.startActivity(KeepAlive.askBattery(context)) }) { Text("Autoriser") }
                if (brandTip != null && !settings.brandTipDone) {
                    Hint(brandTip)
                    OutlinedButton({ context.startActivity(appInfo(context.packageName)) }) { Text("Ouvrir les infos de l'appli") }
                    TextButton({ settings.brandTipDone = true; onChanged() }) { Text("C'est fait") }
                }
            }
            KeyStep(settings, hasKey, onChanged)
            EarStep()

            if (running) TryIt()
            Heading("Ce que tu peux dire")
            Card {
                EXAMPLES.forEach { Text("« Jarvis, $it »", color = MaterialTheme.colorScheme.onSurface) }
                if (hasKey) AI_EXAMPLES.forEach { Text("« Jarvis, $it »", color = MaterialTheme.colorScheme.primary) }
            }
            Heading("Les gestes")
            Card {
                GuardSwitch(settings, running)
                Hint("Montre ta main entière et garde-la immobile une demi-seconde. Pour ✋, tourne la paume vers l'écran. Si un geste ne passe pas, regarde en haut de cette page : Jarvis écrit ce que voit la caméra. Pour arrêter : « Jarvis, arrête les gestes », ou « Jarvis, éteins la caméra » pour tout couper.")
                GESTURES.forEach { Text(it) }
            }
            Hint("Ta voix et tes gestes sont analysés sur le téléphone. Avec une clé d'IA, ce que Jarvis ne comprend pas seul est envoyé à ${if (settings.usesClaude) "Anthropic" else "Google"} : la demande (et son enregistrement pour Google), l'écran concerné et les photos demandées.")
            Hint((listOf(KeepAlive.phone(context), "Derniers arrêts :") + remember(refresh) { KeepAlive.lastStops(context) }.ifEmpty { listOf("aucun") }).joinToString("\n"))
            Spacer(Modifier.height(12.dp))
        }
    }
}

private fun appInfo(packageName: String) = Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))

private val EXAMPLES = listOf(
    "ouvre YouTube", "appelle Maman", "envoie un message WhatsApp à Karim pour dire que j'arrive", "mets un réveil à 7 heures 30",
    "monte le volume", "allume la lampe", "lis mes notifications", "vidéo suivante", "clique sur Rechercher", "écris bonjour", "emmène-moi à la gare",
    "ouvre Discord, scrolle et ouvre mes mails", "ouvre TikTok et scrolle trois fois", "quand je dis la zique, ouvre Spotify",
)
private val AI_EXAMPLES = listOf("qu'est-ce que tu vois ?", "quel temps fera-t-il demain à Lyon ?", "ouvre WhatsApp et résume mes derniers messages")
private val GESTURES = listOf(
    "☝️  Vidéo ou page suivante", "✋  Pause ou lecture", "✊  Retour", "👍  Tiens-le : le son monte (ou « oui »)", "👎  Tiens-le : le son baisse (ou « non »)", "✌️  Active les gestes. Refais-le et Jarvis t'écoute", "🤟  Écran d'accueil",
)

@Composable
private fun Orb(phase: Phase, onClick: () -> Unit) {
    val active = phase == Phase.LISTENING || phase == Phase.WORKING || phase == Phase.SPEAKING
    val pulse = if (active) {
        rememberInfiniteTransition(label = "orbe").animateFloat(0.86f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pouls").value
    } else 0.92f
    val color = if (phase == Phase.OFF) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary
    Box(
        Modifier.size(170.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Parler à Jarvis", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2 * pulse
            drawCircle(color.copy(alpha = 0.10f), r)
            drawCircle(color.copy(alpha = 0.45f), r * 0.94f, style = Stroke(2.dp.toPx()))
            drawCircle(color, r * 0.68f, style = Stroke(3.dp.toPx()))
            drawCircle(color.copy(alpha = 0.85f), r * 0.24f)
        }
    }
}

@Composable
private fun Heading(text: String) = Text(text, Modifier.fillMaxWidth().padding(top = 10.dp), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)

@Composable
private fun Hint(text: String) = Text(text, fontSize = 14.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Card(content: @Composable () -> Unit) = Column(
    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp)).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(9.dp),
) { content() }

@Composable
private fun Step(number: Int, title: String, done: Boolean, about: String, content: @Composable () -> Unit) = Card {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (done) "✓" else "$number", Modifier.width(26.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
    }
    if (!done) { Hint(about); content() }
}

/** Trois cas à ne pas confondre : jamais coché, décoché par Android, ou coché mais pas encore rebranché. */
@Composable
private fun ControlStep(settings: Settings) {
    val context = LocalContext.current
    val checked by produceState(KeepAlive.controlChecked(context)) { while (true) { value = KeepAlive.controlChecked(context); delay(1_000) } }
    if (checked) {
        Hint("C'est bien coché : Android rebranche Jarvis, attends quelques secondes. Si rien ne change au bout d'une minute, décoche-le puis recoche-le.")
        OutlinedButton({ context.startActivity(accessibility(context)) }) { Text("Ouvrir l'accessibilité") }
        return
    }
    if (settings.hadControl) {
        Hint("Android a décoché cet accès. Il le fait quand l'appli est fermée de force : bouton « Forcer l'arrêt », « Tout fermer », ou économie de batterie. L'étape 3 sert à l'éviter.")
    }
    Hint("a. Ouvre l'accessibilité, choisis « Jarvis » (parfois dans « Applications téléchargées » ou « Services installés ») et active-le.")
    Button({ context.startActivity(accessibility(context)) }) { Text("Ouvrir l'accessibilité") }
    Hint("b. Si Android affiche « Paramètre restreint » : ouvre les infos de l'appli, touche les 3 points en haut à droite, puis « Autoriser les paramètres restreints ». Recommence ensuite l'étape a.")
    OutlinedButton({ context.startActivity(appInfo(context.packageName)) }) { Text("Ouvrir les infos de l'appli") }
}

/** Ouvre la liste de l'accessibilité, en montrant la ligne de Jarvis sur les téléphones qui savent le faire. */
private fun accessibility(context: Context): Intent {
    val row = ComponentName(context, PhoneControlService::class.java).flattenToString()
    return Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS)
        .putExtra(":settings:fragment_args_key", row)
        .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", row) })
}

@Composable
private fun KeyStep(settings: Settings, hasKey: Boolean, onChanged: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val claude = hasKey && settings.usesClaude
    fun browse(url: String) = context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    fun save() {
        if (key.startsWith("sk-ant-")) { settings.apiKey = key; key = ""; onChanged(); return }
        checking = true
        problem = null
        scope.launch {
            problem = Gemini({ null }).check(key)
            checking = false
            if (problem == null) { settings.apiKey = key; key = ""; onChanged() }
        }
    }

    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (hasKey && !claude) "✓" else "4", Modifier.width(26.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Intelligence (gratuit)", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        }
        if (hasKey && !claude) {
            Hint("L'IA de Google est branchée. Son usage gratuit est limité chaque jour : une fois la limite atteinte, Jarvis continue sans elle jusqu'au lendemain.")
            TextButton({ settings.apiKey = null; onChanged() }) { Text("Supprimer la clé") }
            return@Card
        }
        if (claude) Hint("Ta clé Claude demande du crédit payant. Pour passer au gratuit, remplace-la par une clé Google :")
        else Hint("Jarvis marche sans. Avec une clé Google, gratuite et sans carte bancaire, il comprend les demandes compliquées, répond aux questions, décrit ce que voit la caméra et se débrouille dans les applis.")
        Hint("a. Ouvre le site de Google, connecte-toi, touche « Créer une clé API » (« Create API key »), puis copie la clé.")
        Button({ browse("https://aistudio.google.com/apikey") }) { Text("Obtenir ma clé gratuite") }
        Hint("b. Reviens ici, colle la clé et enregistre. Ne la donne à personne.")
        OutlinedTextField(
            key, { key = it.trim(); problem = null }, Modifier.fillMaxWidth(), label = { Text("Colle ta clé ici") }, singleLine = true, isError = problem != null,
            supportingText = problem?.let { { Text(it) } },
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Button(::save, enabled = key.isNotBlank() && !checking) { Text(if (checking) "Vérification…" else "Enregistrer") }
        Hint("En gratuit, Google peut relire ce que tu envoies pour améliorer ses produits (pas en Europe, selon ses conditions). Évite les demandes très personnelles.")
        if (claude) Row {
            TextButton({ browse("https://platform.claude.com/spending/billing") }) { Text("Crédit Claude") }
            TextButton({ settings.apiKey = null; onChanged() }) { Text("Supprimer la clé") }
        }
    }
}

/** Écoute précise : un gros téléchargement, une seule fois, puis tout se passe sur le téléphone. */
@Composable
private fun EarStep() {
    val context = LocalContext.current
    val store = remember { FineEarStore(context) }
    val status by FineEarStore.current.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { while (true) { store.refresh(); delay(1_000) } }
    val ready = status == FineEarStore.Status.Ready
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (ready) "✓" else "5", Modifier.width(26.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Écoute précise (gratuit)", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        }
        val now = status
        when {
            !store.supported -> { Hint("Ton téléphone n'a pas assez de mémoire vive pour cette option. Jarvis garde son écoute normale."); return@Card }
            now is FineEarStore.Status.Ready -> Hint("Jarvis réécoute chaque demande avec un moteur bien plus précis, sans Internet.")
            now is FineEarStore.Status.Downloading -> Hint(if (now.percent == null) "En attente du Wi-Fi…" else "Téléchargement : ${now.percent} %. Tu peux quitter l'application, puis revenir ici.")
            now is FineEarStore.Status.Installing -> Hint("Installation : ${now.percent} %. Laisse l'application ouverte.")
            else -> {
                Hint("Pour que Jarvis se trompe beaucoup moins sur les mots. À télécharger une seule fois en Wi-Fi : 490 Mo, et 1,5 Go libres pendant l'installation. Ensuite, ta voix reste sur le téléphone.")
                if (now is FineEarStore.Status.Failed) Text(now.message, color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
                Button({ store.download() }) { Text("Télécharger") }
            }
        }
        if (now != FineEarStore.Status.Absent && now !is FineEarStore.Status.Installing) TextButton({ store.remove() }) { Text(if (now is FineEarStore.Status.Downloading) "Annuler" else "Supprimer") }
    }
}

@Composable
private fun GuardSwitch(settings: Settings, running: Boolean) {
    val context = LocalContext.current
    var on by remember { mutableStateOf(settings.guardGesture) }
    fun set(value: Boolean) { on = value; settings.guardGesture = value; if (running) JarvisService.send(context, JarvisService.ACTION_GUARD) }
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = ::set), verticalAlignment = Alignment.CenterVertically) {
        Text("Activer les gestes avec ✌️", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        Switch(on, onCheckedChange = null)
    }
    Hint(
        if (on) "Lève deux doigts, sans rien dire. Pour voir ce signe, la caméra avant reste ouverte tant que l'écran est allumé : le point vert d'Android est normal et la batterie baisse plus vite. Aucune image n'est gardée ni envoyée."
        else "Dis « Jarvis, active la caméra » pour utiliser les gestes.",
    )
}

@Composable
private fun TryIt() {
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    fun send() { if (text.isNotBlank()) { JarvisService.send(context, JarvisService.ACTION_TEXT, text); text = "" } }
    OutlinedTextField(
        text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Ou écris ta demande") }, singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }),
        trailingIcon = { TextButton(::send, enabled = text.isNotBlank()) { Text("Envoyer") } },
    )
}
