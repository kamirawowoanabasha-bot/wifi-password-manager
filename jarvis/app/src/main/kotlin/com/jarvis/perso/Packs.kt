package com.jarvis.perso

import android.app.ActivityManager
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.edit
import com.jarvis.perso.core.Bunzip2
import com.jarvis.perso.core.untar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest

/** Un moteur trop gros pour être livré avec l'application. [folder] ne doit jamais changer : des téléphones l'ont déjà. */
enum class Pack(
    val folder: String, val title: String, val url: String,
    /** Place libre à avoir pendant l'installation, et mémoire vive sans laquelle le moteur ne tient pas. */
    val space: Long, val memory: Long,
    val checksums: Map<String, String>,
) {
    EAR(
        "oreille", "Écoute précise de Jarvis", "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2",
        1_500_000_000, 5_000_000_000,
        mapOf(
            FineEar.ENCODER to "269c3819b33395c9a85b68afa6378d76cb52ccb2f38cb9e657285c23e0a1ebe8",
            FineEar.DECODER to "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5",
            FineEar.JOINER to "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98",
            FineEar.TOKENS to "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d",
        ),
    ),
    VOICE(
        "voix", "Voix naturelle de Jarvis", "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2",
        400_000_000, 3_500_000_000,
        mapOf(
            "duration_predictor.int8.onnx" to "c3eb91414d5ff8a7a239b7fe9e34e7e2bf8a8140d8375ffb14718b1c639325db",
            "text_encoder.int8.onnx" to "c7befd5ea8c3119769e8a6c1486c4edc6a3bc8365c67621c881bbb774b9902ff",
            "vector_estimator.int8.onnx" to "20cd86fa5c6effedfda0e7cffe5b0569ca401c440a0c3a1d72bf39286c0db3fd",
            "vocoder.int8.onnx" to "e923d60f53f95eb1ce235f1dc33ec56d9c057823c96fa6f8acf98f32b0da6152",
            "tts.json" to "42078d3aef1cd43ab43021f3c54f47d2d75ceb4e75f627f118890128b06a0d09",
            "unicode_indexer.bin" to "8402ca48e5189a8950138580b0fff64db6f072f24ac07cd54ba8b2fbb9883b30",
            "voice.bin" to "67d5209b0ee8ce6c74105ffbe12fe6a7628aea3b4ba2fcb308a4a67938a93ce8",
        ),
    );

    internal val state = MutableStateFlow<PackStore.Status>(PackStore.Status.Absent)
    val status: StateFlow<PackStore.Status> get() = state
}

/** Téléchargement et installation, une seule fois, d'un moteur. */
class PackStore(context: Context, private val pack: Pack) {
    sealed interface Status {
        data object Absent : Status
        /** [percent] est nul tant qu'Android attend le Wi-Fi. */
        data class Downloading(val percent: Int?) : Status
        data class Installing(val percent: Int) : Status
        data object Ready : Status
        data class Failed(val message: String) : Status
    }

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(pack.folder, Context.MODE_PRIVATE)
    private val downloads = app.getSystemService(DownloadManager::class.java)
    private val home = File(app.noBackupFilesDir, pack.folder)
    private val archive get() = File(app.getExternalFilesDir(null), pack.url.substringAfterLast('/'))
    private val status get() = pack.state

