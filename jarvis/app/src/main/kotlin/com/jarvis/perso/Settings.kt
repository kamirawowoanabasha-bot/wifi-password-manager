package com.jarvis.perso

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import com.jarvis.perso.core.normalize
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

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

    var apiKey: String?
        get() = prefs.getString("key", null)?.let { stored -> runCatching { decrypt(stored) }.getOrNull() }
        set(value) = prefs.edit { if (value.isNullOrBlank()) remove("key") else putString("key", encrypt(value.trim())) }

    val hasApiKey: Boolean get() = !apiKey.isNullOrBlank()

    /** Les clés d'Anthropic commencent toujours ainsi ; les autres viennent de Google. */
    val usesClaude: Boolean get() = apiKey?.startsWith("sk-ant-") == true

    /** Mots que l'utilisateur a appris à Jarvis : « haxmell » ouvre telle application. */
    fun taughtApp(word: String): String? = prefs.getString("mot:${normalize(word)}", null)
    fun teachApp(word: String, packageName: String) = prefs.edit { putString("mot:${normalize(word)}", packageName) }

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

    private companion object {
        const val ALIAS = "jarvis-key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
