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

/** [what] : ce qu'il faut rappeler. [orders] : ce que Jarvis fera tout seul à ce moment-là ; [what] le dit alors en quelques mots. */
data class Reminder(val id: Int, val what: String, val at: Long, val orders: String? = null)

/** Rappels gardés sur le téléphone : ils sonnent même si Jarvis est éteint, et survivent à un redémarrage. */
class Reminders(private val context: Context, private val now: () -> LocalDateTime = clock) {
    private val prefs = context.applicationContext.getSharedPreferences("rappels", Context.MODE_PRIVATE)
    private val alarms = context.getSystemService(AlarmManager::class.java)

    init { if (current.value == null) current.value = read() }

    val all: List<Reminder> get() = current.value.orEmpty().sortedBy { it.at }

    private fun read(): List<Reminder> = runCatching {
        JSONArray(prefs.getString("liste", "[]")).let { list -> List(list.length()) { i -> list.getJSONObject(i).let { Reminder(it.getInt("id"), it.getString("quoi"), it.getLong("quand"), it.optString("ordres").ifEmpty { null }) } } }
    }.getOrDefault(emptyList())

    private fun save(list: List<Reminder>) {
        current.value = list
        prefs.edit(commit = true) { putString("liste", JSONArray(list.map { JSONObject().put("id", it.id).put("quoi", it.what).put("quand", it.at).put("ordres", it.orders) }).toString()) }
    }

    fun add(what: String, moment: Moment): Reminder = add(what, timeOf(moment), null)

    /** À faire tout seul à [at]. */
    fun add(what: String, at: Long, orders: String?): Reminder = Reminder((all.maxOfOrNull { it.id } ?: 0) + 1, what, at, orders).also { save(all + it); plan(it) }

    fun timeOf(moment: Moment): Long = whenIs(moment, now()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** Les ordres dont l'heure est passée, et qui ne sont pas encore faits. */
    fun due(time: Long = System.currentTimeMillis()): List<Reminder> = all.filter { it.orders != null && it.at <= time }

    fun remove(reminder: Reminder) { alarms.cancel(intent(reminder)); save(all - reminder) }
    fun clear() = all.filter { it.orders == null }.forEach(::remove)

    /** Remet en place les alarmes, qu'Android oublie quand le téléphone redémarre. Un rappel manqué sonne aussitôt. */
    fun restore() = all.forEach(::plan)

    fun ring(id: Int): Reminder? = all.firstOrNull { it.id == id }?.also { save(all - it) }

    private fun plan(reminder: Reminder) = try {
        // Un ordre a besoin d'Internet et de l'écran : comme pour un réveil, Android sort alors tout à fait le téléphone de sa veille.
        if (reminder.orders != null) alarms.setAlarmClock(AlarmManager.AlarmClockInfo(reminder.at, PendingIntent.getActivity(context, 3, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)), intent(reminder))
        else alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.at, intent(reminder))
    } catch (_: SecurityException) { // Certaines marques refusent l'heure exacte : mieux vaut un peu tard que jamais.
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.at, intent(reminder))
    }

    private fun intent(reminder: Reminder): PendingIntent = PendingIntent.getBroadcast(
        context, reminder.id, Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.RING).putExtra(ReminderReceiver.ID, reminder.id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun describe(reminder: Reminder): String = describe(reminder.at)
    fun describe(at: Long): String = describe(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDateTime(), now())
    fun spell(at: Long): String = spell(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDateTime(), now())

    companion object {
        /** Remplacée dans les tests. */
        internal var clock: () -> LocalDateTime = LocalDateTime::now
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

        private fun hour(at: LocalDateTime) = "${at.hour} h${if (at.minute == 0) "" else " %02d".format(at.minute)}"

        /** « Ce soir à 18 h 30 », « demain matin à 6 h 30 » : on ne se trompe pas de moment. */
        fun spell(at: LocalDateTime, now: LocalDateTime): String {
            val tomorrow = at.toLocalDate() == now.toLocalDate().plusDays(1)
            if (at.toLocalDate() != now.toLocalDate() && !tomorrow) return describe(at, now)
            return when (at.hour) {
                in 0..4 -> if (at.isBefore(now.plusHours(12))) "cette nuit" else if (tomorrow) "demain" else "aujourd'hui"
                in 5..11 -> if (tomorrow) "demain matin" else "ce matin"
                in 12..17 -> if (tomorrow) "demain après-midi" else "cet après-midi"
                else -> if (tomorrow) "demain soir" else "ce soir"
            } + " à ${hour(at)}"
        }

        fun describe(at: LocalDateTime, now: LocalDateTime): String {
            val time = hour(at)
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
        val id = intent.getIntExtra(ID, -1)
        // Un ordre reste noté tant qu'il n'est pas commencé : le téléphone est peut-être verrouillé.
        reminders.all.firstOrNull { it.id == id }?.takeIf { it.orders != null }?.let { Errands.ring(context, it); return }
        val reminder = reminders.ring(id) ?: return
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
