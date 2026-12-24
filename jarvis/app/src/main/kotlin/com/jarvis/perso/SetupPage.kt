package com.jarvis.perso

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class SetupStep(val title: String) {
    HELLO("Bonjour, je suis Jarvis"), PERMISSIONS("Laisse-moi t'entendre"), CONTROL("Laisse-moi agir à ta place"), BATTERY("Garde-moi allumé"), KEY("Rends-moi intelligent"), VOICE("Donne-moi une vraie voix"), EAR("Affine mon oreille"), DONE("C'est prêt !"),
}

/** Installation guidée : une seule chose par écran, tout peut être passé. */
@Composable
fun SetupPage(ready: Ready, nav: Nav) {
    val context = LocalContext.current
    val settings = LocalSettings.current
    fun done(step: SetupStep) = when (step) { SetupStep.PERMISSIONS -> ready.permissions; SetupStep.CONTROL -> ready.control; SetupStep.BATTERY -> ready.staysOn; SetupStep.KEY -> ready.key; else -> true }
    var step by rememberSaveable { mutableStateOf(if (!settings.welcomed) SetupStep.HELLO else SetupStep.entries.firstOrNull { !done(it) } ?: SetupStep.HELLO) }
    fun go(by: Int) { step = SetupStep.entries[(step.ordinal + by).coerceIn(0, SetupStep.entries.size - 1)] }
    /** Pour quelqu'un qui découvre Jarvis, rien n'est « nouveau ». */
    fun welcome() { if (!settings.welcomed) settings.newsSeen = NEWS; settings.welcomed = true }
    fun finish() { welcome(); if (!JarvisState.running.value && ready.microphone) JarvisService.send(context); nav.open(Place.HOME) }

    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 22.dp)) {
        LinearProgressIndicator({ (step.ordinal + 1f) / SetupStep.entries.size }, Modifier.fillMaxWidth().padding(top = 18.dp).height(4.dp).clip(CircleShape), trackColor = MaterialTheme.colorScheme.outlineVariant, drawStopIndicator = {})
        key(step) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 18.dp), Arrangement.spacedBy(14.dp)) {
                if (step == SetupStep.HELLO || step == SetupStep.DONE) Reactor(JarvisState.Phase.WAITING, "Jarvis", Modifier.size(230.dp).align(Alignment.CenterHorizontally)) {}
                Text(step.title, fontFamily = TitleFont, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 34.sp)
                when (step) {
                    SetupStep.HELLO -> { Hint("On installe tout ensemble, une chose à la fois. Tu peux passer une étape et y revenir plus tard."); NameField() }
                    SetupStep.PERMISSIONS -> PermissionsCard(ready, nav)
                    SetupStep.CONTROL -> ControlCard(ready.control)
                    SetupStep.BATTERY -> BatteryCard(ready.staysOn, nav.refresh)
                    SetupStep.KEY -> KeyCard(ready.key, nav.refresh)
                    SetupStep.VOICE -> PackCard(Pack.VOICE, "Voix naturelle", "Une voix bien plus humaine que celle du téléphone, sans Internet. À télécharger une seule fois en Wi-Fi : 130 Mo.", "Installée. Tu pourras choisir parmi dix voix dans les réglages.")
                    SetupStep.EAR -> PackCard(Pack.EAR, "Écoute précise", "Pour qu'il se trompe beaucoup moins sur les mots. À télécharger une seule fois en Wi-Fi : 490 Mo, et 1,5 Go libres pendant l'installation. Ta voix reste sur le téléphone.", "Installée.")
                    SetupStep.DONE -> {
                        Hint("Démarre Jarvis, puis essaie :")
                        listOf("« Jarvis, quelle heure est-il ? »", "« Jarvis, ouvre YouTube et scrolle »", "« Jarvis, rappelle-moi dans une heure de boire de l'eau »").forEach { Text(it, fontSize = 17.sp) }
                        if (ready.key) Hint("Ou touche l'orbe et parle-lui normalement.")
                        if (ready.left > 0) Hint("Les étapes passées t'attendent sur l'accueil.")
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            if (step == SetupStep.HELLO) TextButton({ welcome(); nav.open(Place.HOME) }) { Text("Plus tard") } else TextButton({ go(-1) }) { Text("Retour") }
            val optional = step == SetupStep.VOICE || step == SetupStep.EAR
            when {
                step == SetupStep.DONE -> MainButton(if (ready.microphone) "Démarrer Jarvis" else "Terminer") { finish() }
                done(step) && !optional -> MainButton("Continuer") { go(1) }
                else -> SideButton(if (optional) "Continuer" else "Passer") { go(1) }
            }
        }
    }
}

