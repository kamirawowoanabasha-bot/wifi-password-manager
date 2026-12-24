package com.jarvis.perso

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.content.edit
import com.jarvis.perso.core.Moment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class Reminder(val id: Int, val what: String, val at: Long)

/** Rappels gardés sur le téléphone : ils sonnent même si Jarvis est éteint, et survivent à un redémarrage. */
class Reminders(private val context: Context, private val now: () -> LocalDateTime = LocalDateTime::now) {
    private val prefs = context.applicationContext.getSharedPreferences("rappels", Context.MODE_PRIVATE)
    private val alarms = context.getSystemService(AlarmManager::class.java)

    init { if (current.value == null) current.value = read() }

    val all: List<Reminder> get() = current.value.orEmpty().sortedBy { it.at }

    private fun read(): List<Reminder> = runCatching {
        JSONArray(prefs.getString("liste", "[]")).let { list -> List(list.length()) { i -> list.getJSONObject(i).let { Reminder(it.getInt("id"), it.getString("quoi"), it.getLong("quand")) } } }
    }.getOrDefault(emptyList())

    private fun save(list: List<Reminder>) {
        current.value = list
        prefs.edit(commit = true) { putString("liste", JSONArray(list.map { JSONObject().put("id", it.id).put("quoi", it.what).put("quand", it.at) }).toString()) }
    }

    fun add(what: String, moment: Moment): Reminder {
        val at = whenIs(moment, now())
        val id = (all.maxOfOrNull { it.id } ?: 0) + 1
        return Reminder(id, what, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()).also { save(all + it); plan(it) }
    }

    fun remove(reminder: Reminder) { alarms.cancel(intent(reminder)); save(all - reminder) }
    fun clear() = all.forEach(::remove)

    /** Remet en place les alarmes, qu'Android oublie quand le téléphone redémarre. Un rappel manqué sonne aussitôt. */
    fun restore() = all.forEach(::plan)

    fun ring(id: Int): Reminder? = all.firstOrNull { it.id == id }?.also { save(all - it) }

    private fun plan(reminder: Reminder) = try {
        alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.at, intent(reminder))
    } catch (_: SecurityException) { // Certaines marques refusent l'heure exacte : mieux vaut un peu tard que jamais.
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.at, intent(reminder))
    }

    private fun intent(reminder: Reminder): PendingIntent = PendingIntent.getBroadcast(
        context, reminder.id, Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.RING).putExtra(ReminderReceiver.ID, reminder.id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun describe(reminder: Reminder): String = describe(Instant.ofEpochMilli(reminder.at).atZone(ZoneId.systemDefault()).toLocalDateTime(), now())

    companion object {
        private val current = MutableStateFlow<List<Reminder>?>(null)
        val flow: StateFlow<List<Reminder>?> get() = current
        internal fun reload() { current.value = null }

        fun whenIs(moment: Moment, now: LocalDateTime): LocalDateTime = when (moment) {
            is Moment.In -> now.plusSeconds(moment.seconds.toLong())
            is Moment.At -> {
                val day = now.toLocalDate().plusDays(moment.day.toLong()).atTime(LocalTime.of(moment.hour, moment.minute))
                val vague = !moment.sure && moment.hour in 1..11
                when {
                    // « Demain à deux heures » : personne ne parle de la nuit.
                    moment.day > 0 -> if (vague && moment.hour < 7) day.plusHours(12) else day
                    day.isAfter(now) -> day
                    // « À huit heures », dit l'après-midi, veut dire ce soir plutôt que demain matin.
                    vague && day.plusHours(12).isAfter(now) -> day.plusHours(12)
                    else -> day.plusDays(1)
                }
            }
        }

        fun describe(at: LocalDateTime, now: LocalDateTime): String {
            val time = "${at.hour} h${if (at.minute == 0) "" else " %02d".format(at.minute)}"
            return when (at.toLocalDate()) {
                now.toLocalDate() -> "à $time"
                now.toLocalDate().plusDays(1) -> "demain à $time"
                else -> "${at.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRANCE))} à $time"
            }
        }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reminders = Reminders(context)
        if (intent.action != RING) { reminders.restore(); return }
        val reminder = reminders.ring(intent.getIntExtra(ID, -1)) ?: return
        val what = reminder.what.replaceFirstChar(Char::uppercase).ifEmpty { "C'est l'heure !" }
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Rappels", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build(),
                )
            },
        )
        manager.notify(
            100 + reminder.id,
            Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_status).setContentTitle(what).setContentText("Rappel de Jarvis")
                .setCategory(Notification.CATEGORY_REMINDER).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, 3, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build(),
        )
        if (JarvisState.running.value) JarvisService.send(context, JarvisService.ACTION_REMIND, reminder.what)
    }

    companion object {
        const val RING = "com.jarvis.perso.RING"
        const val ID = "id"
        private const val CHANNEL = "rappels"
    }
}
