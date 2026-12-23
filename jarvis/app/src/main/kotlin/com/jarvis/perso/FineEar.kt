package com.jarvis.perso

import android.app.ActivityManager
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import com.jarvis.perso.core.Bunzip2
import com.jarvis.perso.core.untar
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Deuxième écoute, bien plus précise mais lourde : elle ne relit que les phrases adressées à Jarvis.
 * Tout reste sur le téléphone. Avec [keep], le moteur reste en mémoire ; sinon il en sort après quelques minutes.
 */
class FineEar(private val dir: File, private val keep: Boolean, private val loading: (Boolean) -> Unit = {}) {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "jarvis-fine-ear") }
    private var recognizer: OfflineRecognizer? = null // Uniquement dans [worker].
    @Volatile private var lastUse = 0L
    @Volatile private var loaded = false

    /** Charge le moteur à l'avance, dès que quelqu'un semble appeler Jarvis. */
    fun prepare() {
        lastUse = SystemClock.elapsedRealtime()
        if (!loaded) runCatching { worker.execute { engine() } } // Refusé si l'écoute vient de s'arrêter.
    }

    /** Renvoie null si le moteur ne répond pas à temps : la première transcription sert alors de secours. */
    fun transcribe(audio: FloatArray): String? = try {
        lastUse = SystemClock.elapsedRealtime()
        worker.submit<String?> {
            val engine = engine() ?: return@submit null
            val stream = engine.createStream()
            try {
                stream.acceptWaveform(audio, SAMPLE_RATE)
                engine.decode(stream)
                engine.getResult(stream).text.trim().ifEmpty { null }
            } finally { stream.release() }
        }.get(TIMEOUT_S, TimeUnit.SECONDS)
    } catch (e: Exception) {
        Log.w("Jarvis", "Écoute précise indisponible", e)
        null
    }

    /** À appeler de temps en temps : libère la mémoire quand on ne parle plus à Jarvis. */
    fun rest() {
        if (!keep && loaded && SystemClock.elapsedRealtime() - lastUse > IDLE_MS) { loaded = false; runCatching { worker.execute(::unload) } }
    }

    fun release() { worker.execute(::unload); worker.shutdown() }

    private fun unload() { recognizer?.release(); recognizer = null; loaded = false }

    private fun engine(): OfflineRecognizer? = recognizer ?: try {
        loading(true)
        OfflineRecognizer(
            null,
            OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80, dither = 0f),
                modelConfig = OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(encoder = "$dir/$ENCODER", decoder = "$dir/$DECODER", joiner = "$dir/$JOINER"),
                    tokens = "$dir/$TOKENS", modelType = "nemo_transducer", numThreads = 4, provider = "cpu",
                ),
            ),
        ).also { recognizer = it; loaded = true }
    } catch (e: Throwable) {
        Log.e("Jarvis", "Écoute précise impossible à charger", e)
        null
    } finally { loading(false) }

    companion object {
        const val ENCODER = "encoder.int8.onnx"
        const val DECODER = "decoder.int8.onnx"
        const val JOINER = "joiner.int8.onnx"
        const val TOKENS = "tokens.txt"
        private const val TIMEOUT_S = 8L
        private const val IDLE_MS = 180_000L
    }
}

/** Téléchargement et installation, une seule fois, du modèle de l'écoute précise. */
class FineEarStore(context: Context) {
    sealed interface Status {
        data object Absent : Status
        /** [percent] est nul tant qu'Android attend le Wi-Fi. */
        data class Downloading(val percent: Int?) : Status
        data class Installing(val percent: Int) : Status
        data object Ready : Status
        data class Failed(val message: String) : Status
    }

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("oreille", Context.MODE_PRIVATE)
    private val downloads = app.getSystemService(DownloadManager::class.java)
    private val home = File(app.noBackupFilesDir, "oreille")
    private val archive get() = File(app.getExternalFilesDir(null), ARCHIVE)

    private fun memory() = ActivityManager.MemoryInfo().also { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem

    /** Le moteur prend près d'un gigaoctet de mémoire vive. */
    val supported get() = memory() >= 5_000_000_000

    fun open(): FineEar? {
        if (!home.exists() || !supported) return null
        // Un chargement jamais terminé a fait planter Jarvis : on ne recommence pas en boucle.
        if (prefs.getInt(TRIES, 0) >= 2) { status.value = Status.Failed("Ton téléphone n'arrive pas à charger l'écoute précise. Supprime-la, Jarvis marche sans."); return null }
        return FineEar(home, keep = memory() >= 7_000_000_000) { started -> prefs.edit(commit = true) { putInt(TRIES, if (started) prefs.getInt(TRIES, 0) + 1 else 0) } }
    }

    fun download() {
        if (home.exists() || prefs.contains(ID)) return
        val dir = app.getExternalFilesDir(null)
        if (dir == null || dir.usableSpace < SPACE) { status.value = Status.Failed("Il faut 1,5 Go libres sur le téléphone. Fais de la place, puis réessaie."); return }
        archive.delete()
        val request = DownloadManager.Request(Uri.parse(URL)).setTitle("Écoute précise de Jarvis").setAllowedOverMetered(false)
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
                    unpack(counted, temporary, CHECKSUMS)
                }
                home.deleteRecursively()
                check(temporary.renameTo(home)) { "Impossible de ranger le modèle" }
                downloads.remove(prefs.getLong(ID, -1))
                prefs.edit { clear() }
                archive.delete()
                status.value = Status.Ready
            } catch (e: Exception) {
                Log.e("Jarvis", "Installation de l'écoute précise", e)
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
        val status: MutableStateFlow<Status> = MutableStateFlow(Status.Absent)
        val current: StateFlow<Status> get() = status
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private const val ID = "id"
        private const val TRIES = "tries"
        private const val SPACE = 1_500_000_000L
        private const val MODEL = "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8"
        const val ARCHIVE = "$MODEL.tar.bz2"
        const val URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$ARCHIVE"
        val CHECKSUMS = mapOf(
            FineEar.ENCODER to "269c3819b33395c9a85b68afa6378d76cb52ccb2f38cb9e657285c23e0a1ebe8",
            FineEar.DECODER to "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5",
            FineEar.JOINER to "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98",
            FineEar.TOKENS to "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d",
        )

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