// --- Cartes partagées avec les réglages ---

/** Titre d'une chose à installer, avec une coche une fois faite. */
@Composable
private fun Task(title: String, done: Boolean) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
    if (done) Box(Modifier.size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), Alignment.Center) { Glyph(R.drawable.ic_check, Modifier.size(18.dp), MaterialTheme.colorScheme.onPrimary, "Fait") }
    Strong(title)
}

private fun appInfo(packageName: String) = Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))

@Composable
fun PermissionsCard(ready: Ready, nav: Nav) = Panel {
    val context = LocalContext.current
    Task("Autorisations", ready.permissions)
    if (ready.permissions) { Hint("Micro, caméra, contacts, téléphone et notifications : tout est autorisé."); return@Panel }
    Hint("Le micro pour t'entendre, la caméra pour les gestes, les contacts et le téléphone pour appeler, les notifications pour les rappels.")
    MainButton("Autoriser") { nav.askPermissions() }
    Hint("Rien ne s'affiche ? Ouvre les infos de l'appli, puis Autorisations.")
    SideButton("Ouvrir les infos de l'appli") { context.startActivity(appInfo(context.packageName)) }
}

/** Trois cas à ne pas confondre : jamais coché, décoché par Android, ou coché mais pas encore rebranché. */
@Composable
fun ControlCard(done: Boolean) = Panel {
    val context = LocalContext.current
    val settings = LocalSettings.current
    val checked by produceState(KeepAlive.controlChecked(context)) { while (true) { value = KeepAlive.controlChecked(context); delay(1_000) } }
    Task("Contrôle du téléphone", done)
    when {
        done -> Hint("Jarvis peut toucher, écrire et faire défiler à ta place.")
        checked -> {
            Hint("C'est bien coché : Android rebranche Jarvis, attends quelques secondes. Si rien ne change au bout d'une minute, décoche-le puis recoche-le.")
            SideButton("Ouvrir l'accessibilité") { context.startActivity(accessibility(context)) }
        }
        else -> {
            Hint(if (settings.hadControl) "Android a décoché cet accès. Il le fait quand l'appli est fermée de force : bouton « Forcer l'arrêt », « Tout fermer », ou économie de batterie. « Rester allumé » sert à l'éviter." else "Pour toucher, écrire et faire défiler à ta place dans les applis.")
            Hint("1. Ouvre l'accessibilité, choisis « Jarvis » (parfois dans « Applications téléchargées » ou « Services installés ») et active-le.")
            MainButton("Ouvrir l'accessibilité") { context.startActivity(accessibility(context)) }
            Hint("2. Si Android affiche « Paramètre restreint » : ouvre les infos de l'appli, touche les 3 points en haut à droite, puis « Autoriser les paramètres restreints ». Recommence ensuite le 1.")
            SideButton("Ouvrir les infos de l'appli") { context.startActivity(appInfo(context.packageName)) }
        }
    }
}

/** Ouvre la liste de l'accessibilité, en montrant la ligne de Jarvis sur les téléphones qui savent le faire. */
private fun accessibility(context: Context): Intent {
    val row = ComponentName(context, PhoneControlService::class.java).flattenToString()
    return Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS)
        .putExtra(":settings:fragment_args_key", row)
        .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", row) })
}

@Composable
fun BatteryCard(done: Boolean, onChanged: () -> Unit) = Panel {
    val context = LocalContext.current
    val settings = LocalSettings.current
    Task("Rester allumé", done)
    if (done) { Hint("Android ne coupera pas Jarvis pour économiser la batterie."); return@Panel }
    Hint("Pour qu'Android ne coupe pas Jarvis et ne décoche plus le contrôle du téléphone.")
    if (!KeepAlive.batteryAllowed(context)) MainButton("Autoriser") { context.startActivity(KeepAlive.askBattery(context)) }
    val tip = KeepAlive.brandTip()
    if (tip != null && !settings.brandTipDone) {
        Hint(tip)
        SideButton("Ouvrir les infos de l'appli") { context.startActivity(appInfo(context.packageName)) }
        TextButton({ settings.brandTipDone = true; onChanged() }) { Text("C'est fait") }
    }
}

