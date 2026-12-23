package com.jarvis.perso

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.jarvis.perso.core.EyesMode
import kotlinx.coroutines.flow.MutableStateFlow

/** Ce que l'écran de l'application affiche. */
object JarvisState {
    enum class Phase { OFF, LOADING, WAITING, LISTENING, WORKING, SPEAKING }

    val running = MutableStateFlow(false)
    val phase = MutableStateFlow(Phase.OFF)
    val controlEnabled = MutableStateFlow(false)
    val eyes = MutableStateFlow(EyesMode.OFF)

    /** Ce que la caméra voit en ce moment, pour vérifier un geste dans l'application. */
    val seen = MutableStateFlow("")
    val heard = MutableStateFlow("")
    val answer = MutableStateFlow("")
}

object Notifications {
    const val ID = 1
    private const val CHANNEL = "jarvis"
    private const val CHANNEL_RESTART = "restart"

    private fun open(context: Context, start: Boolean): PendingIntent = PendingIntent.getActivity(
        context, if (start) 1 else 0,
        Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_START, start),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun ongoing(context: Context, eyes: EyesMode): Notification {
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Jarvis à l'écoute", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            context, 2, Intent(context, JarvisService::class.java).setAction(JarvisService.ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_status)
            .setContentTitle(
                when (eyes) {
                    EyesMode.OFF -> "Jarvis t'écoute"
                    EyesMode.GUARD -> "Jarvis t'écoute et guette ✌️"
                    EyesMode.ON -> "Jarvis écoute et regarde tes gestes"
                },
            )
            .setContentText("Dis « Jarvis » suivi de ta demande")
            .setContentIntent(open(context, false))
            .addAction(Notification.Action.Builder(null, "Arrêter Jarvis", stop).build())
            .setOngoing(true)
            .build()
    }

    /** Android interdit d'ouvrir le micro tout seul après un redémarrage : il faut un appui de l'utilisateur. */
    fun offerRestart(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL_RESTART, "Relancer Jarvis", NotificationManager.IMPORTANCE_DEFAULT))
        manager.notify(
            2,
            Notification.Builder(context, CHANNEL_RESTART)
                .setSmallIcon(R.drawable.ic_status)
                .setContentTitle("Jarvis est en pause")
                .setContentText("Touche ici pour le réactiver")
                .setContentIntent(open(context, true))
                .setAutoCancel(true)
                .build(),
        )
    }
}
