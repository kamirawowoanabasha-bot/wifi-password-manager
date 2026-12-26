package com.jarvis.perso

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Bundle
import android.os.PowerManager
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.LocalTime

/** Ce que Jarvis doit faire tout seul à une heure donnée : il se réveille, réveille le téléphone, et dit ce qu'il a fait. */
object Errands {
    private const val RESULT = "prevu"
    private const val CALL = "prevu-attente"
    /** Après ça, ce n'est plus le moment : mieux vaut prévenir que de le faire par surprise. */
    const val LATE_MS = 12 * 3_600_000L

    /** L'heure de [errand] est venue. Il reste noté tant qu'il n'est pas commencé. */
    fun ring(context: Context, errand: Reminder) {
        if (System.currentTimeMillis() - errand.at > LATE_MS) {
            Reminders(context).remove(errand)
            notify(context, errand, "Je n'ai pas pu le faire à temps : ton téléphone était éteint ou verrouillé.")
            return
        }
        val free = !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked && context.getSystemService(PowerManager::class.java).isInteractive
        // Le téléphone sert déjà : inutile de passer par une page de plus.
        if (free && JarvisState.running.value && PhoneControlService.instance != null) { JarvisService.errand(context, errand.id); return }
        notify(
            context, errand,
            when {
                PhoneControlService.instance == null -> "Il me manque l'accès Accessibilité pour le faire. Touche ici."
                free -> "Je m'en occupe."
                else -> "Déverrouille ton téléphone, je m'occupe du reste."
            },
            urgent = true, loud = !free,
        )
        wake(PhoneControlService.instance ?: context)
    }

    /** Rallume l'écran, et fait ce qui attendait dès que le téléphone est déverrouillé. */
    fun wake(context: Context) {
        runCatching { context.startActivity(WakeActivity.intent(context, watch = false)) }.onFailure { Log.w("Jarvis", "Écran impossible à rallumer", it) }
    }

    /** [urgent] : rallume l'écran si Android l'accepte. [loud] : il faut quelqu'un, ça sonne comme un réveil. Sinon, ce n'est que le résultat, et il n'y a pas de quoi réveiller. */
    fun notify(context: Context, errand: Reminder, text: String, urgent: Boolean = false, loud: Boolean = false) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            if (loud) NotificationChannel(CALL, "Il est l'heure, déverrouille ton téléphone", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build(),
                )
            } else NotificationChannel(RESULT, "Ce que tu as demandé pour plus tard", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) },
        )
        val open = PendingIntent.getActivity(
            context, if (urgent) 5 else 6, if (urgent) WakeActivity.intent(context, watch = false) else Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            idOf(errand),
            Notification.Builder(context, if (loud) CALL else RESULT).setSmallIcon(R.drawable.ic_status).setContentTitle(errand.what).setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text)).setCategory(if (urgent) Notification.CATEGORY_ALARM else Notification.CATEGORY_STATUS).setAutoCancel(true)
                .setContentIntent(open).apply { if (urgent) setFullScreenIntent(open, true) }.build(),
        )
    }

    fun idOf(errand: Reminder) = 200 + errand.id
}

/**
 * Avant l'heure, si l'utilisateur l'a voulu : une page noire qui garde le téléphone éveillé, et donc déverrouillé.
 * À l'heure : rallume l'écran. Si le téléphone a un code, Jarvis ne le contourne pas : il attend que l'utilisateur le déverrouille.
 */
class WakeActivity : ComponentActivity() {
    private var next by mutableStateOf<Reminder?>(null)
    private var locked by mutableStateOf(false)
    private var watching by mutableStateOf(false)
    private var dim by mutableStateOf(false)
    private var minute by mutableStateOf(LocalTime.now())
    private var touchedAt = 0L
    private var asked = false
    private var tries = 0
    private val keyguard get() = getSystemService(KeyguardManager::class.java)
    private val reminders by lazy { Reminders(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        read(intent)
        val settings = Settings(this)
        setContent { JarvisTheme(settings) { next?.let { errand -> WakePage(errand.what, reminders.describe(errand), minute, locked, watching, dim, ::touched, ::unlock, ::finish) } ?: Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) } }
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { step(); delay(STEP_MS) } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        read(intent)
    }