    private fun memory() = ActivityManager.MemoryInfo().also { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem

    val supported get() = memory() >= pack.memory

    /** Beaucoup de mémoire vive : le moteur peut y rester. */
    val roomy get() = memory() >= 7_000_000_000

    /**
     * Le dossier du moteur, s'il est prêt à servir. Un chargement jamais terminé a fait planter Jarvis :
     * après deux fois, on ne recommence plus. [loading] est à appeler avant et après chaque chargement.
     */
    fun open(): File? {
        if (!home.exists() || !supported) return null
        if (prefs.getInt(TRIES, 0) >= 2) { status.value = Status.Failed("Ton téléphone n'a pas réussi à la charger. Tu peux la retélécharger, ou la supprimer : Jarvis marche sans."); return null }
        return home
    }

    fun loading(started: Boolean) = prefs.edit(commit = true) { putInt(TRIES, if (started) prefs.getInt(TRIES, 0) + 1 else 0) }

    fun download() {
        if (prefs.contains(ID)) return
        if (home.exists()) { if (status.value is Status.Failed) remove() else return } // Déjà là mais inutilisable : on repart de zéro.
        val dir = app.getExternalFilesDir(null)
        if (dir == null || dir.usableSpace < pack.space) { status.value = Status.Failed("Il faut ${size(pack.space)} libres sur le téléphone. Fais de la place, puis réessaie."); return }
        archive.delete()
        val request = DownloadManager.Request(Uri.parse(pack.url)).setTitle(pack.title).setAllowedOverMetered(false)
            .setDestinationUri(Uri.fromFile(archive)).setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
        prefs.edit { putLong(ID, downloads.enqueue(request)) }
        status.value = Status.Downloading(null)
    }

    fun remove() {
        prefs.getLong(ID, -1).takeIf { it >= 0 }?.let { downloads.remove(it) }
        prefs.edit { clear() }
        archive.delete()
        home.deleteRecursively()
        status.value = Status.Absent
    }

    /** Fait le point, et lance l'installation quand le téléchargement est fini. */
    fun refresh() {
        if (status.value is Status.Installing) return
        val id = prefs.getLong(ID, -1)
        if (id < 0) {
            if (status.value !is Status.Failed) status.value = if (home.exists()) Status.Ready else Status.Absent
            return
        }
        downloads.query(DownloadManager.Query().setFilterById(id)).use { row ->
            if (row == null || !row.moveToFirst()) { fail("Le téléchargement a été annulé."); return }
            fun number(column: String) = row.getLong(row.getColumnIndexOrThrow(column))
            when (number(DownloadManager.COLUMN_STATUS).toInt()) {
                DownloadManager.STATUS_SUCCESSFUL -> install()
                DownloadManager.STATUS_FAILED -> fail("Le téléchargement a échoué. Vérifie le Wi-Fi, puis réessaie.")
                DownloadManager.STATUS_RUNNING -> {
                    val total = number(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                    status.value = Status.Downloading(if (total > 0) (100 * number(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR) / total).toInt() else 0)
                }
                else -> status.value = Status.Downloading(null)
            }
        }
    }

    private fun fail(message: String) {
        prefs.getLong(ID, -1).takeIf { it >= 0 }?.let { downloads.remove(it) }
        prefs.edit { remove(ID) }
        archive.delete()
        status.value = Status.Failed(message)
    }

    private fun install() {
        if (!status.compareAndSet(status.value, Status.Installing(0))) return
        scope.launch {
            val temporary = File(home.path + ".tmp")
            try {
                temporary.deleteRecursively()
                val size = archive.length().coerceAtLeast(1)
                archive.inputStream().use { file ->
                    val counted = Counted(file) { status.value = Status.Installing((100 * it / size).toInt()) }
                    unpack(counted, temporary, pack.checksums)
                }
                home.deleteRecursively()
                check(temporary.renameTo(home)) { "Impossible de ranger le modèle" }
                downloads.remove(prefs.getLong(ID, -1))
                prefs.edit { clear() }
                archive.delete()
                status.value = Status.Ready
            } catch (e: Exception) {
                Log.e("Jarvis", "Installation : ${pack.title}", e)
                temporary.deleteRecursively()
                fail("Le fichier reçu n'est pas bon. Réessaie ; si ça recommence, dis-le-moi.")
            }
        }
    }

    private class Counted(private val from: InputStream, private val onRead: (Long) -> Unit) : InputStream() {
        private var total = 0L
        private var shown = 0L
        private fun count(n: Int) = n.also { if (it > 0) total += it; if (total - shown > 4_000_000) { shown = total; onRead(total) } }
        override fun read(): Int = from.read().also { if (it >= 0) count(1) }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = count(from.read(buffer, offset, length))
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private const val ID = "id"
        private const val TRIES = "tries"

        private fun size(bytes: Long) = if (bytes >= 1_000_000_000) "${bytes / 100_000_000 / 10.0}".replace('.', ',') + " Go" else "${bytes / 1_000_000} Mo"

        /** N'extrait que les fichiers attendus, et vérifie que ce sont bien ceux qui ont été testés. */
        fun unpack(archive: InputStream, to: File, checksums: Map<String, String>) {
            to.mkdirs()
            val left = checksums.toMutableMap()
            untar(Bunzip2(archive)) { path, content ->
                val name = path.substringAfterLast('/')
                left[name]?.let { expected ->
                    val digest = MessageDigest.getInstance("SHA-256")
                    File(to, name).outputStream().use { DigestInputStream(content, digest).copyTo(it, 1 shl 16) }
                    check(digest.digest().joinToString("") { "%02x".format(it) } == expected) { "Empreinte inattendue pour $name" }
                    left -= name
                }
                left.isNotEmpty()
            }
            check(left.isEmpty()) { "Fichiers absents : ${left.keys}" }
        }
    }
}
