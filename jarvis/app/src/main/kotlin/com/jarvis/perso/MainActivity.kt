package com.jarvis.perso

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    /** Change à chaque retour dans l'application, pour relire les autorisations. */
    private var refresh by mutableIntStateOf(0)
    private var startRequested by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Jarvis est toujours sombre : l'heure et la batterie doivent rester claires, même si le téléphone est en thème clair.
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        Chat.open(this)
        Memory(this); Routines(this); Reminders(this); Learned(this) // Les lit, pour que les pages les affichent.
        val settings = Settings(this)
        if (savedInstanceState == null) read(intent)
        setContent { JarvisTheme(settings) { App(refresh) { refresh++ } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        read(intent)
    }

    /** Ouverture par la notification de relance, ou comme assistant du téléphone. */
    private fun read(intent: Intent) {
        startRequested = intent.action == Intent.ACTION_ASSIST || intent.getBooleanExtra(EXTRA_START, false)
    }

    override fun onResume() {
        super.onResume()
        front.value = true
        refresh++
        if (startRequested && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            val assist = intent.action == Intent.ACTION_ASSIST
            // Déjà allumé et capable de s'afficher partout : on reste dans l'application où l'on était.
            val stay = !assist || !JarvisState.running.value || !JarvisState.controlEnabled.value
            JarvisService.send(this, if (assist) JarvisService.ACTION_LISTEN else null)
            if (!stay) moveTaskToBack(true)
        }
        startRequested = false
    }

    override fun onPause() {
        front.value = false
        super.onPause()
    }

    companion object {
        const val EXTRA_START = "start"
        /** Vrai quand l'application est à l'écran. */
        val front = MutableStateFlow(false)
        val visible: Boolean get() = front.value
    }
}

enum class Place(val parent: Place?) {
    HOME(null), CHAT(HOME), SETTINGS(HOME), HELP(HOME), SETUP(HOME),
    VOICE(SETTINGS), EAR(SETTINGS), LIVE(SETTINGS), BRAIN(SETTINGS), MEMORY(SETTINGS), ROUTINES(SETTINGS), REMINDERS(SETTINGS), GESTURES(SETTINGS), LOOKS(SETTINGS), PHONE(SETTINGS), ABOUT(SETTINGS),
}

/** Ce que les pages demandent à l'application. */
class Nav(val open: (Place) -> Unit, val back: () -> Unit, val askPermissions: () -> Unit, val refresh: () -> Unit)

@Composable
fun App(refresh: Int, onChanged: () -> Unit) {
    val context = LocalContext.current
    val settings = LocalSettings.current
    val control by JarvisState.controlEnabled.collectAsStateWithLifecycle()
    var screen by rememberSaveable { mutableStateOf(if (settings.needsWelcome(context)) Place.SETUP else Place.HOME) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onChanged() }
    val ready = remember(refresh, control) { Ready.read(context, settings, control) }
    val nav = remember { Nav({ screen = it }, { screen = screen.parent ?: Place.HOME }, { permissions.launch(PERMISSIONS) }, onChanged) }
    BackHandler(screen != Place.HOME) { if (screen == Place.SETUP) settings.welcomed = true; nav.back() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (screen in TABS) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                Tab(screen, Place.HOME, "Accueil", R.drawable.ic_home, R.drawable.ic_home_on, nav)
                Tab(screen, Place.CHAT, "Discussion", R.drawable.ic_chat, R.drawable.ic_chat_on, nav)
                Tab(screen, Place.SETTINGS, "Réglages", R.drawable.ic_settings, R.drawable.ic_settings_on, nav)
            }
        },
    ) { inside ->
        // Le clavier recouvre déjà la barre du bas : on ne se décale que du reste.
        Crossfade(screen, Modifier.fillMaxSize().padding(inside).consumeWindowInsets(inside).imePadding(), tween(180), label = "page") { shown ->
            Box(Modifier.fillMaxSize()) {
                when (shown) {
                    Place.HOME -> HomePage(ready, nav)
                    Place.CHAT -> ChatPage()
                    Place.SETTINGS -> SettingsPage(ready, nav)
                    Place.HELP -> HelpPage(ready, nav)
                    Place.SETUP -> SetupPage(ready, nav)
                    Place.VOICE -> VoicePage(nav)
                    Place.EAR -> EarPage(ready, nav)
                    Place.LIVE -> LivePage(ready, nav)
                    Place.BRAIN -> BrainPage(ready, nav)
                    Place.MEMORY -> MemoryPage(nav)
                    Place.ROUTINES -> RoutinesPage(nav)
                    Place.REMINDERS -> RemindersPage(nav)
                    Place.GESTURES -> GesturesPage(nav)
                    Place.LOOKS -> LooksPage(nav)
                    Place.PHONE -> PhonePage(ready, nav)
                    Place.ABOUT -> AboutPage(nav)
                }
            }
        }
    }
}

private val TABS = setOf(Place.HOME, Place.CHAT, Place.SETTINGS)

@Composable
private fun androidx.compose.foundation.layout.RowScope.Tab(shown: Place, screen: Place, label: String, icon: Int, iconOn: Int, nav: Nav) =
    NavigationBarItem(shown == screen, { nav.open(screen) }, { Icon(painterResource(if (shown == screen) iconOn else icon), null) }, label = { Text(label) })

val PERMISSIONS = arrayOf(
    Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA, Manifest.permission.READ_CONTACTS,
    Manifest.permission.CALL_PHONE, Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.POST_NOTIFICATIONS,
)

/** Ce qui est déjà en place sur ce téléphone. */
data class Ready(val microphone: Boolean, val permissions: Boolean, val control: Boolean, val staysOn: Boolean, val key: Boolean) {
    /** Étapes conseillées qui restent à faire. */
    val left: Int get() = listOf(permissions, control, staysOn, key).count { !it }

    companion object {
        fun read(context: Context, settings: Settings, control: Boolean): Ready {
            fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
            return Ready(
                microphone = granted(Manifest.permission.RECORD_AUDIO), permissions = PERMISSIONS.all(::granted), control = control,
                staysOn = KeepAlive.batteryAllowed(context) && (KeepAlive.brandTip() == null || settings.brandTipDone), key = settings.hasApiKey,
            )
        }
    }
}

/** Seulement pour quelqu'un qui n'a jamais utilisé Jarvis : une mise à jour ne refait pas l'installation. */
private fun Settings.needsWelcome(context: Context) = !welcomed && !hadControl && !hasApiKey && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
