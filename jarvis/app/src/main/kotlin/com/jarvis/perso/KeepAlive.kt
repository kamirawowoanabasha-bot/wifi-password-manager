package com.jarvis.perso

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.provider.Settings as AndroidSettings

/**
 * Quand Android ferme une appli de force, il décoche aussi son accès Accessibilité.
 * Ici : savoir si c'est arrivé, pourquoi, et comment l'éviter.
 */
object KeepAlive {
    /** Coché dans les réglages d'Android, même si le service n'est pas encore reconnecté. */
    fun controlChecked(context: Context): Boolean {
        val me = ComponentName(context, PhoneControlService::class.java)
        return AndroidSettings.Secure.getString(context.contentResolver, AndroidSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    /** À dire quand une action a besoin d'un accès qui n'est pas là. */
    fun controlProblem(context: Context): String =
        if (controlChecked(context)) "Android n'a pas encore rebranché l'accès Accessibilité. Réessaie dans quelques secondes."
        else "Il me manque l'accès Accessibilité pour agir. Ouvre l'application Jarvis, elle te guide."

    fun batteryAllowed(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    /** Appli installée à la main et active en permanence : c'est l'usage prévu de cette demande. */
    @SuppressLint("BatteryLife")
    fun askBattery(context: Context) = Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", context.packageName, null))

    /** Réglage propre à la marque, qu'aucune appli ne peut changer elle-même. Null s'il n'y en a pas de connu. */
    fun brandTip(brand: String = Build.MANUFACTURER): String? = when (brand.lowercase()) {
        "samsung" -> "Sur Samsung : Paramètres → Batterie → Limites d'utilisation en arrière-plan → applis jamais en veille, et ajoute Jarvis."
        "xiaomi", "redmi", "poco" -> "Sur ton téléphone : dans les infos de l'appli, active « Démarrage automatique », puis Économie d'énergie → « Aucune restriction »."
        "oppo", "realme", "oneplus", "vivo", "iqoo", "huawei", "honor", "tecno", "infinix", "itel", "transsion" ->
            "Sur ton téléphone : dans les infos de l'appli, partie Batterie, autorise le lancement automatique et l'activité en arrière-plan."
        else -> null
    }

    /** Les derniers arrêts de l'appli, du plus récent au plus ancien, tels qu'Android les a notés. */
    fun lastStops(context: Context, count: Int = 3): List<String> = runCatching {
        val day = SimpleDateFormat("dd/MM HH:mm", Locale.FRANCE)
        context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, count)
            .map { "${day.format(Date(it.timestamp))} : ${explain(it.reason)}${it.description?.let { d -> " ($d)" }.orEmpty()}" }
    }.getOrDefault(emptyList())

    private fun explain(reason: Int) = when (reason) {
        ApplicationExitInfo.REASON_USER_REQUESTED -> "fermée de force"
        ApplicationExitInfo.REASON_USER_STOPPED -> "utilisateur Android arrêté"
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "bug de Jarvis"
        ApplicationExitInfo.REASON_ANR -> "Jarvis ne répondait plus"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "plus assez de mémoire"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "trop de batterie ou de mémoire utilisée"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "autorisation modifiée"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "mise à jour"
        else -> "arrêtée par Android"
    } + " [$reason]"

    /** Une ligne à montrer sur une capture d'écran pour comprendre un problème à distance. */
    fun phone(context: Context): String {
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        return "Jarvis $version · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}"
    }
}
