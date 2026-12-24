package com.jarvis.perso

import android.content.SharedPreferences
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

/** Police des titres : Oxanium, libre (licence OFL). */
val TitleFont = FontFamily(Font(R.font.title, FontWeight.SemiBold))

val LocalSettings = staticCompositionLocalOf<Settings> { error("Réglages absents") }

/** Un réglage qui met l'écran à jour dès qu'il change. */
@Composable
fun <T> setting(read: Settings.() -> T): State<T> {
    val settings = LocalSettings.current
    return produceState(settings.read()) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> value = settings.read() }
        settings.watch(listener)
        awaitDispose { settings.unwatch(listener) }
    }
}

@Composable
fun JarvisTheme(settings: Settings, content: @Composable () -> Unit) = CompositionLocalProvider(LocalSettings provides settings) {
    val accent by setting { accent }
    val main = Color(accent.argb)
    val panel = Color(0xFF0D1D2B)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = main, onPrimary = Color(0xFF04202B), primaryContainer = main.copy(alpha = 0.16f), onPrimaryContainer = main,
            secondaryContainer = main.copy(alpha = 0.18f), onSecondaryContainer = main,
            background = Color(0xFF060F18), onBackground = Color(0xFFE8F4FA),
            surface = panel, onSurface = Color(0xFFE8F4FA), onSurfaceVariant = Color(0xFFA6BECC),
            surfaceContainer = Color(0xFF0A1723), surfaceContainerHigh = Color(0xFF122637), surfaceContainerHighest = Color(0xFF16303F),
            surfaceContainerLow = Color(0xFF081420), surfaceContainerLowest = Color(0xFF050D15), surfaceVariant = Color(0xFF16303F), surfaceTint = main,
            outline = Color(0xFF3B5768), outlineVariant = Color(0xFF1C3445), error = Color(0xFFFF9C8F),
            // Sans ces trois couleurs, Android met du mauve sur l'onglet choisi et dans certaines fenêtres.
            secondary = main, onSecondary = Color(0xFF04202B), tertiary = main,
        ),
        content = content,
    )
}
