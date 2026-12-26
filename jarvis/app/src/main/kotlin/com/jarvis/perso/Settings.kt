package com.jarvis.perso

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import com.jarvis.perso.core.normalize
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** Le ton de Jarvis quand c'est l'IA qui répond. */
enum class Style(val label: String, val rule: String) {
    RELAXED("Décontracté", "Ton naturel et chaleureux, comme un ami débrouillard, avec un peu d'humour quand ça s'y prête."),
    BUTLER("Majordome", "Ton d'un majordome britannique : courtois, posé, pince-sans-rire, tout en tutoyant l'utilisateur."),
    SERIOUS("Direct", "Ton neutre et efficace : l'information utile, sans plaisanterie ni politesse superflue."),
}

/** Couleur de l'interface. */
enum class Accent(val label: String, val argb: Long) {
    CYAN("Bleu Jarvis", 0xFF5CE1FF), GOLD("Or", 0xFFFFC861), RED("Rouge", 0xFFFF7A70), GREEN("Vert", 0xFF6BF0A8), VIOLET("Violet", 0xFFB9A2FF),
}

/** Réglages du téléphone. La clé de l'IA est chiffrée par le coffre-fort d'Android. */
class Settings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("jarvis", Context.MODE_PRIVATE)

    /** Vrai si l'utilisateur a laissé Jarvis allumé, pour lui proposer de le relancer après un redémarrage. */
    var wasRunning: Boolean
        get() = prefs.getBoolean("running", false)
        set(value) = prefs.edit { putBoolean("running", value) }

    /** La caméra guette ✌️ dès que Jarvis est démarré. */
    var guardGesture: Boolean
        get() = prefs.getBoolean("guard", true)
        set(value) = prefs.edit { putBoolean("guard", value) }

    /** L'accès Accessibilité a déjà été donné : s'il manque, c'est qu'il a été coupé. */
    var hadControl: Boolean
        get() = prefs.getBoolean("control", false)
        set(value) = prefs.edit { putBoolean("control", value) }

    /** Le réglage propre à la marque a été fait. */
    var brandTipDone: Boolean
        get() = prefs.getBoolean("brand", false)
        set(value) = prefs.edit { putBoolean("brand", value) }

    fun watch(listener: SharedPreferences.OnSharedPreferenceChangeListener) = prefs.registerOnSharedPreferenceChangeListener(listener)
    fun unwatch(listener: SharedPreferences.OnSharedPreferenceChangeListener) = prefs.unregisterOnSharedPreferenceChangeListener(listener)

    var launches: Int
        get() = prefs.getInt("launches", 0)
        set(value) = prefs.edit { putInt("launches", value) }

    /** Combien de fois il a déjà regardé faire. */
    var lessons: Int
        get() = prefs.getInt("lessons", 0)
        set(value) = prefs.edit { putInt("lessons", value) }

    /** L'installation guidée a été suivie ou passée. */
    var welcomed: Boolean by flag("welcomed", false)

    /** Dernières nouveautés lues. */
    var newsSeen: Int
        get() = prefs.getInt("news", 0)
        set(value) = prefs.edit { putInt("news", value) }

    // --- Voix ---

    /** Se servir de la voix naturelle quand elle est installée. */
    var naturalVoice: Boolean by flag("natural", true)
    var speaker: Int
        get() = prefs.getInt("speaker", 8)
        set(value) = prefs.edit { putInt("speaker", value) }
    /** 1 : vitesse normale. */
    var speed: Float
        get() = prefs.getFloat("speed", 1f)
        set(value) = prefs.edit { putFloat("speed", value.coerceIn(0.7f, 1.5f)) }
    var chimes: Boolean by flag("chimes", true)

    // --- Écoute ---

    /** Après une réponse, on peut continuer sans redire « Jarvis ». */
    var followUp: Boolean by flag("followUp", true)
    /** On peut lui couper la parole en disant « Jarvis » ou « stop ». */
    var interruptible: Boolean by flag("interruptible", true)
    /** Amplifie les voix faibles ou lointaines. */
    var hearFar: Boolean by flag("far", true)
    /** Baisse la musique pendant qu'on se parle. */
    var duck: Boolean by flag("duck", true)
    /** Ce que l'oreille écrit quand l'utilisateur dit « Jarvis » : « J'arrive », « Charlie »… */
    var heardNames: Set<String>
        get() = prefs.getStringSet("noms", null).orEmpty()
        set(value) = prefs.edit { putStringSet("noms", value.toSet()) }

    // --- Conversation en direct ---

    var live: Boolean by flag("live", true)
    var liveVoice: String
        get() = prefs.getString("liveVoice", null) ?: "Charon"
        set(value) = prefs.edit { putString("liveVoice", value) }
    /** Secondes de silence avant de raccrocher. */
    var liveSilence: Int
        get() = prefs.getInt("liveSilence", 12)
        set(value) = prefs.edit { putInt("liveSilence", value) }
    /** Le micro reste ouvert même quand Jarvis parle sur le haut-parleur. */
    var liveTalkOver: Boolean by flag("talkOver", false)

    // --- Personnalité ---

    /** Comment appeler l'utilisateur. */
    var userName: String
        get() = prefs.getString("name", null).orEmpty()
        set(value) = prefs.edit { putString("name", value.trim()) }
    var style: Style
        get() = Style.entries.firstOrNull { it.name == prefs.getString("style", null) } ?: Style.RELAXED
        set(value) = prefs.edit { putString("style", value.name) }
    var detailed: Boolean by flag("detailed", false)

    // --- Apparence ---

    var accent: Accent
        get() = Accent.entries.firstOrNull { it.name == prefs.getString("accent", null) } ?: Accent.CYAN
        set(value) = prefs.edit { putString("accent", value.name) }
    var calm: Boolean by flag("calm", false)
    /** Lueur autour de l'écran quand Jarvis écoute ou travaille. */
    var glow: Boolean by flag("glow", true)

    private fun flag(key: String, default: Boolean) = object : ReadWriteProperty<Settings, Boolean> {
        override fun getValue(thisRef: Settings, property: KProperty<*>) = prefs.getBoolean(key, default)
        override fun setValue(thisRef: Settings, property: KProperty<*>, value: Boolean) = prefs.edit { putBoolean(key, value) }
    }

    var apiKey: String?
        get() = prefs.getString("key", null)?.let { stored ->
            known?.takeIf { it.first == stored }?.second ?: runCatching { decrypt(stored) }.getOrNull()?.also { known = stored to it }
        }
        set(value) = prefs.edit { if (value.isNullOrBlank()) remove("key") else putString("key", encrypt(value.trim())) }

    val hasApiKey: Boolean get() = !apiKey.isNullOrBlank()

    /** Les clés d'Anthropic commencent toujours ainsi ; les autres viennent de Google. */
    val usesClaude: Boolean get() = apiKey?.startsWith("sk-ant-") == true

    /** Où se trouvait la barre de recherche du téléphone la dernière fois. */
    var searchPlace: String?
        get() = prefs.getString("barre", null)
        set(value) { if (value != searchPlace) prefs.edit { putString("barre", value) } }

    /** Mots que l'utilisateur a appris à Jarvis : « haxmell » ouvre telle application. */
    fun taughtApp(word: String): String? = prefs.getString("mot:${normalize(word)}", null)
    fun teachApp(word: String, packageName: String) = prefs.edit { putString("mot:${normalize(word)}", packageName) }
    fun forgetWord(word: String) = prefs.edit { remove("mot:$word") }
    /** Mot appris → application. */
    fun taughtWords(): Map<String, String> = prefs.all.filterKeys { it.startsWith("mot:") }.map { (key, app) -> key.removePrefix("mot:") to app.toString() }.toMap()

    private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, secret()) }
        return listOf(cipher.iv, cipher.doFinal(text.toByteArray())).joinToString(":") { Base64.encodeToString(it, Base64.NO_WRAP) }
    }

    private fun decrypt(stored: String): String {
        val (iv, data) = stored.split(':').map { Base64.decode(it, Base64.NO_WRAP) }
        return Cipher.getInstance(TRANSFORMATION).run {
            init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, iv))
            String(doFinal(data))
        }
    }

    companion object {
        /** Clé déjà déchiffrée : le coffre-fort est trop lent pour être rouvert à chaque affichage. */
        @VisibleForTesting @Volatile internal var known: Pair<String, String>? = null
        private const val ALIAS = "jarvis-key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