@Composable
fun KeyCard(hasKey: Boolean, onChanged: () -> Unit) = Panel {
    val context = LocalContext.current
    val settings = LocalSettings.current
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

    Task("Intelligence (gratuite)", hasKey && !claude)
    if (hasKey && !claude) {
        Hint("L'IA de Google est branchée. Son usage gratuit est limité chaque jour : une fois la limite atteinte, Jarvis continue sans elle jusqu'au lendemain.")
        TextButton({ settings.apiKey = null; onChanged() }) { Text("Supprimer la clé") }
        return@Panel
    }
    if (claude) Hint("Ta clé Claude demande du crédit payant. Pour passer au gratuit, remplace-la par une clé Google :")
    else Hint("Avec une clé Google, gratuite et sans carte bancaire, tu peux discuter avec Jarvis, lui demander des choses compliquées, lui montrer ce que voit la caméra et le laisser se débrouiller dans les applis. Sans elle, il fait seulement les ordres simples.")
    Hint("1. Ouvre le site de Google, connecte-toi, touche « Créer une clé API » (« Create API key »), puis copie la clé.")
    MainButton("Obtenir ma clé gratuite") { browse("https://aistudio.google.com/apikey") }
    Hint("2. Reviens ici, colle la clé et enregistre. Ne la donne à personne.")
    OutlinedTextField(
        key, { key = it.trim(); problem = null }, Modifier.fillMaxWidth(), label = { Text("Colle ta clé ici") }, singleLine = true, isError = problem != null,
        supportingText = problem?.let { { Text(it) } },
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
    MainButton(if (checking) "Vérification…" else "Enregistrer", enabled = key.isNotBlank() && !checking) { save() }
    Hint("En gratuit, Google peut relire ce que tu envoies pour améliorer ses produits (pas en Europe, selon ses conditions). Évite les demandes très personnelles.")
    if (claude) Row {
        TextButton({ browse("https://platform.claude.com/spending/billing") }) { Text("Crédit Claude") }
        TextButton({ settings.apiKey = null; onChanged() }) { Text("Supprimer la clé") }
    }
}

/** Un gros téléchargement, une seule fois, puis tout se passe sur le téléphone. */
@Composable
fun PackCard(pack: Pack, title: String, about: String, installed: String) = Panel {
    val context = LocalContext.current
    val store = remember(pack) { PackStore(context, pack) }
    val status by pack.status.collectAsStateWithLifecycle()
    var asking by remember { mutableStateOf(false) }
    LaunchedEffect(pack) { while (true) { store.refresh(); delay(1_000) } }
    Task("$title (gratuite)", status == PackStore.Status.Ready)
    val now = status
    when {
        !store.supported -> { Hint("Ton téléphone n'a pas assez de mémoire vive pour cette option. Jarvis marche sans."); return@Panel }
        now is PackStore.Status.Ready -> Hint(installed)
        now is PackStore.Status.Downloading -> {
            now.percent?.let { percent -> LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth()) }
            Hint(if (now.percent == null) "En attente du Wi-Fi…" else "Téléchargement : ${now.percent} %. Tu peux continuer, ça se fait tout seul.")
        }
        now is PackStore.Status.Installing -> { LinearProgressIndicator({ now.percent / 100f }, Modifier.fillMaxWidth()); Hint("Installation : ${now.percent} %. Laisse l'application ouverte.") }
        else -> {
            Hint(about)
            if (now is PackStore.Status.Failed) Text(now.message, color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
            MainButton("Télécharger") { store.download() }
        }
    }
    if (now is PackStore.Status.Downloading) TextButton({ store.remove() }) { Text("Annuler") }
    else if (now is PackStore.Status.Ready || now is PackStore.Status.Failed) TextButton({ asking = true }) { Text("Supprimer") }
    if (asking) Confirm("Supprimer « $title » ? Il faudra la retélécharger pour la remettre.", "Supprimer") { if (it) store.remove(); asking = false }
}