    private fun read(intent: Intent) {
        watching = intent.getBooleanExtra(WATCH, false)
        // Avant l'heure, la page ne doit pas passer devant l'écran verrouillé.
        setShowWhenLocked(!watching)
        setTurnScreenOn(!watching)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        asked = false
        tries = 0
        touched()
    }

    override fun onResume() {
        super.onResume()
        resting.value = watching
        if (watching) WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onPause() {
        resting.value = false
        super.onPause()
    }

    /** Quelqu'un est devant : la page se lit pendant quelques secondes. */
    private fun touched() { touchedAt = PhoneControlService.now(); light(false) }

    private fun light(low: Boolean) {
        dim = low
        window.attributes = window.attributes.apply { screenBrightness = if (low) 0.01f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
    }

    private suspend fun step() {
        minute = LocalTime.now()
        val now = System.currentTimeMillis()
        val due = reminders.due(now).firstOrNull()
        locked = keyguard.isKeyguardLocked
        next = due ?: reminders.all.firstOrNull { it.orders != null }
        val waited = PhoneControlService.now() - touchedAt
        when {
            due == null -> { if (!watching || next == null) finish() else if (!dim && waited > READ_MS) light(true) }
            !locked -> start()
            // Sans code, un simple glissement déverrouille : Android le fait pour nous.
            !asked -> { asked = true; resting.value = false; if (!keyguard.isDeviceLocked) keyguard.requestDismissKeyguard(this, null) }
            // Personne n'est venu : le téléphone peut se rendormir. Dès qu'il sera déverrouillé, ce sera fait.
            waited > WAIT_MS -> window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private suspend fun start() {
        resting.value = false
        light(false)
        val again = tries++ >= 3
        for (errand in reminders.due()) {
            if (again) {
                reminders.ring(errand.id)
                Errands.notify(this, errand, "Je n'ai pas pu démarrer. Ouvre Jarvis, puis redis-le-moi.")
            } else runCatching { JarvisService.errand(this, errand.id) }.onFailure { Log.w("Jarvis", "Démarrage refusé", it) } // Android n'ouvre le micro que si une page de Jarvis est à l'écran : c'est le cas ici.
        }
        for (i in 0 until 40) { if (reminders.due().isEmpty()) return finish(); delay(150) }
    }

    private fun unlock() = keyguard.requestDismissKeyguard(this, null)

    companion object {
        private const val WATCH = "watch"
        private const val STEP_MS = 400L
        private const val READ_MS = 15_000L
        private const val WAIT_MS = 120_000L

        /** La page noire est là : personne n'est devant, la caméra n'a rien à guetter. */
        val resting = MutableStateFlow(false)

        fun intent(context: Context, watch: Boolean): Intent =
            Intent(context, WakeActivity::class.java).putExtra(WATCH, watch).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
    }
}

@Composable
private fun WakePage(what: String, time: String, now: LocalTime, locked: Boolean, watching: Boolean, dim: Boolean, onTouch: () -> Unit, onUnlock: () -> Unit, onQuit: () -> Unit) {
    // Le texte se déplace un peu chaque minute, pour ne pas marquer l'écran.
    val place = remember(now.minute) { (now.minute * 7 % 13 - 6) * 14 }
    Box(
        Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).clickable(remember { MutableInteractionSource() }, null, onClick = onTouch).padding(28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.widthIn(max = 420.dp).offset(y = place.dp).alpha(if (dim) 0.35f else 1f), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
            Text("%d:%02d".format(now.hour, now.minute), fontFamily = TitleFont, fontSize = 64.sp, color = MaterialTheme.colorScheme.primary)
            Text(what, fontFamily = TitleFont, fontSize = 24.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onBackground)
            if (watching) {
                Say("Je m'en occupe $time. Laisse-moi branché, sur cette page, et ne verrouille pas le téléphone.")
                if (!dim) SideButton("Ne plus rester éveillé", onClick = onQuit)
            } else if (locked) {
                Say("Prévu $time. Déverrouille ton téléphone, je m'occupe du reste.")
                MainButton("Déverrouiller", onClick = onUnlock)
                SideButton("Pas maintenant", onClick = onQuit)
            } else Say("C'est l'heure, je m'en occupe.")
        }
    }
}

@Composable
private fun Say(text: String) = Text(text, fontSize = 15.sp, lineHeight = 22.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
